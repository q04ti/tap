package dev.tap.app.capabilities

object DeviceDiagnosticsReport {
    fun generate(
        capabilities: DeviceCapabilities,
        appVersion: String,
        includePrivateNetworkDetails: Boolean = false
    ): String = buildString {
        appendLine("TAP Device Diagnostics")
        appendLine("App version: $appVersion")
        appendLine("Device: ${capabilities.manufacturer} ${capabilities.deviceModel}".trim())
        appendLine("Android: ${capabilities.androidVersion} (API ${capabilities.sdkInt})")
        capabilities.oneUiVersion?.let { appendLine("Platform skin: $it") }
        appendLine()
        appendLine("NFC hardware: ${status(capabilities.nfcHardware)}")
        appendLine("NFC enabled: ${status(capabilities.nfcEnabled)}")
        appendLine("NFC reader/writer: ${status(capabilities.nfcReaderWriter)}")
        appendLine("Host Card Emulation: ${status(capabilities.nfcHce)}")
        appendLine("Bluetooth hardware: ${status(capabilities.bluetoothHardware)}")
        appendLine("Bluetooth enabled: ${status(capabilities.bluetoothEnabled)}")
        appendLine("BLE scan: ${status(capabilities.bleScanSupported)}")
        appendLine("BLE advertise: ${status(capabilities.bleAdvertiseSupported)}")
        appendLine("Wi-Fi connected: ${status(capabilities.wifiConnected)}")
        appendLine("Cellular only: ${status(capabilities.isCellularOnly)}")
        appendLine("Camera: ${status(capabilities.cameraAvailable)}")
        appendLine("Quick Share: ${status(capabilities.quickShareAvailable)}")
        if (includePrivateNetworkDetails) {
            appendLine("Wi-Fi SSID: ${capabilities.wifiSsid ?: "Unavailable"}")
            appendLine("Local IPv4: ${capabilities.localIpAddress ?: "Unavailable"}")
        } else {
            appendLine("Private network details: Redacted")
        }
    }

    private fun status(value: Boolean): String = if (value) "Available" else "Unavailable"
}
