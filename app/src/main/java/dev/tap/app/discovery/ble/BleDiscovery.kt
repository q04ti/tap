package dev.tap.app.discovery.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.content.Context
import dev.tap.app.protocol.ConnectionMethod
import dev.tap.app.protocol.SessionOffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed class BleDiscoveryEvent {
    object Idle : BleDiscoveryEvent()
    data class Advertising(val started: Boolean) : BleDiscoveryEvent()
    data class Scanning(val started: Boolean) : BleDiscoveryEvent()
    data class DeviceFound(val deviceName: String, val address: String, val offer: SessionOffer?) : BleDiscoveryEvent()
    data class Error(val message: String) : BleDiscoveryEvent()
}

/**
 * Bluetooth Low Energy Discovery for TAP.
 * Discovers nearby TAP devices without pairing, exchanging session bootstrap data.
 */
class BleDiscovery(private val context: Context) {
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? get() = bluetoothManager?.adapter
    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanner: BluetoothLeScanner? = null

    private val _events = MutableStateFlow<BleDiscoveryEvent>(BleDiscoveryEvent.Idle)
    val events: StateFlow<BleDiscoveryEvent> = _events.asStateFlow()

    private val manufacturerId = 0xFFFF // Bluetooth SIG internal-use company identifier.

    val isAvailable: Boolean get() = bluetoothAdapter != null
    val isEnabled: Boolean get() = bluetoothAdapter?.isEnabled == true

    @SuppressLint("MissingPermission")
    fun startAdvertising(offer: SessionOffer) {
        if (!isEnabled) {
            _events.value = BleDiscoveryEvent.Error("Bluetooth is disabled")
            return
        }

        advertiser = bluetoothAdapter?.bluetoothLeAdvertiser
        if (advertiser == null) {
            _events.value = BleDiscoveryEvent.Error("BLE Advertising not supported on this device")
            return
        }

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(false)
            .setTimeout(60000)
            .build()

        val compactData = BleAdvertisementCodec.encode(offer) ?: run {
            _events.value = BleDiscoveryEvent.Error("Cannot advertise without a valid local IPv4 address and session")
            return
        }

        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addManufacturerData(manufacturerId, compactData)
            .build()

        advertiser?.startAdvertising(settings, data, advertiseCallback)
    }

    @SuppressLint("MissingPermission")
    fun stopAdvertising() {
        try {
            advertiser?.stopAdvertising(advertiseCallback)
        } catch (_: Exception) {}
        advertiser = null
        _events.value = BleDiscoveryEvent.Advertising(false)
    }

    @SuppressLint("MissingPermission")
    fun startScanning() {
        if (!isEnabled) {
            _events.value = BleDiscoveryEvent.Error("Bluetooth is disabled")
            return
        }

        scanner = bluetoothAdapter?.bluetoothLeScanner
        if (scanner == null) {
            _events.value = BleDiscoveryEvent.Error("BLE Scanner not available")
            return
        }

        val filter = ScanFilter.Builder()
            .setManufacturerData(
                manufacturerId,
                byteArrayOf(BleAdvertisementCodec.VERSION),
                byteArrayOf(0xFF.toByte())
            )
            .build()

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        scanner?.startScan(listOf(filter), settings, scanCallback)
        _events.value = BleDiscoveryEvent.Scanning(true)
    }

    @SuppressLint("MissingPermission")
    fun stopScanning() {
        try {
            scanner?.stopScan(scanCallback)
        } catch (_: Exception) {}
        scanner = null
        _events.value = BleDiscoveryEvent.Scanning(false)
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            _events.value = BleDiscoveryEvent.Advertising(true)
        }

        override fun onStartFailure(errorCode: Int) {
            _events.value = BleDiscoveryEvent.Error("Advertising failed (error code $errorCode)")
        }
    }

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            result ?: return
            val address = result.device.address

            val compact = result.scanRecord?.getManufacturerSpecificData(manufacturerId)
            val payload = compact?.let(BleAdvertisementCodec::decode) ?: return
            val name = payload.deviceName.ifBlank { result.device.name ?: "TAP Device" }
            val offer = SessionOffer(
                sessionId = payload.sessionPrefix,
                deviceName = name,
                publicKeyBase64 = "",
                connectionMethod = ConnectionMethod.BLE,
                hostAddress = payload.hostAddress,
                port = payload.port
            )

            _events.value = BleDiscoveryEvent.DeviceFound(name, address, offer)
        }

        override fun onScanFailed(errorCode: Int) {
            _events.value = BleDiscoveryEvent.Error("Scan failed (error code $errorCode)")
        }
    }
}
