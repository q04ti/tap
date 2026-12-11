package dev.tap.app.webrtc

import org.junit.Assert.assertEquals
import org.junit.Test

class PairingSessionExpiryTest {
    @Test
    fun `remaining seconds round up and never become negative`() {
        assertEquals(60L, PairingSessionExpiry.secondsRemaining(60_000L, 0L))
        assertEquals(1L, PairingSessionExpiry.secondsRemaining(1L, 0L))
        assertEquals(0L, PairingSessionExpiry.secondsRemaining(1_000L, 1_001L))
    }

    @Test
    fun `formats pairing countdown`() {
        assertEquals("10:00", PairingSessionExpiry.format(600L))
        assertEquals("0:09", PairingSessionExpiry.format(9L))
        assertEquals("0:00", PairingSessionExpiry.format(-1L))
    }
}
