package dev.tap.app.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Base64

object TapProtocol {
    const val PROTOCOL_VERSION = 1
    const val SERVICE_NAME = "TAP"
    const val DEFAULT_PORT = 8989
    const val MAX_CONTROL_MESSAGE_BYTES = 16 * 1024
    const val DEFAULT_CHUNK_BYTES = 256 * 1024 // 256 KB chunk size
    const val MAX_ENCRYPTED_CHUNK_BYTES = DEFAULT_CHUNK_BYTES + 32
    const val MAX_FILES_PER_TRANSFER = 1_000
    const val MAX_FILE_BYTES = 100L * 1024 * 1024 * 1024
    const val MAX_TRANSFER_BYTES = 1_000L * 1024 * 1024 * 1024
    const val BLE_SERVICE_UUID = "0000FA01-0000-1000-8000-00805F9B34FB"
    const val NFC_AID = "F04E464354415000"

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }
}

enum class ConnectionMethod {
    NFC_HCE, BLE, QR, DIRECT_IP
}

enum class TransferState {
    IDLE, DISCOVERING, CONNECTING, AWAITING_ACCEPTANCE,
    TRANSFERRING, VERIFYING, COMPLETE, FAILED, CANCELLED
}

enum class TransferDirection {
    SENT, RECEIVED
}

enum class TransferStatus {
    COMPLETED, FAILED, CANCELLED, IN_PROGRESS
}

@Serializable
data class TransferManifest(
    val transferId: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String
)

@Serializable
data class SessionOffer(
    val sessionId: String,
    val deviceName: String,
    val publicKeyBase64: String,
    val connectionMethod: ConnectionMethod = ConnectionMethod.QR,
    val protocolVersion: Int = TapProtocol.PROTOCOL_VERSION,
    val hostAddress: String = "",
    val port: Int = TapProtocol.DEFAULT_PORT
)

@Serializable
data class TransferRequest(
    val sessionId: String,
    val senderName: String,
    val files: List<TransferManifest>,
    val totalBytes: Long,
    val timestamp: Long = System.currentTimeMillis()
)

@Serializable
data class TransferResponse(
    val sessionId: String,
    val accepted: Boolean,
    val reason: String? = null
)

@Serializable
data class ChunkHeader(
    val transferId: String,
    val fileIndex: Int,
    val chunkIndex: Long,
    val totalChunks: Long,
    val offset: Long,
    val size: Int,
    val nonceBase64: String,
    val isLastChunk: Boolean = false
)

@Serializable
data class TransferComplete(
    val transferId: String,
    val fileIndex: Int,
    val sha256: String,
    val success: Boolean = true
)

object TapProtocolValidator {
    private val sha256Pattern = Regex("^[0-9a-fA-F]{64}$")

    fun requestError(request: TransferRequest): String? {
        if (request.sessionId.isBlank()) return "Missing session ID"
        if (request.senderName.isBlank() || request.senderName.length > 128) return "Invalid sender name"
        if (request.files.isEmpty() || request.files.size > TapProtocol.MAX_FILES_PER_TRANSFER) return "Invalid file count"

        var calculatedTotal = 0L
        request.files.forEach { file ->
            if (file.transferId.isBlank() || file.transferId.length > 192) return "Invalid transfer ID"
            if (file.fileName.isBlank() || file.fileName.length > 255) return "Invalid file name"
            if (file.mimeType.length > 255) return "Invalid MIME type"
            if (file.sizeBytes !in 0..TapProtocol.MAX_FILE_BYTES) return "Invalid file size"
            if (!sha256Pattern.matches(file.sha256)) return "Invalid SHA-256 manifest"
            if (calculatedTotal > TapProtocol.MAX_TRANSFER_BYTES - file.sizeBytes) return "Transfer is too large"
            calculatedTotal += file.sizeBytes
        }
        if (request.totalBytes != calculatedTotal || calculatedTotal > TapProtocol.MAX_TRANSFER_BYTES) {
            return "Transfer size does not match manifest"
        }
        return null
    }

    fun chunkError(
        header: ChunkHeader,
        manifest: TransferManifest,
        expectedFileIndex: Int,
        bytesAlreadyReceived: Long
    ): String? {
        if (header.transferId != manifest.transferId || header.fileIndex != expectedFileIndex) return "Chunk target mismatch"
        if (header.chunkIndex < 0 || header.totalChunks <= 0 || header.chunkIndex >= header.totalChunks) return "Invalid chunk index"
        val expectedChunks = (manifest.sizeBytes + TapProtocol.DEFAULT_CHUNK_BYTES - 1) / TapProtocol.DEFAULT_CHUNK_BYTES
        if (header.totalChunks != expectedChunks) return "Invalid chunk count"
        if (header.offset != bytesAlreadyReceived) return "Unexpected chunk offset"
        if (header.size !in 16..TapProtocol.MAX_ENCRYPTED_CHUNK_BYTES) return "Invalid encrypted chunk size"
        val remaining = manifest.sizeBytes - bytesAlreadyReceived
        val expectedLast = remaining <= TapProtocol.DEFAULT_CHUNK_BYTES
        if (header.isLastChunk != expectedLast) return "Incorrect final-chunk marker"
        return null
    }
}

@Serializable
sealed class ControlMessage {
    @Serializable
    data class Offer(val offer: SessionOffer) : ControlMessage()

    @Serializable
    data class Request(val request: TransferRequest) : ControlMessage()

    @Serializable
    data class Response(val response: TransferResponse) : ControlMessage()

    @Serializable
    data class Complete(val complete: TransferComplete) : ControlMessage()

    @Serializable
    data class Cancel(val sessionId: String, val reason: String) : ControlMessage()

    fun toJson(): String = TapProtocol.json.encodeToString(this)

    companion object {
        fun fromJson(jsonStr: String): ControlMessage = TapProtocol.json.decodeFromString(jsonStr)
    }
}

fun encodeToQrPayload(offer: SessionOffer): String {
    return TapProtocol.json.encodeToString(offer)
}

fun decodeQrPayload(payload: String): SessionOffer? {
    return try {
        TapProtocol.json.decodeFromString<SessionOffer>(payload)
    } catch (e: Exception) {
        null
    }
}
