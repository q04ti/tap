package dev.tap.app.webrtc.signaling

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import dev.tap.app.webrtc.model.FileManifestDto
import dev.tap.app.webrtc.model.SignalingPayload
import dev.tap.app.webrtc.model.SignalingType
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.*
import java.net.*
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

interface SignalingListener {
    fun onSessionCreated(sessionId: String, sessionCode: String)
    fun onPeerJoined(peerDeviceName: String, peerDeviceId: String, peerPublicKeyBase64: String?)
    fun onSdpOfferReceived(sdp: String)
    fun onSdpAnswerReceived(sdp: String)
    fun onIceCandidateReceived(sdpMid: String, sdpMLineIndex: Int, candidate: String)
    fun onTransferManifestReceived(payload: SignalingPayload)
    fun onTransferResponseReceived(accepted: Boolean, sasCode: String?, publicKey: String?, reason: String?)
    fun onSessionError(error: String)
}

/**
 * Dual-channel WebRTC signaling client.
 *
 * Implements complementary signaling channels for best-effort connectivity:
 * 1. Global Zero-Config Relay (ntfy.sh WSS + HTTP POST):
 *    - Connects across different Wi-Fi networks, cellular 4G/5G, and NATs globally.
 *    - Real-time WebSocket subscriptions on high-entropy ephemeral session topics.
 * 2. Local LAN UDP Multicast & TCP Socket Signaling:
 *    - Operates entirely offline without internet on the same Wi-Fi or mobile hotspot.
 *    - Broadcasts on UDP port 52837 and falls back to a direct TCP signaling socket.
 * 3. In-process loopback registry for JVM unit testing.
 *
 * Exclusively transports ephemeral handshake tokens and SDP metadata; never transfers files.
 */
class TapSignalingClient(
    private val context: Context,
    private val scope: CoroutineScope
) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val okHttpClient = OkHttpClient.Builder()
        .pingInterval(15, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private var webSocket: WebSocket? = null
    var listener: SignalingListener? = null

    private val prefs = context.getSharedPreferences("tap_signaling_prefs", Context.MODE_PRIVATE)

    companion object {
        private const val TAG = "TapSignaling"
        const val NTFY_BASE_URL = "https://ntfy.sh"
        const val NTFY_WSS_BASE = "wss://ntfy.sh"
        const val PREF_SIGNALING_URL = "signaling_url"
        const val LAN_UDP_PORT = 52837

        // In-memory registry for local/testing loopback signaling
        private val localSessionRegistry = ConcurrentHashMap<String, MutableList<TapSignalingClient>>()
        private val codeToSessionMap = ConcurrentHashMap<String, String>()
        private const val SESSION_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private const val SESSION_CODE_LENGTH = 8
        private const val MAX_SIGNALING_MESSAGE_CHARS = 512 * 1024
        private val secureRandom = SecureRandom()

        fun normalizeSessionCode(raw: String): String {
            val trimmed = raw.trim().uppercase()
            if (trimmed.contains("TAP.DEV/S/")) {
                return trimmed.substringAfter("TAP.DEV/S/").substringBefore("?").substringBefore("/")
            }
            if (trimmed.matches(Regex("^[0-9]{4}$"))) {
                return "TAP-$trimmed"
            }
            if (trimmed.matches(Regex("^[A-Z0-9]{4,8}$")) && !trimmed.startsWith("TAP-")) {
                return "TAP-$trimmed"
            }
            return trimmed
        }

        /** Generates a 40-bit, human-readable pairing code without ambiguous characters. */
        fun generateSessionCode(): String {
            val suffix = buildString(SESSION_CODE_LENGTH) {
                repeat(SESSION_CODE_LENGTH) {
                    append(SESSION_CODE_ALPHABET[secureRandom.nextInt(SESSION_CODE_ALPHABET.length)])
                }
            }
            return "TAP-$suffix"
        }

        fun isValidSessionCode(raw: String): Boolean =
            normalizeSessionCode(raw).matches(Regex("^TAP-[A-Z0-9]{4,8}$"))
    }

    var currentSessionId: String? = null
        private set

    var currentSessionCode: String? = null
        private set

    var localDeviceId: String = "tap_${UUID.randomUUID().toString().take(8)}"

    var isConnected: Boolean = false
        private set

    private var activeTopic: String? = null
    private var lanBroadcastJob: Job? = null
    private var lanListenJob: Job? = null
    private var lanServerSocket: ServerSocket? = null
    private var lanTcpSignalingSocket: Socket? = null
    private var joinRetryJob: Job? = null
    @Volatile
    private var hasHandshakeStarted: Boolean = false
    @Volatile
    private var isSessionHost: Boolean = false
    @Volatile
    private var hasAuthoritativeSessionId: Boolean = false

    fun getSignalingUrl(): String = prefs.getString(PREF_SIGNALING_URL, NTFY_WSS_BASE) ?: NTFY_WSS_BASE

    fun setSignalingUrl(url: String) {
        prefs.edit().putString(PREF_SIGNALING_URL, url).apply()
    }

    /**
     * Connects to signaling for an active session topic.
     */
    fun connect() {
        val code = currentSessionCode ?: return
        subscribeToTopic(code)
        startLanSignaling(code)
    }

    private fun subscribeToTopic(code: String) {
        val cleanCode = code.replace("-", "").lowercase()
        val topic = "tap_v140_$cleanCode"
        activeTopic = topic

        try {
            webSocket?.close(1000, "Switching session")
        } catch (_: Exception) {}

        val wssUrl = "$NTFY_WSS_BASE/$topic/ws?since=10m"
        Log.d(TAG, "Subscribing to public signaling: $wssUrl")

        val request = Request.Builder().url(wssUrl).build()
        webSocket = okHttpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                isConnected = true
                Log.d(TAG, "Signaling WebSocket connected to topic $topic")
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleIncomingNtfyMessage(text)
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                Log.w(TAG, "Signaling WebSocket error on topic $topic: ${t.message}")
                isConnected = false
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                isConnected = false
            }
        })
    }

    fun disconnect() {
        joinRetryJob?.cancel()
        joinRetryJob = null
        hasHandshakeStarted = false
        try {
            webSocket?.close(1000, "User disconnected")
        } catch (_: Exception) {}
        webSocket = null
        isConnected = false

        lanBroadcastJob?.cancel()
        lanListenJob?.cancel()
        try { lanServerSocket?.close() } catch (_: Exception) {}
        try { lanTcpSignalingSocket?.close() } catch (_: Exception) {}

        currentSessionId?.let { sid ->
            localSessionRegistry[sid]?.remove(this)
            if (isSessionHost) {
                currentSessionCode?.let { code -> codeToSessionMap.remove(code, sid) }
            }
        }
        currentSessionId = null
        currentSessionCode = null
        isSessionHost = false
        hasAuthoritativeSessionId = false
        activeTopic = null
    }

    fun createSession(
        deviceId: String,
        deviceName: String,
        files: List<FileManifestDto>,
        publicKeyBase64: String
    ): String {
        this.localDeviceId = deviceId
        val sessionId = "sess_${UUID.randomUUID().toString().take(8)}"
        val sessionCode = generateSessionCode()
        currentSessionId = sessionId
        currentSessionCode = sessionCode
        isSessionHost = true
        hasAuthoritativeSessionId = true

        // Register in loopback registry
        localSessionRegistry.getOrPut(sessionId) { mutableListOf() }.add(this)
        codeToSessionMap[sessionCode] = sessionId

        // Start listening on public relay and local LAN
        subscribeToTopic(sessionCode)
        startLanSignaling(sessionCode, isSender = true)

        val payload = SignalingPayload(
            type = SignalingType.SESSION_CREATED,
            sessionId = sessionId,
            sessionCode = sessionCode,
            senderId = deviceId,
            deviceName = deviceName,
            files = files,
            totalBytes = files.sumOf { it.sizeBytes },
            publicKeyBase64 = publicKeyBase64
        )

        sendPayload(payload)
        listener?.onSessionCreated(sessionId, sessionCode)
        return sessionCode
    }

    fun joinSession(
        codeOrId: String,
        deviceId: String,
        deviceName: String,
        publicKeyBase64: String
    ): Boolean {
        this.localDeviceId = deviceId
        val normalized = normalizeSessionCode(codeOrId)
        if (!isValidSessionCode(normalized)) return false
        val mappedSessionId = codeToSessionMap[normalized]
        val targetSessionId = mappedSessionId ?: "sess_${normalized.replace("-", "").take(8)}"
        currentSessionId = targetSessionId
        currentSessionCode = normalized
        isSessionHost = false
        hasAuthoritativeSessionId = mappedSessionId != null

        localSessionRegistry.getOrPut(targetSessionId) { mutableListOf() }.add(this)

        // Connect to the session's topic on public relay and local LAN
        subscribeToTopic(normalized)
        startLanSignaling(normalized, isSender = false)

        hasHandshakeStarted = false
        val payload = SignalingPayload(
            type = SignalingType.SESSION_JOIN,
            sessionId = targetSessionId,
            sessionCode = normalized,
            receiverId = "", // Broadcast to session host so sender accepts it without filtering
            senderId = deviceId,
            deviceName = deviceName,
            publicKeyBase64 = publicKeyBase64
        )

        sendPayload(payload)

        // Resilient handshake retry: if WebSocket was establishing or sender missed the first packet,
        // periodically re-broadcast SESSION_JOIN every 2s until offer or manifest arrives (up to 4 times)
        joinRetryJob?.cancel()
        joinRetryJob = scope.launch(Dispatchers.IO) {
            var attempt = 0
            while (isActive && attempt < 4 && !hasHandshakeStarted) {
                delay(2000)
                if (hasHandshakeStarted) break
                Log.d(TAG, "Re-broadcasting SESSION_JOIN retry #$attempt")
                sendPayload(payload)
                attempt++
            }
        }
        return true
    }

    fun sendSdpOffer(sdp: String) {
        val sid = currentSessionId ?: return
        sendPayload(
            SignalingPayload(
                type = SignalingType.SDP_OFFER,
                sessionId = sid,
                sessionCode = currentSessionCode ?: "",
                senderId = localDeviceId,
                sdp = sdp
            )
        )
    }

    fun sendSdpAnswer(sdp: String) {
        val sid = currentSessionId ?: return
        sendPayload(
            SignalingPayload(
                type = SignalingType.SDP_ANSWER,
                sessionId = sid,
                sessionCode = currentSessionCode ?: "",
                senderId = localDeviceId,
                receiverId = "",
                sdp = sdp
            )
        )
    }

    fun sendIceCandidate(sdpMid: String, sdpMLineIndex: Int, candidate: String) {
        val sid = currentSessionId ?: return
        sendPayload(
            SignalingPayload(
                type = SignalingType.ICE_CANDIDATE,
                sessionId = sid,
                sessionCode = currentSessionCode ?: "",
                senderId = localDeviceId,
                sdpMid = sdpMid,
                sdpMLineIndex = sdpMLineIndex,
                candidate = candidate
            )
        )
    }

    fun sendTransferResponse(accepted: Boolean, sasCode: String?, publicKey: String?, reason: String? = null) {
        val sid = currentSessionId ?: return
        sendPayload(
            SignalingPayload(
                type = SignalingType.TRANSFER_RESPONSE,
                sessionId = sid,
                sessionCode = currentSessionCode ?: "",
                senderId = localDeviceId,
                receiverId = "",
                accepted = accepted,
                sasCode = sasCode,
                publicKeyBase64 = publicKey,
                rejectionReason = reason
            )
        )
    }

    fun sendTransferManifest(files: List<FileManifestDto>, publicKeyBase64: String, deviceName: String) {
        val sid = currentSessionId ?: return
        sendPayload(
            SignalingPayload(
                type = SignalingType.TRANSFER_MANIFEST,
                sessionId = sid,
                sessionCode = currentSessionCode ?: "",
                senderId = localDeviceId,
                deviceName = deviceName,
                files = files,
                totalBytes = files.sumOf { it.sizeBytes },
                publicKeyBase64 = publicKeyBase64
            )
        )
    }

    fun sendPayload(payload: SignalingPayload) {
        val text = json.encodeToString(payload)
        val topic = activeTopic ?: currentSessionCode?.let { "tap_v140_${it.replace("-", "").lowercase()}" }

        // 1. Publish to ntfy.sh HTTP endpoint (instantly pushes to subscribers via WebSocket)
        if (topic != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    val mediaType = "text/plain; charset=utf-8".toMediaType()
                    val body = text.toRequestBody(mediaType)
                    val request = Request.Builder()
                        .url("$NTFY_BASE_URL/$topic")
                        .post(body)
                        .build()

                    okHttpClient.newCall(request).enqueue(object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            Log.w(TAG, "Failed to publish signaling to ntfy: ${e.message}")
                        }
                        override fun onResponse(call: Call, response: Response) {
                            response.close()
                        }
                    })
                } catch (e: Exception) {
                    Log.w(TAG, "Error posting to ntfy topic: ${e.message}")
                }
            }
        }

        // 2. Publish to direct LAN TCP socket if connected
        lanTcpSignalingSocket?.let { sock ->
            scope.launch(Dispatchers.IO) {
                try {
                    val out = DataOutputStream(sock.getOutputStream())
                    out.writeUTF(text)
                    out.flush()
                } catch (_: Exception) {}
            }
        }

        // 3. Local In-Process Loopback Dispatch (for testing on same device)
        scope.launch(Dispatchers.Default) {
            val sid = payload.sessionId
            val peers = localSessionRegistry[sid] ?: return@launch
            peers.forEach { peer ->
                if (peer != this@TapSignalingClient) {
                    peer.handleIncomingPayload(payload)
                }
            }
        }
    }

    private fun handleIncomingNtfyMessage(rawText: String) {
        if (rawText.length > MAX_SIGNALING_MESSAGE_CHARS) {
            Log.w(TAG, "Ignoring oversized signaling message")
            return
        }
        try {
            // Ntfy delivers JSON events: {"event":"message","topic":"...","message":"<payload>"}
            val jsonElement = json.parseToJsonElement(rawText)
            val eventType = jsonElement.jsonObject["event"]?.jsonPrimitive?.content

            if (eventType == "message") {
                val innerMessage = jsonElement.jsonObject["message"]?.jsonPrimitive?.content ?: return
                if (innerMessage.length > MAX_SIGNALING_MESSAGE_CHARS) return
                val payload = json.decodeFromString<SignalingPayload>(innerMessage)
                // Filter out echoes sent by this local device, but always accept SESSION_JOIN and targeted/broadcast messages
                if (payload.senderId != localDeviceId && (payload.receiverId.isBlank() || payload.receiverId == localDeviceId || payload.type == SignalingType.SESSION_JOIN)) {
                    handleIncomingPayload(payload)
                }
            } else if (rawText.contains("\"type\":")) {
                // Direct signaling payload fallback
                val payload = json.decodeFromString<SignalingPayload>(rawText)
                if (payload.senderId != localDeviceId && (payload.receiverId.isBlank() || payload.receiverId == localDeviceId || payload.type == SignalingType.SESSION_JOIN)) {
                    handleIncomingPayload(payload)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error handling incoming ntfy message: ${e.message}")
        }
    }

    fun handleIncomingPayload(payload: SignalingPayload) {
        if (!acceptAndAdoptSession(payload)) return

        scope.launch(Dispatchers.Main) {
            when (payload.type) {
                SignalingType.SESSION_CREATED -> {
                    // A receiver uses this replayed announcement to learn the host's real session ID.
                    // onSessionCreated is sender-only UI state and is emitted locally by createSession().
                }
                SignalingType.SESSION_JOIN -> {
                    val peerId = if (payload.receiverId.isNotBlank()) payload.receiverId else payload.senderId
                    listener?.onPeerJoined(payload.deviceName, peerId, payload.publicKeyBase64)
                }
                SignalingType.SDP_OFFER -> {
                    hasHandshakeStarted = true
                    joinRetryJob?.cancel()
                    payload.sdp?.let { listener?.onSdpOfferReceived(it) }
                }
                SignalingType.SDP_ANSWER -> {
                    payload.sdp?.let { listener?.onSdpAnswerReceived(it) }
                }
                SignalingType.ICE_CANDIDATE -> {
                    if (payload.candidate != null && payload.sdpMid != null) {
                        listener?.onIceCandidateReceived(payload.sdpMid, payload.sdpMLineIndex, payload.candidate)
                    }
                }
                SignalingType.TRANSFER_MANIFEST -> {
                    hasHandshakeStarted = true
                    joinRetryJob?.cancel()
                    listener?.onTransferManifestReceived(payload)
                }
                SignalingType.TRANSFER_RESPONSE -> {
                    listener?.onTransferResponseReceived(payload.accepted, payload.sasCode, payload.publicKeyBase64, payload.rejectionReason)
                }
                SignalingType.SESSION_ERROR -> {
                    listener?.onSessionError(payload.errorMessage ?: "Signaling session error")
                }
                else -> {}
            }
        }
    }

    @Synchronized
    private fun acceptAndAdoptSession(payload: SignalingPayload): Boolean {
        val expectedCode = currentSessionCode ?: return false
        if (normalizeSessionCode(payload.sessionCode) != normalizeSessionCode(expectedCode)) return false
        if (payload.senderId == localDeviceId) return false

        if (isSessionHost) {
            // A remote joiner only knows the pairing code until the host answers, so its provisional
            // session ID must not be used to reject the initial join request.
            return payload.type == SignalingType.SESSION_JOIN || payload.sessionId == currentSessionId
        }

        if (payload.type == SignalingType.SESSION_JOIN) return false
        if (hasAuthoritativeSessionId) return payload.sessionId == currentSessionId
        if (!payload.sessionId.matches(Regex("^sess_[A-Za-z0-9_-]{8,64}$"))) return false

        val previousId = currentSessionId
        if (previousId != payload.sessionId) {
            previousId?.let { localSessionRegistry[it]?.remove(this) }
            currentSessionId = payload.sessionId
            localSessionRegistry.getOrPut(payload.sessionId) { mutableListOf() }.let { peers ->
                if (!peers.contains(this)) peers.add(this)
            }
            codeToSessionMap[expectedCode] = payload.sessionId
        }
        hasAuthoritativeSessionId = true
        return true
    }

    // ---------------------------------------------------------------------------------------------
    // LOCAL LAN UDP MULTICAST & TCP SIGNALING FALLBACK (ZERO-INTERNET CONNECTIVITY)
    // ---------------------------------------------------------------------------------------------
    private fun startLanSignaling(sessionCode: String, isSender: Boolean = false) {
        lanBroadcastJob?.cancel()
        lanListenJob?.cancel()

        lanListenJob = scope.launch(Dispatchers.IO) {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(InetSocketAddress(LAN_UDP_PORT))
                    soTimeout = 3000
                }

                val buffer = ByteArray(2048)
                val packet = DatagramPacket(buffer, buffer.size)

                while (isActive) {
                    try {
                        socket.receive(packet)
                        val msg = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val parts = msg.split(":")
                        if (parts.size >= 4 && parts[0] == "TAP_LAN") {
                            val code = parts[1]
                            val action = parts[2]
                            val hostIp = packet.address.hostAddress ?: ""
                            val port = parts[3].toIntOrNull() ?: 0

                            if (code.equals(sessionCode.replace("-", ""), ignoreCase = true)) {
                                if (isSender && action == "QUERY" && port > 0) {
                                    // Reply with announce
                                    lanServerSocket?.localPort?.let { myPort ->
                                        val reply = "TAP_LAN:$code:ANNOUNCE:$myPort".toByteArray()
                                        socket.send(DatagramPacket(reply, reply.size, packet.address, LAN_UDP_PORT))
                                    }
                                } else if (!isSender && action == "ANNOUNCE" && port > 0 && lanTcpSignalingSocket == null) {
                                    // Connect directly via TCP to sender
                                    connectLanTcp(hostIp, port)
                                }
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                    } catch (_: Exception) {}
                }
            } catch (_: Exception) {
            } finally {
                try { socket?.close() } catch (_: Exception) {}
            }
        }

        if (isSender) {
            // Open local TCP server for LAN signaling
            scope.launch(Dispatchers.IO) {
                try {
                    val server = ServerSocket(0).also { lanServerSocket = it }
                    val myPort = server.localPort

                    // Periodically broadcast UDP announce
                    lanBroadcastJob = launch {
                        val udp = DatagramSocket().apply { broadcast = true }
                        val code = sessionCode.replace("-", "")
                        val payload = "TAP_LAN:$code:ANNOUNCE:$myPort".toByteArray()
                        val broadcastAddr = InetAddress.getByName("255.255.255.255")

                        while (isActive) {
                            try {
                                udp.send(DatagramPacket(payload, payload.size, broadcastAddr, LAN_UDP_PORT))
                            } catch (_: Exception) {}
                            delay(1500)
                        }
                        udp.close()
                    }

                    while (isActive) {
                        val client = server.accept()
                        lanTcpSignalingSocket = client
                        listenToLanTcp(client)
                    }
                } catch (_: Exception) {}
            }
        } else {
            // Receiver: periodically broadcast UDP query
            lanBroadcastJob = scope.launch(Dispatchers.IO) {
                val udp = DatagramSocket().apply { broadcast = true }
                val code = sessionCode.replace("-", "")
                val payload = "TAP_LAN:$code:QUERY:0".toByteArray()
                val broadcastAddr = InetAddress.getByName("255.255.255.255")

                while (isActive && lanTcpSignalingSocket == null) {
                    try {
                        udp.send(DatagramPacket(payload, payload.size, broadcastAddr, LAN_UDP_PORT))
                    } catch (_: Exception) {}
                    delay(1500)
                }
                udp.close()
            }
        }
    }

    private fun connectLanTcp(host: String, port: Int) {
        scope.launch(Dispatchers.IO) {
            try {
                val sock = Socket(host, port)
                sock.tcpNoDelay = true
                lanTcpSignalingSocket = sock
                listenToLanTcp(sock)
            } catch (_: Exception) {}
        }
    }

    private fun listenToLanTcp(sock: Socket) {
        scope.launch(Dispatchers.IO) {
            try {
                val input = DataInputStream(sock.getInputStream())
                while (isActive && !sock.isClosed) {
                    val text = input.readUTF()
                    val payload = json.decodeFromString<SignalingPayload>(text)
                    if (payload.senderId != localDeviceId) {
                        handleIncomingPayload(payload)
                    }
                }
            } catch (_: Exception) {}
        }
    }
}
