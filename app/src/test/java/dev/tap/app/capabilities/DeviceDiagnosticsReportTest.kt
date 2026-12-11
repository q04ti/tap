package dev.tap.app.capabilities

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceDiagnosticsReportTest {
    private val capabilities = DeviceCapabilities(
        nfcHardware = true,
        nfcEnabled = false,
        bluetoothHardware = true,
        bleScanSupported = true,
        wifiConnected = true,
        wifiSsid = "Private WiFi",
        localIpAddress = "192.168.1.8",
        androidVersion = "Android 16",
        sdkInt = 36,
        deviceModel = "Test Phone",
        manufacturer = "TAP"
    )

    @Test
    fun `report redacts private network details by default`() {
        val report = DeviceDiagnosticsReport.generate(capabilities, "1.8.0")
        assertTrue(report.contains("App version: 1.8.0"))
        assertTrue(report.contains("NFC hardware: Available"))
        assertTrue(report.contains("NFC enabled: Unavailable"))
        assertTrue(report.contains("Private network details: Redacted"))
        assertFalse(report.contains("Private WiFi"))
        assertFalse(report.contains("192.168.1.8"))
    }

    @Test
    fun `private network details are opt in`() {
        val report = DeviceDiagnosticsReport.generate(capabilities, "1.8.0", true)
        assertTrue(report.contains("Private WiFi"))
        assertTrue(report.contains("192.168.1.8"))
    }
}
