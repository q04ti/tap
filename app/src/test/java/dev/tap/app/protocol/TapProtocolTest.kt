package dev.tap.app.protocol

import org.junit.Assert.*
import org.junit.Test

class TapProtocolTest {

    @Test
    fun testSessionOfferSerialization() {
        val offer = SessionOffer(
            sessionId = "test-session-12345",
            deviceName = "Galaxy A54 5G",
            publicKeyBase64 = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE...",
            connectionMethod = ConnectionMethod.QR,
            hostAddress = "192.168.1.50",
            port = 8989
        )

        val jsonStr = TapProtocol.json.encodeToString(offer)
        val decoded = TapProtocol.json.decodeFromString<SessionOffer>(jsonStr)

        assertEquals(offer.sessionId, decoded.sessionId)
        assertEquals(offer.deviceName, decoded.deviceName)
        assertEquals(offer.hostAddress, decoded.hostAddress)
        assertEquals(offer.port, decoded.port)
        assertEquals(offer.connectionMethod, decoded.connectionMethod)
    }

    @Test
    fun testQrPayloadEncodingDecoding() {
        val offer = SessionOffer(
            sessionId = "qr-bootstrap-987",
            deviceName = "TAP Sender",
            publicKeyBase64 = "KEY123",
            connectionMethod = ConnectionMethod.QR,
            hostAddress = "10.0.0.15",
            port = 8989
        )

        val payload = encodeToQrPayload(offer)
        val decoded = decodeQrPayload(payload)

        assertNotNull(decoded)
        assertEquals(offer.sessionId, decoded?.sessionId)
        assertEquals(offer.hostAddress, decoded?.hostAddress)
    }

    @Test
    fun testTransferRequestSerialization() {
        val manifest = TransferManifest(
            transferId = "transfer_0",
            fileName = "vacation.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 2048576L,
            sha256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        )

        val request = TransferRequest(
            sessionId = "session_abc",
            senderName = "Alice Phone",
            files = listOf(manifest),
            totalBytes = 2048576L
        )

        val jsonStr = TapProtocol.json.encodeToString(request)
        val decoded = TapProtocol.json.decodeFromString<TransferRequest>(jsonStr)

        assertEquals(request.sessionId, decoded.sessionId)
        assertEquals(request.senderName, decoded.senderName)
        assertEquals(1, decoded.files.size)
        assertEquals("vacation.jpg", decoded.files[0].fileName)
    }

    @Test
    fun testTransferRequestValidationRejectsMismatchedTotalsAndHashes() {
        val validManifest = TransferManifest(
            transferId = "transfer_0",
            fileName = "safe.bin",
            mimeType = "application/octet-stream",
            sizeBytes = 1024,
            sha256 = "a".repeat(64)
        )
        val valid = TransferRequest("session_abc", "Sender", listOf(validManifest), 1024)
        assertNull(TapProtocolValidator.requestError(valid))
        assertNotNull(TapProtocolValidator.requestError(valid.copy(totalBytes = 2048)))
        assertNotNull(
            TapProtocolValidator.requestError(
                valid.copy(files = listOf(validManifest.copy(sha256 = "not-a-hash")))
            )
        )
    }

    @Test
    fun testChunkValidationRejectsOffsetsAndOversizedAllocations() {
        val manifest = TransferManifest("t0", "safe.bin", "application/octet-stream", 512, "b".repeat(64))
        val valid = ChunkHeader("t0", 0, 0, 1, 0, 528, "nonce", true)
        assertNull(TapProtocolValidator.chunkError(valid, manifest, 0, 0))
        assertNotNull(TapProtocolValidator.chunkError(valid.copy(offset = 10), manifest, 0, 0))
        assertNotNull(
            TapProtocolValidator.chunkError(
                valid.copy(size = TapProtocol.MAX_ENCRYPTED_CHUNK_BYTES + 1),
                manifest,
                0,
                0
            )
        )
    }
}
