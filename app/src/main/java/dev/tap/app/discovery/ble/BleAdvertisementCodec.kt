package dev.tap.app.discovery.ble

import dev.tap.app.protocol.SessionOffer
import java.nio.charset.StandardCharsets

data class BleAdvertisementPayload(
    val hostAddress: String,
    val port: Int,
    val sessionPrefix: String,
    val deviceName: String
)

/** Compact, legacy-BLE-safe payload that stays below the 31-byte limit. */
object BleAdvertisementCodec {
    const val VERSION: Byte = 1
    const val MAX_SESSION_BYTES = 8
    const val MAX_NAME_BYTES = 10
    const val MAX_PAYLOAD_BYTES = 26

    fun encode(offer: SessionOffer): ByteArray? {
        val ipParts = offer.hostAddress.split('.').mapNotNull { it.toIntOrNull() }
        if (ipParts.size != 4 || ipParts.any { it !in 0..255 } || offer.port !in 1..65535) return null

        val session = offer.sessionId
            .filter { it.code in 0x21..0x7E }
            .take(MAX_SESSION_BYTES)
            .toByteArray(StandardCharsets.US_ASCII)
        if (session.isEmpty()) return null

        val name = offer.deviceName
            .map { if (it.code in 0x20..0x7E) it else '?' }
            .joinToString("")
            .take(MAX_NAME_BYTES)
            .toByteArray(StandardCharsets.US_ASCII)

        return buildList<Byte> {
            add(VERSION)
            ipParts.forEach { add(it.toByte()) }
            add((offer.port shr 8).toByte())
            add((offer.port and 0xFF).toByte())
            add(session.size.toByte())
            addAll(session.toList())
            addAll(name.toList())
        }.toByteArray().takeIf { it.size <= MAX_PAYLOAD_BYTES }
    }

    fun decode(bytes: ByteArray): BleAdvertisementPayload? {
        if (bytes.size !in 9..MAX_PAYLOAD_BYTES || bytes[0] != VERSION) return null
        val port = ((bytes[5].toInt() and 0xFF) shl 8) or (bytes[6].toInt() and 0xFF)
        if (port == 0) return null
        val sessionLength = bytes[7].toInt() and 0xFF
        if (sessionLength !in 1..MAX_SESSION_BYTES || 8 + sessionLength > bytes.size) return null

        val host = (1..4).joinToString(".") { (bytes[it].toInt() and 0xFF).toString() }
        if (host == "0.0.0.0") return null
        val session = String(bytes, 8, sessionLength, StandardCharsets.US_ASCII)
        val nameOffset = 8 + sessionLength
        val name = if (nameOffset < bytes.size) {
            String(bytes, nameOffset, bytes.size - nameOffset, StandardCharsets.US_ASCII).trim()
        } else ""

        return BleAdvertisementPayload(host, port, session, name)
    }
}
