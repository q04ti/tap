package dev.tap.app.discovery.ble

import dev.tap.app.protocol.ConnectionMethod
import dev.tap.app.protocol.SessionOffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BleAdvertisementCodecTest {
    private fun offer(host: String = "192.168.49.1", port: Int = 8988) = SessionOffer(
        sessionId = "session-123456789",
        deviceName = "Galaxy Pixel Phone",
        publicKeyBase64 = "",
        connectionMethod = ConnectionMethod.BLE,
        hostAddress = host,
        port = port
    )

    @Test
    fun `compact advertisement round trips within legacy BLE limit`() {
        val encoded = BleAdvertisementCodec.encode(offer())!!
        val decoded = BleAdvertisementCodec.decode(encoded)!!

        assertTrue(encoded.size <= BleAdvertisementCodec.MAX_PAYLOAD_BYTES)
        assertEquals("192.168.49.1", decoded.hostAddress)
        assertEquals(8988, decoded.port)
        assertEquals("session-", decoded.sessionPrefix)
        assertEquals("Galaxy Pix", decoded.deviceName)
    }

    @Test
    fun `invalid network endpoints are never advertised`() {
        assertNull(BleAdvertisementCodec.encode(offer(host = "not-an-ip")))
        assertNull(BleAdvertisementCodec.encode(offer(host = "256.1.1.1")))
        assertNull(BleAdvertisementCodec.encode(offer(port = 0)))
    }

    @Test
    fun `malformed or unsupported payloads are rejected`() {
        assertNull(BleAdvertisementCodec.decode(byteArrayOf()))
        assertNull(BleAdvertisementCodec.decode(ByteArray(9) { 0 }))
        val invalidSessionLength = byteArrayOf(1, 192.toByte(), 168.toByte(), 1, 2, 0x23, 0x1C, 9, 1)
        assertNull(BleAdvertisementCodec.decode(invalidSessionLength))
    }
}
