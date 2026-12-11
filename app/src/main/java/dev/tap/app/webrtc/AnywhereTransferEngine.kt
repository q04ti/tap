package dev.tap.app.webrtc

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.util.Log
import dev.tap.app.discovery.nfc.NfcSessionExchange
import dev.tap.app.history.TransferHistoryRepository
import dev.tap.app.history.data.TransferRecord
import dev.tap.app.protocol.TransferDirection
import dev.tap.app.protocol.TransferStatus
import dev.tap.app.proximity.*
import dev.tap.app.preferences.TapPreferencesRepository
import dev.tap.app.transfer.TransferQueue
import dev.tap.app.webrtc.model.FileManifestDto
import dev.tap.app.webrtc.model.FileManifestValidator
import dev.tap.app.webrtc.model.SignalingPayload
import dev.tap.app.webrtc.signaling.SignalingListener
import dev.tap.app.webrtc.signaling.TapSignalingClient
import dev.tap.app.webrtc.transfer.WebRtcChunkTransport
import dev.tap.app.webrtc.turn.TurnConfigProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.webrtc.IceCandidate
import java.io.IOException
import java.util.UUID

sealed class AnywhereEngineState {
    object Idle : AnywhereEngineState()
    object Staging : AnywhereEngineState()
    data class CreatingSession(val status: String) : AnywhereEngineState()
    data class WaitingForPeer(
        val sessionCode: String,
        val shareLink: String,
        val expiresAtMillis: Long
    ) : AnywhereEngineState()
    data class PeerConnected(
        val peerDeviceName: String,
        val peerDeviceId: String,
        val sessionCode: String,
        val sasCode: String
    ) : AnywhereEngineState()
    data class IncomingTransferRequest(
        val senderDeviceName: String,
        val senderDeviceId: String,
        val files: List<FileManifestDto>,
        val totalBytes: Long,
        val sasCode: String,
        val continuation: CompletableDeferred<Boolean>
    ) : AnywhereEngineState()
    data class Connecting(val peerName: String, val transportType: WebRtcTransportType) : AnywhereEngineState()
    data class Transferring(val progress: ProximityProgress, val transportType: WebRtcTransportType) : AnywhereEngineState()
    data class Completed(val fileCount: Int, val totalBytes: Long) : AnywhereEngineState()
    data class Error(val message: String) : AnywhereEngineState()
}

/**
 * Unified Anywhere File Transfer Engine for TAP.
 *
 * Coordinates:
 * - True Anywhere Transfer over WebRTC DataChannels (across Wi-Fi, 4G, 5G, NATs)
 * - Automatic STUN NAT discovery and COTURN relay fallback
 * - High-entropy, 8-character session codes and instant share links
 * - Dual-channel signaling (public relay + local subnet UDP multicast)
 * - Ephemeral ECDH key agreement and 6-digit SAS verification
 * - Resumable 64 KB chunk transport with streaming SHA-256 validation
 * - Zero-install NFC proximity initiation & Physical Tap to Share
 * - Offline Nearby fallback over autonomous Wi-Fi Direct when internet is down
 */
class AnywhereTransferEngine(
    private val context: Context,
    val scope: CoroutineScope
) : WebRtcConnectionListener, SignalingListener {

    companion object {
        const val PAIRING_SESSION_LIFETIME_MS = PairingSessionExpiry.LIFETIME_MS
    }

    val deviceId = TapPreferencesRepository.getInstance(context).deviceId
    val deviceName: String = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"

    val securityManager = TransferSecurityManager()
    val turnConfigProvider = TurnConfigProvider(context)
    val signalingClient = TapSignalingClient(context, scope)
    val peerConnectionManager = WebRtcPeerConnectionManager(context, scope, turnConfigProvider)
    val chunkTransport = WebRtcChunkTransport(context, peerConnectionManager, securityManager)
    val p2pManager = ProximityP2pManager(context)
    val proximityEngine = ProximitySharingEngine(context)
    private val historyRepo = TransferHistoryRepository.getInstance(context)

    private val _engineState = MutableStateFlow<AnywhereEngineState>(AnywhereEngineState.Idle)
    val engineState: StateFlow<AnywhereEngineState> = _engineState.asStateFlow()

    private val _stagedFiles = MutableStateFlow<List<ProximityFile>>(emptyList())
    val stagedFiles: StateFlow<List<ProximityFile>> = _stagedFiles.asStateFlow()

    val progress: StateFlow<ProximityProgress> = chunkTransport.progress

    private var pendingManifests: List<FileManifestDto> = emptyList()
    private var remotePublicKeyBase64: String? = null
    private var remoteDeviceName: String = "Remote Device"
    private var remoteDeviceId: String = "receiver"

    fun currentRemotePublicKeyBase64(): String? = remotePublicKeyBase64
    fun currentRemoteDeviceId(): String = remoteDeviceId

    // Synchronization flags to eliminate race conditions
    private var isDataChannelReady = false
    private var isPeerAccepted = false
    private var sessionExpiryJob: Job? = null
    private var sessionExpiresAtMillis: Long = 0L

    init {
        signalingClient.listener = this
        peerConnectionManager.listener = this
    }

    val isInternetAvailable: Boolean
        get() {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }

    // ---------------------------------------------------------------------------------------------
    // FILE STAGING
    // ---------------------------------------------------------------------------------------------
    fun stageUris(uris: List<Uri>) {
        val current = _stagedFiles.value.toMutableList()
        uris.forEach { uri ->
            ProximityFile.fromUri(context, uri)?.let { file ->
                if (current.none { it.uri == file.uri }) current.add(file)
            }
        }
        _stagedFiles.value = current
        if (_engineState.value is AnywhereEngineState.Idle) {
            _engineState.value = AnywhereEngineState.Staging
        }
    }

    fun removeStagedFile(file: ProximityFile) {
        _stagedFiles.value = _stagedFiles.value.filter { it.uri != file.uri }
        if (_stagedFiles.value.isEmpty()) {
            _engineState.value = AnywhereEngineState.Idle
        }
    }

    fun moveStagedFile(file: ProximityFile, offset: Int) {
        val current = _stagedFiles.value
        val currentIndex = current.indexOfFirst { it.uri == file.uri }
        if (currentIndex == -1) return
        _stagedFiles.value = TransferQueue.move(current, currentIndex, offset)
    }

    fun clearStagedFiles() {
        _stagedFiles.value = emptyList()
        _engineState.value = AnywhereEngineState.Idle
        ProximityNdefRepository.clearProximitySession()
    }

    // ---------------------------------------------------------------------------------------------
    // SENDER WORKFLOW
    // ---------------------------------------------------------------------------------------------
    fun startAnywhereShare() {
        val files = _stagedFiles.value
        if (files.isEmpty()) {
            _engineState.value = AnywhereEngineState.Error("No files selected to share.")
            return
        }

        sessionExpiryJob?.cancel()
        sessionExpiryJob = null
        isDataChannelReady = false
        isPeerAccepted = false
        securityManager.beginSession()

        _engineState.value = AnywhereEngineState.CreatingSession("Initializing transfer network...")

        scope.launch(Dispatchers.IO) {
            try {
                // Compute manifests with SHA-256
                val manifests = files.map { file ->
                    val sha = context.contentResolver.openInputStream(file.uri)?.use { stream ->
                        TransferSecurityManager.calculateStreamHash(stream)
                    } ?: throw IOException("Cannot read ${file.name}")
                    FileManifestDto(
                        name = file.name,
                        sizeBytes = file.sizeBytes,
                        mimeType = file.mimeType,
                        sha256 = sha
                    )
                }
                FileManifestValidator.error(manifests, manifests.sumOf { it.sizeBytes })?.let {
                    throw IllegalArgumentException(it)
                }
                pendingManifests = manifests

                val pubKey = securityManager.getPublicKeyBase64()
                sessionExpiresAtMillis = System.currentTimeMillis() + PAIRING_SESSION_LIFETIME_MS
                val code = signalingClient.createSession(
                    deviceId = deviceId,
                    deviceName = deviceName,
                    files = manifests,
                    publicKeyBase64 = pubKey
                )
                scheduleSessionExpiry()

                // Initialize WebRTC PeerConnection
                peerConnectionManager.createPeerConnection()
                peerConnectionManager.startSenderDataChannel()

                // Generate Offer SDP
                peerConnectionManager.createOffer { sdp ->
                    signalingClient.sendSdpOffer(sdp.description)
                }

                // Update Proximity NDEF repository so bringing another phone close initiates via NFC!
                val shareUrl = "https://tap.dev/s/$code"
                val proximityPayload = """{"sessionId":"${signalingClient.currentSessionId}","sessionCode":"$code","senderDeviceName":"$deviceName","host":"$shareUrl"}"""
                val proximityNdef = NfcSessionExchange.createProximityNdefMessage(proximityPayload, shareUrl)
                ProximityNdefRepository.setProximitySession(
                    sessionId = signalingClient.currentSessionId ?: code,
                    ndefBytes = proximityNdef.toByteArray(),
                    webFallbackUrl = shareUrl
                )

                _engineState.value = AnywhereEngineState.WaitingForPeer(
                    sessionCode = code,
                    shareLink = shareUrl,
                    expiresAtMillis = sessionExpiresAtMillis
                )
            } catch (e: Exception) {
                sessionExpiryJob?.cancel()
                sessionExpiryJob = null
                sessionExpiresAtMillis = 0L
                ProximityNdefRepository.clearProximitySession()
                peerConnectionManager.close()
                signalingClient.disconnect()
                _engineState.value = AnywhereEngineState.Error("Failed to initiate transfer session: ${e.message}")
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // RECEIVER WORKFLOW
    // ---------------------------------------------------------------------------------------------
    fun joinAnywhereShare(codeOrId: String) {
        val normalized = TapSignalingClient.normalizeSessionCode(codeOrId)
        if (!TapSignalingClient.isValidSessionCode(normalized)) {
            _engineState.value = AnywhereEngineState.Error("Enter a valid TAP pairing code.")
            return
        }
        sessionExpiryJob?.cancel()
        sessionExpiryJob = null
        _engineState.value = AnywhereEngineState.CreatingSession("Connecting to $normalized...")

        isDataChannelReady = false
        isPeerAccepted = false
        securityManager.beginSession()

        scope.launch(Dispatchers.IO) {
            peerConnectionManager.createPeerConnection()
            val pubKey = securityManager.getPublicKeyBase64()
            signalingClient.joinSession(
                codeOrId = normalized,
                deviceId = deviceId,
                deviceName = deviceName,
                publicKeyBase64 = pubKey
            )
        }
    }

    fun respondToTransferConsent(accepted: Boolean) {
        val currentState = _engineState.value
        if (currentState is AnywhereEngineState.IncomingTransferRequest) {
            currentState.continuation.complete(accepted)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // OFFLINE WI-FI DIRECT FALLBACK
    // ---------------------------------------------------------------------------------------------
    fun startOfflineNearbyShare() {
        _engineState.value = AnywhereEngineState.Connecting("Creating autonomous Wi-Fi Direct group...", WebRtcTransportType.OFFLINE_DIRECT)
        if (p2pManager.isSupported) {
            p2pManager.createAutonomousGroup { ownerIp ->
                if (ownerIp.isNotBlank()) {
                    proximityEngine.activatePhysicalTapToShare(scope)
                } else {
                    _engineState.value = AnywhereEngineState.Error("Failed to create Wi-Fi Direct group. Ensure Wi-Fi is enabled.")
                }
            }
        } else {
            proximityEngine.activatePhysicalTapToShare(scope)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // SIGNALING LISTENER CALLBACKS
    // ---------------------------------------------------------------------------------------------
    override fun onSessionCreated(sessionId: String, sessionCode: String) {
        val shareLink = "https://tap.dev/s/$sessionCode"
        val expiry = sessionExpiresAtMillis.takeIf { it > System.currentTimeMillis() }
            ?: (System.currentTimeMillis() + PAIRING_SESSION_LIFETIME_MS)
        sessionExpiresAtMillis = expiry
        _engineState.value = AnywhereEngineState.WaitingForPeer(sessionCode, shareLink, expiry)
    }

    override fun onPeerJoined(peerDeviceName: String, peerDeviceId: String, peerPublicKeyBase64: String?) {
        sessionExpiryJob?.cancel()
        sessionExpiryJob = null
        sessionExpiresAtMillis = 0L
        this.remoteDeviceName = peerDeviceName
        this.remoteDeviceId = peerDeviceId
        this.remotePublicKeyBase64 = peerPublicKeyBase64

        // Derive SAS code immediately so sender sees the verification code
        val sid = signalingClient.currentSessionId ?: ""
        val sas = if (!peerPublicKeyBase64.isNullOrBlank()) {
            securityManager.calculateSasCode(peerPublicKeyBase64, sid)
        } else "000 000"

        _engineState.value = AnywhereEngineState.PeerConnected(
            peerDeviceName = peerDeviceName,
            peerDeviceId = peerDeviceId,
            sessionCode = signalingClient.currentSessionCode ?: "",
            sasCode = sas
        )

        // 1. Send transfer manifest to peer
        signalingClient.sendTransferManifest(pendingManifests, securityManager.getPublicKeyBase64(), deviceName)

        // 2. Re-send SDP Offer to peer now that peer is actively listening
        val offer = peerConnectionManager.lastGeneratedOffer
        if (offer != null) {
            signalingClient.sendSdpOffer(offer.description)
        } else {
            peerConnectionManager.createOffer { sdp ->
                signalingClient.sendSdpOffer(sdp.description)
            }
        }

        // 3. Re-send all gathered local ICE candidates
        peerConnectionManager.getGatheredLocalCandidates().forEach { cand ->
            signalingClient.sendIceCandidate(cand.sdpMid, cand.sdpMLineIndex, cand.sdp)
        }
    }

    override fun onSdpOfferReceived(sdp: String) {
        peerConnectionManager.handleRemoteOffer(sdp) { answer ->
            signalingClient.sendSdpAnswer(answer.description)
        }
    }

    override fun onSdpAnswerReceived(sdp: String) {
        peerConnectionManager.handleRemoteAnswer(sdp)
    }

    override fun onIceCandidateReceived(sdpMid: String, sdpMLineIndex: Int, candidate: String) {
        peerConnectionManager.addRemoteIceCandidate(sdpMid, sdpMLineIndex, candidate)
    }

    override fun onTransferManifestReceived(payload: SignalingPayload) {
        FileManifestValidator.error(payload.files, payload.totalBytes)?.let { reason ->
            signalingClient.sendTransferResponse(
                accepted = false,
                sasCode = null,
                publicKey = null,
                reason = reason
            )
            _engineState.value = AnywhereEngineState.Error("Rejected invalid transfer: $reason")
            return
        }
        val sid = payload.sessionId
        val remotePub = payload.publicKeyBase64 ?: ""
        remotePublicKeyBase64 = remotePub
        remoteDeviceName = payload.deviceName
        remoteDeviceId = payload.senderId

        // Ephemeral ECDH + SAS
        val sas = if (remotePub.isNotBlank()) securityManager.calculateSasCode(remotePub, sid) else "000 000"
        val derivedKey = if (remotePub.isNotBlank()) {
            securityManager.deriveSessionKey(remotePub, sid, payload.senderId, deviceId)
        } else ByteArray(32)

        chunkTransport.setSessionParameters(derivedKey, sid, sas)
        chunkTransport.setExpectedTransferTotals(payload.files.size, payload.totalBytes)

        val deferred = CompletableDeferred<Boolean>()
        _engineState.value = AnywhereEngineState.IncomingTransferRequest(
            senderDeviceName = payload.deviceName,
            senderDeviceId = payload.senderId,
            files = payload.files,
            totalBytes = payload.totalBytes,
            sasCode = sas,
            continuation = deferred
        )

        scope.launch(Dispatchers.Main) {
            val accepted = deferred.await()
            signalingClient.sendTransferResponse(
                accepted = accepted,
                sasCode = sas,
                publicKey = securityManager.getPublicKeyBase64()
            )

            if (!accepted) {
                _engineState.value = AnywhereEngineState.Idle
                peerConnectionManager.close()
            } else {
                _engineState.value = if (isDataChannelReady) {
                    AnywhereEngineState.Transferring(chunkTransport.progress.value, peerConnectionManager.transportType)
                } else {
                    AnywhereEngineState.Connecting(payload.deviceName, peerConnectionManager.transportType)
                }
            }
        }
    }

    override fun onTransferResponseReceived(accepted: Boolean, sasCode: String?, publicKey: String?, reason: String?) {
        if (!accepted) {
            _engineState.value = AnywhereEngineState.Error("Transfer declined by recipient: ${reason ?: "Declined"}")
            peerConnectionManager.close()
            return
        }

        val sid = signalingClient.currentSessionId ?: ""
        if (!publicKey.isNullOrBlank()) {
            val sas = securityManager.calculateSasCode(publicKey, sid)
            val key = securityManager.deriveSessionKey(publicKey, sid, deviceId, remoteDeviceId)
            chunkTransport.setSessionParameters(key, sid, sas)
        }

        isPeerAccepted = true
        _engineState.value = if (isDataChannelReady) {
            AnywhereEngineState.Transferring(chunkTransport.progress.value, peerConnectionManager.transportType)
        } else {
            AnywhereEngineState.Connecting(remoteDeviceName, peerConnectionManager.transportType)
        }
        checkAndStartSenderTransfer()
    }

    override fun onSessionError(error: String) {
        sessionExpiryJob?.cancel()
        sessionExpiryJob = null
        sessionExpiresAtMillis = 0L
        _engineState.value = AnywhereEngineState.Error(error)
    }

    private fun scheduleSessionExpiry() {
        sessionExpiryJob?.cancel()
        val delayMillis = (sessionExpiresAtMillis - System.currentTimeMillis()).coerceAtLeast(0L)
        sessionExpiryJob = scope.launch {
            delay(delayMillis)
            if (_engineState.value is AnywhereEngineState.WaitingForPeer) {
                ProximityNdefRepository.clearProximitySession()
                signalingClient.disconnect()
                peerConnectionManager.close()
                sessionExpiresAtMillis = 0L
                sessionExpiryJob = null
                _engineState.value = AnywhereEngineState.Error(
                    "Pairing code expired. Start a new share to generate a fresh code."
                )
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // WEBRTC CONNECTION LISTENER CALLBACKS
    // ---------------------------------------------------------------------------------------------
    override fun onIceCandidateGenerated(candidate: IceCandidate) {
        signalingClient.sendIceCandidate(candidate.sdpMid, candidate.sdpMLineIndex, candidate.sdp)
    }

    override fun onConnectionStateChanged(state: WebRtcConnectionState, transportType: WebRtcTransportType) {
        when (state) {
            WebRtcConnectionState.CONNECTED -> {
                Log.d("AnywhereEngine", "WebRTC Connection established via $transportType")
            }
            WebRtcConnectionState.DISCONNECTED -> {
                // Transient state during mobile handover or candidate gathering - await automatic reconnection
                Log.w("AnywhereEngine", "WebRTC temporary ICE disconnection, awaiting reconnection...")
            }
            WebRtcConnectionState.FAILED -> {
                if (_engineState.value !is AnywhereEngineState.Completed) {
                    _engineState.value = AnywhereEngineState.Error("WebRTC connection lost.")
                }
            }
            else -> {}
        }
    }

    override fun onDataChannelReady(isSender: Boolean) {
        isDataChannelReady = true
        if (isSender) {
            checkAndStartSenderTransfer()
        } else {
            _engineState.value = AnywhereEngineState.Transferring(chunkTransport.progress.value, peerConnectionManager.transportType)
        }
    }

    private fun checkAndStartSenderTransfer() {
        if (isDataChannelReady && isPeerAccepted) {
            _engineState.value = AnywhereEngineState.Transferring(chunkTransport.progress.value, peerConnectionManager.transportType)
            chunkTransport.sendFiles(
                scope = scope,
                files = _stagedFiles.value,
                manifests = pendingManifests,
                onCompleted = {
                    val count = _stagedFiles.value.size
                    val bytes = _stagedFiles.value.sumOf { it.sizeBytes }
                    ProximityNdefRepository.clearProximitySession()
                    _engineState.value = AnywhereEngineState.Completed(count, bytes)
                    scope.launch {
                        val baseTransferId = signalingClient.currentSessionId ?: UUID.randomUUID().toString()
                        _stagedFiles.value.forEachIndexed { index, file ->
                            historyRepo.insert(
                                TransferRecord(
                                    transferId = "${baseTransferId}_$index",
                                    fileName = file.name,
                                    fileSize = file.sizeBytes,
                                    mimeType = file.mimeType,
                                    direction = TransferDirection.SENT,
                                    status = TransferStatus.COMPLETED,
                                    peerName = remoteDeviceName,
                                    connectionMethod = "WebRTC Anywhere",
                                    filePath = file.uri.toString()
                                )
                            )
                        }
                    }
                },
                onError = { err ->
                    _engineState.value = AnywhereEngineState.Error(err)
                }
            )
        }
    }

    override fun onBinaryMessageReceived(data: ByteArray) {
        chunkTransport.handleIncomingBinaryFrame(
            bytes = data,
            onFileVerified = { fileIndex, manifest, uri ->
                scope.launch {
                    historyRepo.insert(
                        TransferRecord(
                            transferId = "${signalingClient.currentSessionId ?: UUID.randomUUID()}_$fileIndex",
                            fileName = manifest.name,
                            fileSize = manifest.sizeBytes,
                            mimeType = manifest.mimeType,
                            direction = TransferDirection.RECEIVED,
                            status = TransferStatus.COMPLETED,
                            peerName = remoteDeviceName,
                            connectionMethod = "WebRTC Anywhere",
                            filePath = uri.toString()
                        )
                    )
                }
            },
            onAllCompleted = { count, bytes ->
                ProximityNdefRepository.clearProximitySession()
                _engineState.value = AnywhereEngineState.Completed(count, bytes)
            },
            onError = { err ->
                _engineState.value = AnywhereEngineState.Error(err)
            }
        )
    }

    override fun onError(message: String) {
        _engineState.value = AnywhereEngineState.Error(message)
    }

    fun cancelActiveTransfer() {
        sessionExpiryJob?.cancel()
        sessionExpiryJob = null
        sessionExpiresAtMillis = 0L
        isDataChannelReady = false
        isPeerAccepted = false
        ProximityNdefRepository.clearProximitySession()
        chunkTransport.cancelTransfer()
        peerConnectionManager.close()
        signalingClient.disconnect()
        _engineState.value = AnywhereEngineState.Idle
    }

    fun pauseTransfer() {
        chunkTransport.pauseTransfer()
    }

    fun resumeTransfer() {
        chunkTransport.resumeTransfer()
    }
}
