package dev.tap.app.webrtc.transfer

import android.content.Context
import android.net.Uri
import dev.tap.app.proximity.ProximityFile
import dev.tap.app.proximity.ProximityFileManifest
import dev.tap.app.proximity.ProximityProgress
import dev.tap.app.proximity.TransferSecurityManager
import dev.tap.app.storage.FileManager
import dev.tap.app.webrtc.WebRtcPeerConnectionManager
import dev.tap.app.webrtc.model.FileManifestDto
import dev.tap.app.webrtc.model.FileManifestValidator
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.*
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Resumable Chunk-based Transfer Protocol over WebRTC DataChannel.
 *
 * Slices files into 64 KB chunks, handles SCTP flow control and backpressure,
 * provides monotonic AES-256-GCM encryption, pause/resume seeking, and
 * end-to-end streaming SHA-256 integrity verification.
 */
class WebRtcChunkTransport(
    private val context: Context,
    private val peerConnectionManager: WebRtcPeerConnectionManager,
    private val securityManager: TransferSecurityManager
) {

    companion object {
        const val CHUNK_SIZE = 64 * 1024 // 64 KB chunks
        const val MAX_BUFFERED_AMOUNT = 4 * 1024 * 1024 // 4 MB high-throughput backpressure limit
        const val RESUME_BUFFERED_AMOUNT = 2 * 1024 * 1024 // 2 MB drain threshold
        const val MAX_METADATA_BYTES = 16 * 1024
        const val MAX_ENCRYPTED_CHUNK_SIZE = CHUNK_SIZE + 64
        const val ACK_TIMEOUT_MS = 60_000L

        const val FRAME_FILE_HEADER: Byte = 0x01
        const val FRAME_CHUNK: Byte = 0x02
        const val FRAME_ACK: Byte = 0x03
        const val FRAME_RESUME_REQUEST: Byte = 0x04
        const val FRAME_FILE_COMPLETE: Byte = 0x05
        const val FRAME_TRANSFER_COMPLETE: Byte = 0x06
        const val FRAME_PAUSE: Byte = 0x07
        const val FRAME_RESUME: Byte = 0x08
        const val FRAME_CANCEL: Byte = 0x09

        data class ChunkFrameData(
            val fileIndex: Int,
            val chunkIndex: Long,
            val totalChunks: Long,
            val data: ByteArray
        )

        fun encodeChunkFrame(fileIndex: Int, chunkIndex: Long, totalChunks: Long, payload: ByteArray): ByteArray {
            val buffer = ByteBuffer.allocate(1 + 4 + 8 + 8 + 4 + payload.size)
            buffer.put(FRAME_CHUNK)
            buffer.putInt(fileIndex)
            buffer.putLong(chunkIndex)
            buffer.putLong(totalChunks)
            buffer.putInt(payload.size)
            buffer.put(payload)
            return buffer.array()
        }

        fun decodeChunkFrame(bytes: ByteArray): ChunkFrameData? {
            if (bytes.size < 1 + 4 + 8 + 8 + 4) return null
            val buffer = ByteBuffer.wrap(bytes)
            val type = buffer.get()
            if (type != FRAME_CHUNK) return null
            val fileIndex = buffer.getInt()
            val chunkIndex = buffer.getLong()
            val totalChunks = buffer.getLong()
            val length = buffer.getInt()
            if (fileIndex < 0 || chunkIndex < 0 || totalChunks <= 0 || chunkIndex >= totalChunks) return null
            if (length !in 0..MAX_ENCRYPTED_CHUNK_SIZE || buffer.remaining() != length) return null
            val payload = ByteArray(length)
            buffer.get(payload)
            return ChunkFrameData(fileIndex, chunkIndex, totalChunks, payload)
        }
    }

    class StreamingSha256 {
        private val md = MessageDigest.getInstance("SHA-256")
        fun update(bytes: ByteArray, offset: Int, length: Int) {
            md.update(bytes, offset, length)
        }
        fun digestHex(): String {
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }

    private val _progress = MutableStateFlow(ProximityProgress())
    val progress: StateFlow<ProximityProgress> = _progress.asStateFlow()

    @Volatile
    var isPaused: Boolean = false
        private set

    @Volatile
    var isCancelled: Boolean = false
        private set

    private var activeJob: Job? = null
    private var sessionKey: ByteArray? = null
    private var activeSessionId: String = ""

    // Receiver state
    private var currentReceivingFileManifest: FileManifestDto? = null
    private var currentTempFile: File? = null
    private var currentFileOutputStream: RandomAccessFile? = null
    private var currentDigest: MessageDigest? = null
    private var currentFileIndex: Int = 0
    private var currentLastAckedChunk: Long = -1L
    private var currentFileBytesReceived: Long = 0L
    private var verifiedReceiverFiles: Int = 0
    private var receiverNonceIndex: Long = 0L
    private var totalFilesToReceive: Int = 0
    private var totalBytesToReceive: Long = 0L
    private var overallBytesReceived: Long = 0L
    private var receiverStartTime: Long = 0L
    private var lastReceiverProgressTime: Long = 0L
    private var receiverFailed: Boolean = false
    private val pendingAcknowledgements = ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()

    fun setSessionParameters(key: ByteArray, sessionId: String, sasCode: String) {
        activeJob?.cancel()
        activeJob = null
        runCatching { currentFileOutputStream?.close() }
        currentFileOutputStream = null
        currentTempFile?.delete()
        currentTempFile = null
        currentReceivingFileManifest = null
        currentDigest = null
        currentFileIndex = 0
        currentLastAckedChunk = -1L
        currentFileBytesReceived = 0L
        verifiedReceiverFiles = 0
        receiverNonceIndex = 0L
        overallBytesReceived = 0L
        totalFilesToReceive = 0
        totalBytesToReceive = 0L
        receiverFailed = false
        isCancelled = false
        isPaused = false
        pendingAcknowledgements.values.forEach { it.complete(false) }
        pendingAcknowledgements.clear()
        sessionKey = key
        activeSessionId = sessionId
        receiverStartTime = 0L
        lastReceiverProgressTime = 0L
        _progress.value = ProximityProgress(sasVerificationCode = sasCode)
    }

    // ---------------------------------------------------------------------------------------------
    // SENDER PIPELINE
    // ---------------------------------------------------------------------------------------------
    fun sendFiles(
        scope: CoroutineScope,
        files: List<ProximityFile>,
        manifests: List<FileManifestDto>,
        onCompleted: () -> Unit,
        onError: (String) -> Unit
    ) {
        val key = sessionKey ?: run {
            onError("Encryption session key is not derived.")
            return
        }

        activeJob?.cancel()
        pendingAcknowledgements.values.forEach { it.complete(false) }
        pendingAcknowledgements.clear()
        isCancelled = false
        isPaused = false

        val totalBytes = files.sumOf { it.sizeBytes }
        var overallBytesSent: Long = 0
        val startTime = System.currentTimeMillis()
        var lastProgressTime = 0L

        activeJob = scope.launch(Dispatchers.IO) {
            try {
                require(files.size == manifests.size) { "File manifest count mismatch" }
                FileManifestValidator.error(manifests, totalBytes)?.let { throw IllegalArgumentException(it) }
                var encryptionNonceIndex = 0L
                files.forEachIndexed { fileIndex, file ->
                    if (isCancelled) throw CancellationException("Transfer cancelled.")

                    val manifest = manifests[fileIndex]

                    val fileAcknowledgement = CompletableDeferred<Boolean>()
                    pendingAcknowledgements[fileIndex] = fileAcknowledgement

                    // 1. Send File Header Frame
                    sendFileHeader(fileIndex, manifest)

                    val rawStream: InputStream = context.contentResolver.openInputStream(file.uri)
                        ?: throw IOException("Cannot read file ${file.name}")
                    val fileStream = BufferedInputStream(rawStream, 256 * 1024)

                    val buffer = ByteArray(CHUNK_SIZE)
                    var chunkIndex: Long = 0
                    val totalChunks = (file.sizeBytes + CHUNK_SIZE - 1) / CHUNK_SIZE

                    fileStream.use { stream ->
                        var readBytes: Int
                        while (stream.read(buffer).also { readBytes = it } != -1) {
                            if (isCancelled) throw CancellationException("Transfer cancelled.")

                            // Handle Pause
                            while (isPaused && !isCancelled) {
                                delay(200)
                            }

                            // Flow control backpressure with responsive 2ms polling
                            while (peerConnectionManager.getBufferedAmount() > MAX_BUFFERED_AMOUNT && !isCancelled) {
                                delay(2)
                            }

                            val plaintext = buffer.copyOf(readBytes)
                            val encryptedChunk = securityManager.encryptChunk(
                                key = key,
                                chunkIndex = encryptionNonceIndex++,
                                plaintext = plaintext,
                                isSender = true,
                                sessionId = activeSessionId
                            )

                            // Send chunk frame
                            sendChunkFrame(fileIndex, chunkIndex, totalChunks, encryptedChunk)
                            chunkIndex++

                            overallBytesSent += readBytes

                            // Throttle progress emissions to 60ms to prevent main thread recomposition lag
                            val now = System.currentTimeMillis()
                            if (now - lastProgressTime >= 60L || chunkIndex == totalChunks) {
                                lastProgressTime = now
                                val elapsedSec = (now - startTime) / 1000.0
                                val speed = if (elapsedSec > 0) (overallBytesSent / elapsedSec).toLong() else 0L

                                _progress.value = ProximityProgress(
                                    currentFileName = file.name,
                                    currentFileIndex = fileIndex + 1,
                                    totalFiles = files.size,
                                    bytesTransferred = overallBytesSent,
                                    totalBytes = totalBytes,
                                    speedBytesPerSec = speed,
                                    sasVerificationCode = _progress.value.sasVerificationCode,
                                    verifiedFilesCount = fileIndex
                                )
                            }
                        }
                    }

                    // 2. Send File Complete Frame
                    sendFileComplete(fileIndex)
                    val verified = withTimeout(ACK_TIMEOUT_MS) { fileAcknowledgement.await() }
                    pendingAcknowledgements.remove(fileIndex)
                    if (!verified) throw SecurityException("Receiver failed to verify ${file.name}.")
                }

                // 3. Send Transfer Complete
                val transferAcknowledgement = CompletableDeferred<Boolean>()
                pendingAcknowledgements[-1] = transferAcknowledgement
                sendTransferComplete()
                val transferVerified = withTimeout(ACK_TIMEOUT_MS) { transferAcknowledgement.await() }
                pendingAcknowledgements.remove(-1)
                if (!transferVerified) throw SecurityException("Receiver rejected transfer completion.")
                _progress.value = _progress.value.copy(
                    isComplete = true,
                    verifiedFilesCount = files.size
                )
                withContext(Dispatchers.Main) { onCompleted() }
            } catch (e: TimeoutCancellationException) {
                val message = "Timed out waiting for receiver verification."
                _progress.value = _progress.value.copy(error = message)
                withContext(Dispatchers.Main) { onError(message) }
            } catch (_: CancellationException) {
                // Explicit user cancellation is already reflected by cancelTransfer().
            } catch (e: Exception) {
                _progress.value = _progress.value.copy(error = e.message)
                withContext(Dispatchers.Main) { onError(e.message ?: "Transfer error") }
            } finally {
                pendingAcknowledgements.values.forEach { it.complete(false) }
                pendingAcknowledgements.clear()
                activeJob = null
            }
        }
    }

    private fun sendFileHeader(fileIndex: Int, manifest: FileManifestDto) {
        val nameBytes = manifest.name.toByteArray(Charsets.UTF_8)
        val mimeBytes = manifest.mimeType.toByteArray(Charsets.UTF_8)
        val shaBytes = manifest.sha256.toByteArray(Charsets.UTF_8)

        val buffer = ByteBuffer.allocate(1 + 4 + 8 + 4 + nameBytes.size + 4 + mimeBytes.size + 4 + shaBytes.size)
        buffer.put(FRAME_FILE_HEADER)
        buffer.putInt(fileIndex)
        buffer.putLong(manifest.sizeBytes)
        buffer.putInt(nameBytes.size)
        buffer.put(nameBytes)
        buffer.putInt(mimeBytes.size)
        buffer.put(mimeBytes)
        buffer.putInt(shaBytes.size)
        buffer.put(shaBytes)

        peerConnectionManager.sendBinaryMessage(buffer.array())
    }

    private fun sendChunkFrame(fileIndex: Int, chunkIndex: Long, totalChunks: Long, encrypted: ByteArray) {
        val frameBytes = encodeChunkFrame(fileIndex, chunkIndex, totalChunks, encrypted)
        peerConnectionManager.sendBinaryMessage(frameBytes)
    }

    private fun sendFileComplete(fileIndex: Int) {
        val buffer = ByteBuffer.allocate(1 + 4)
        buffer.put(FRAME_FILE_COMPLETE)
        buffer.putInt(fileIndex)
        peerConnectionManager.sendBinaryMessage(buffer.array())
    }

    private fun sendTransferComplete() {
        peerConnectionManager.sendBinaryMessage(byteArrayOf(FRAME_TRANSFER_COMPLETE))
    }

    private fun sendAcknowledgement(fileIndex: Int, success: Boolean) {
        val buffer = ByteBuffer.allocate(1 + 4 + 1)
        buffer.put(FRAME_ACK)
        buffer.putInt(fileIndex)
        buffer.put((if (success) 1 else 0).toByte())
        peerConnectionManager.sendBinaryMessage(buffer.array())
    }

    // ---------------------------------------------------------------------------------------------
    // RECEIVER PIPELINE
    // ---------------------------------------------------------------------------------------------
    fun handleIncomingBinaryFrame(
        bytes: ByteArray,
        onFileVerified: (fileIndex: Int, manifest: FileManifestDto, uri: Uri) -> Unit,
        onAllCompleted: (count: Int, totalBytes: Long) -> Unit,
        onError: (String) -> Unit
    ) {
        try {
            processIncomingBinaryFrame(bytes, onFileVerified, onAllCompleted, onError)
        } catch (e: Exception) {
            receiverFailed = true
            runCatching { currentFileOutputStream?.close() }
            currentFileOutputStream = null
            currentTempFile?.delete()
            currentTempFile = null
            _progress.value = _progress.value.copy(error = "Invalid transfer frame: ${e.message}")
            onError("Invalid transfer frame: ${e.message}")
        }
    }

    private fun processIncomingBinaryFrame(
        bytes: ByteArray,
        onFileVerified: (fileIndex: Int, manifest: FileManifestDto, uri: Uri) -> Unit,
        onAllCompleted: (count: Int, totalBytes: Long) -> Unit,
        onError: (String) -> Unit
    ) {
        if (bytes.isEmpty()) return
        val buffer = ByteBuffer.wrap(bytes)
        val frameType = buffer.get()

        if (receiverFailed && frameType != FRAME_ACK && frameType != FRAME_CANCEL && frameType != FRAME_TRANSFER_COMPLETE) {
            return
        }

        when (frameType) {
            FRAME_FILE_HEADER -> {
                require(buffer.remaining() >= 12) { "Truncated file header" }
                val fileIndex = buffer.getInt()
                val sizeBytes = buffer.getLong()
                require(fileIndex == verifiedReceiverFiles && fileIndex < totalFilesToReceive) { "Unexpected file index" }
                require(currentFileOutputStream == null) { "Previous file is incomplete" }

                val fileName = readSizedString(buffer, "file name")
                val mimeType = readSizedString(buffer, "MIME type")
                val sha256 = readSizedString(buffer, "SHA-256")
                require(!buffer.hasRemaining()) { "Unexpected file-header bytes" }

                val manifest = FileManifestDto(fileName, sizeBytes, mimeType, sha256)
                FileManifestValidator.error(listOf(manifest), sizeBytes)?.let { throw IllegalArgumentException(it) }
                require(overallBytesReceived <= totalBytesToReceive - sizeBytes) { "Transfer exceeds declared size" }

                currentReceivingFileManifest = manifest
                currentFileIndex = fileIndex
                currentLastAckedChunk = -1L
                currentFileBytesReceived = 0L
                if (receiverStartTime == 0L) {
                    receiverStartTime = System.currentTimeMillis()
                }

                val temp = FileManager.createTempFile(context, fileName)
                currentTempFile = temp
                currentFileOutputStream = RandomAccessFile(temp, "rw")
                currentDigest = MessageDigest.getInstance("SHA-256")
            }

            FRAME_CHUNK -> {
                require(buffer.remaining() >= 24) { "Truncated chunk header" }
                val fileIndex = buffer.getInt()
                val chunkIndex = buffer.getLong()
                val totalChunks = buffer.getLong()
                val length = buffer.getInt()

                require(fileIndex == currentFileIndex) { "Unexpected file index" }
                require(chunkIndex >= 0 && totalChunks > 0 && chunkIndex < totalChunks) { "Invalid chunk index" }
                require(chunkIndex == currentLastAckedChunk + 1) { "Out-of-order chunk" }
                val manifest = currentReceivingFileManifest ?: throw IllegalStateException("Missing file header")
                val expectedChunks = (manifest.sizeBytes + CHUNK_SIZE - 1) / CHUNK_SIZE
                require(totalChunks == expectedChunks) { "Invalid chunk count" }
                require(length in 0..MAX_ENCRYPTED_CHUNK_SIZE) { "Invalid encrypted chunk size" }
                require(buffer.remaining() == length) { "Truncated or oversized chunk frame" }

                val encrypted = ByteArray(length)
                buffer.get(encrypted)

                val key = sessionKey ?: return
                try {
                    val decrypted = securityManager.decryptChunk(
                        key = key,
                        encryptedChunk = encrypted,
                        expectedChunkIndex = receiverNonceIndex,
                        isSender = true,
                        sessionId = activeSessionId
                    )
                    require(decrypted.isNotEmpty() && decrypted.size <= CHUNK_SIZE) { "Invalid decrypted chunk size" }
                    require(decrypted.size <= manifest.sizeBytes - currentFileBytesReceived) { "Chunk exceeds declared file size" }

                    val raf = currentFileOutputStream ?: return
                    raf.seek(currentFileBytesReceived)
                    raf.write(decrypted)
                    currentDigest?.update(decrypted)
                    currentLastAckedChunk = chunkIndex
                    currentFileBytesReceived += decrypted.size
                    receiverNonceIndex++

                    overallBytesReceived += decrypted.size

                    val now = System.currentTimeMillis()
                    if (now - lastReceiverProgressTime >= 60L || chunkIndex == totalChunks - 1) {
                        lastReceiverProgressTime = now
                        val elapsedSec = (now - receiverStartTime) / 1000.0
                        val speed = if (elapsedSec > 0) (overallBytesReceived / elapsedSec).toLong() else 0L

                        _progress.value = ProximityProgress(
                            currentFileName = manifest.name,
                            currentFileIndex = fileIndex + 1,
                            totalFiles = totalFilesToReceive,
                            bytesTransferred = overallBytesReceived,
                            totalBytes = totalBytesToReceive,
                            speedBytesPerSec = speed,
                            sasVerificationCode = _progress.value.sasVerificationCode,
                            verifiedFilesCount = fileIndex
                        )
                    }
                } catch (e: Exception) {
                    receiverFailed = true
                    runCatching { currentFileOutputStream?.close() }
                    currentFileOutputStream = null
                    currentTempFile?.delete()
                    sendAcknowledgement(fileIndex, false)
                    onError("Failed to decrypt chunk $chunkIndex: ${e.message}")
                }
            }

            FRAME_FILE_COMPLETE -> {
                require(buffer.remaining() == 4) { "Invalid file-complete frame" }
                val fileIndex = buffer.getInt()
                val manifest = currentReceivingFileManifest ?: return
                val temp = currentTempFile ?: return
                val raf = currentFileOutputStream ?: return
                require(fileIndex == currentFileIndex) { "Unexpected completed file" }
                require(currentFileBytesReceived == manifest.sizeBytes) { "File size does not match manifest" }

                try {
                    raf.close()
                    currentFileOutputStream = null

                    val computedSha = currentDigest?.digest()?.joinToString("") { "%02x".format(it) } ?: ""
                    if (!computedSha.equals(manifest.sha256, ignoreCase = true)) {
                        temp.delete()
                        throw SecurityException("SHA-256 verification mismatch for ${manifest.name}! Expected ${manifest.sha256}, got $computedSha")
                    }

                    val savedUri = FileManager.saveVerifiedFile(context, temp, manifest.name, manifest.mimeType)
                        ?: throw IOException("Unable to save verified file ${manifest.name}")

                    sendAcknowledgement(fileIndex, true)
                    onFileVerified(fileIndex, manifest, savedUri)
                    verifiedReceiverFiles++
                    currentReceivingFileManifest = null
                    currentTempFile = null
                    currentDigest = null
                } catch (e: Exception) {
                    receiverFailed = true
                    temp.delete()
                    sendAcknowledgement(fileIndex, false)
                    onError("File validation error: ${e.message}")
                }
            }

            FRAME_TRANSFER_COMPLETE -> {
                require(!buffer.hasRemaining()) { "Invalid transfer-complete frame" }
                if (receiverFailed) {
                    sendAcknowledgement(-1, false)
                } else {
                    require(verifiedReceiverFiles == totalFilesToReceive) { "Not all files were verified" }
                    require(overallBytesReceived == totalBytesToReceive) { "Transfer byte count mismatch" }
                    sendAcknowledgement(-1, true)
                    _progress.value = _progress.value.copy(
                        isComplete = true,
                        verifiedFilesCount = totalFilesToReceive
                    )
                    onAllCompleted(totalFilesToReceive, totalBytesToReceive)
                }
            }

            FRAME_ACK -> {
                require(buffer.remaining() == 5) { "Invalid acknowledgement frame" }
                val fileIndex = buffer.getInt()
                val status = buffer.get().toInt()
                require(status == 0 || status == 1) { "Invalid acknowledgement status" }
                val success = status == 1
                pendingAcknowledgements.remove(fileIndex)?.complete(success)
            }

            FRAME_PAUSE -> {
                require(!buffer.hasRemaining()) { "Invalid pause frame" }
                isPaused = true
            }

            FRAME_RESUME -> {
                require(!buffer.hasRemaining()) { "Invalid resume frame" }
                isPaused = false
            }

            FRAME_CANCEL -> {
                require(!buffer.hasRemaining()) { "Invalid cancel frame" }
                isCancelled = true
                receiverFailed = true
                runCatching { currentFileOutputStream?.close() }
                currentFileOutputStream = null
                currentTempFile?.delete()
                _progress.value = _progress.value.copy(error = "Transfer cancelled by peer.")
            }

            else -> throw IllegalArgumentException("Unknown frame type $frameType")
        }
    }

    private fun readSizedString(buffer: ByteBuffer, fieldName: String): String {
        require(buffer.remaining() >= 4) { "Missing $fieldName length" }
        val length = buffer.getInt()
        require(length in 0..MAX_METADATA_BYTES) { "Invalid $fieldName length" }
        require(buffer.remaining() >= length) { "Truncated $fieldName" }
        val bytes = ByteArray(length)
        buffer.get(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    fun setExpectedTransferTotals(fileCount: Int, totalBytes: Long) {
        require(fileCount in 1..FileManifestValidator.MAX_FILES) { "Invalid expected file count" }
        require(totalBytes in 0..FileManifestValidator.MAX_TRANSFER_BYTES) { "Invalid expected transfer size" }
        totalFilesToReceive = fileCount
        totalBytesToReceive = totalBytes
    }

    fun pauseTransfer() {
        isPaused = true
        peerConnectionManager.sendBinaryMessage(byteArrayOf(FRAME_PAUSE))
    }

    fun resumeTransfer() {
        isPaused = false
        peerConnectionManager.sendBinaryMessage(byteArrayOf(FRAME_RESUME))
    }

    fun cancelTransfer() {
        isCancelled = true
        activeJob?.cancel()
        peerConnectionManager.sendBinaryMessage(byteArrayOf(FRAME_CANCEL))
        currentTempFile?.delete()
        pendingAcknowledgements.values.forEach { it.complete(false) }
        pendingAcknowledgements.clear()
        _progress.value = _progress.value.copy(error = "Transfer cancelled.")
    }
}
