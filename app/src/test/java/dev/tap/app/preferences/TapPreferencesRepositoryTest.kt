package dev.tap.app.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TapPreferencesRepositoryTest {
    @Test
    fun `device names normalize for stable favorites`() {
        assertEquals("pixel 10 pro", TapPreferencesRepository.normalizeName("  Pixel 10 Pro "))
    }

    @Test
    fun `everyone visibility enables nearby advertising`() {
        assertTrue(TapPreferencesRepository.shouldAdvertiseNearby(DeviceVisibility.EVERYONE))
    }

    @Test
    fun `restricted visibility disables public nearby advertising`() {
        assertFalse(TapPreferencesRepository.shouldAdvertiseNearby(DeviceVisibility.TRUSTED_ONLY))
        assertFalse(TapPreferencesRepository.shouldAdvertiseNearby(DeviceVisibility.HIDDEN))
    }
}
