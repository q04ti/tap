package dev.tap.app.webrtc.model

import kotlinx.serialization.Serializable

@Serializable
enum class SignalingType {
    SESSION_CREATE,
    SESSION_CREATED,
    SESSION_JOIN,
    SESSION_JOINED,
    SDP_OFFER,
    SDP_ANSWER,
    ICE_CANDIDATE,
    TRANSFER_MANIFEST,
    TRANSFER_RESPONSE,
    TRANSFER_PROGRESS,
    TRANSFER_CANCEL,
    SESSION_ERROR,
    HEARTBEAT
}

@Serializable
data class FileManifestDto(
    val name: String,
    val sizeBytes: Long,
    val mimeType: String,
    val sha256: String
)

@Serializable
data class SignalingPayload(
    val type: SignalingType,
    val sessionId: String,
    val sessionCode: String = "",
    val senderId: String = "",
    val receiverId: String = "",
    val deviceName: String = "",
    val sdp: String? = null,
    val sdpMid: String? = null,
    val sdpMLineIndex: Int = 0,
    val candidate: String? = null,
    val files: List<FileManifestDto> = emptyList(),
    val totalBytes: Long = 0L,
    val accepted: Boolean = false,
    val rejectionReason: String? = null,
    val sasCode: String? = null,
    val publicKeyBase64: String? = null,
    val errorMessage: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)

object FileManifestValidator {
    const val MAX_FILES = 1_000
    const val MAX_FILE_BYTES = 100L * 1024 * 1024 * 1024
    const val MAX_TRANSFER_BYTES = 1_000L * 1024 * 1024 * 1024
    private val sha256Pattern = Regex("^[0-9a-fA-F]{64}$")

    fun error(files: List<FileManifestDto>, declaredTotalBytes: Long): String? {
        if (files.isEmpty() || files.size > MAX_FILES) return "Invalid file count"

        var calculatedTotal = 0L
        files.forEach { file ->
            if (file.name.isBlank() || file.name.length > 255) return "Invalid file name"
            if (file.mimeType.isBlank() || file.mimeType.length > 255) return "Invalid MIME type"
            if (file.sizeBytes !in 0..MAX_FILE_BYTES) return "Invalid file size"
            if (!sha256Pattern.matches(file.sha256)) return "Invalid SHA-256 manifest"
            if (calculatedTotal > MAX_TRANSFER_BYTES - file.sizeBytes) return "Transfer is too large"
            calculatedTotal += file.sizeBytes
        }

        if (declaredTotalBytes != calculatedTotal || calculatedTotal > MAX_TRANSFER_BYTES) {
            return "Transfer size does not match manifest"
        }
        return null
    }
}

data class TurnServerConfig(
    val uri: String,
    val username: String? = null,
    val credential: String? = null
)
