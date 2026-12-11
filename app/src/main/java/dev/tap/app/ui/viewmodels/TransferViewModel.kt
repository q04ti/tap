package dev.tap.app.ui.viewmodels

import android.app.Application
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.nfc.Tag
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.core.net.toUri
import androidx.core.content.FileProvider
import dev.tap.app.capabilities.CompatibilityEngine
import dev.tap.app.capabilities.DeviceCapabilities
import dev.tap.app.capabilities.DeviceDiagnosticsReport
import dev.tap.app.contacts.ContactCard
import dev.tap.app.contacts.ContactCardRepository
import dev.tap.app.discovery.DiscoveryManager
import dev.tap.app.discovery.DiscoveryState
import dev.tap.app.discovery.ble.BleDiscovery
import dev.tap.app.discovery.nfc.NfcTagWriter
import dev.tap.app.discovery.qr.QrCodeGenerator
import dev.tap.app.history.TransferHistoryRepository
import dev.tap.app.history.TransferHistoryExport
import dev.tap.app.history.data.TransferRecord
import dev.tap.app.native.NativeSharingAdapter
import dev.tap.app.navigation.TapScreen
import dev.tap.app.nfc.NfcCapabilities
import dev.tap.app.preferences.DeviceVisibility
import dev.tap.app.preferences.TapPreferencesRepository
import dev.tap.app.preferences.ThemeMode
import dev.tap.app.protocol.*
import dev.tap.app.security.SessionManager
import dev.tap.app.security.TapSession
import dev.tap.app.transfer.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class BeamedContactEvent(
    val card: ContactCard,
    val isTwoWay: Boolean
)

data class GroupTransferState(
    val totalPeers: Int,
    val currentPeerIndex: Int = 0,
    val completedPeers: Int = 0,
    val failedPeers: Int = 0,
    val currentPeerName: String = ""
)

private enum class LastTransferAction { ANYWHERE_SEND, ANYWHERE_JOIN, DIRECT }

sealed class NfcWriteUiState {
    object Idle : NfcWriteUiState()
    object WaitingForTag : NfcWriteUiState()
    object Writing : NfcWriteUiState()
    data class Success(val bytesWritten: Int, val tagCapacity: Int) : NfcWriteUiState()
    data class Error(val message: String) : NfcWriteUiState()
}

enum class NfcMode {
    MODE_A_TAP_TO_TAP,
    MODE_B_CONTACT_CARD,
    MODE_C_BACKGROUND_HCE
}

class TransferViewModel(application: Application) : AndroidViewModel(application) {

    private val sessionManager = SessionManager()
    val historyRepo = TransferHistoryRepository.getInstance(application)
    private val bleDiscovery = BleDiscovery(application)
    val discoveryManager = DiscoveryManager(application, bleDiscovery)

    private val transferServer = TransferServer(application, sessionManager, historyRepo)
    private val transferClient = TransferClient(application, sessionManager, historyRepo)
    private val localHttpServer = LocalHttpServer(application)
    private val contactRepo = ContactCardRepository.getInstance(application)
    val preferencesRepo = TapPreferencesRepository.getInstance(application)
    val themeMode = preferencesRepo.themeMode
    val deviceVisibility = preferencesRepo.deviceVisibility
    val favoriteDeviceNames = preferencesRepo.favoriteNames
    val trustedDeviceIds = preferencesRepo.trustedDeviceIds
    val proximityEngine = dev.tap.app.proximity.ProximitySharingEngine(application)
    val stagedProximityFiles = proximityEngine.stagedFiles
    val proximityEngineState = proximityEngine.engineState
    val proximityProgress = proximityEngine.progress
    val isProximityReceiverRunning = proximityEngine.isReceiverRunning
    val pendingProximityApproval = proximityEngine.pendingApproval
    val discoveredP2pPeers = proximityEngine.discoveredPeers
    val isPhysicalTapToShareActive = proximityEngine.isPhysicalTapToShareActive
    val currentSasCode = proximityEngine.currentSasCode
    val proximityConnectionEvent = proximityEngine.connectionEvent
    val proximityWebFallbackUrl = proximityEngine.webFallbackUrl

    // WebRTC Anywhere Engine (v1.4.0)
    val anywhereEngine = dev.tap.app.webrtc.AnywhereTransferEngine(application, viewModelScope)
    val anywhereState = anywhereEngine.engineState
    val anywhereProgress = anywhereEngine.progress
    val stagedAnywhereFiles = anywhereEngine.stagedFiles
    val isInternetAvailable: Boolean get() = anywhereEngine.isInternetAvailable

    private var lastJoinCode: String? = null
    private var lastDirectOffer: SessionOffer? = null
    private var lastTransferAction: LastTransferAction? = null

    fun stageAnywhereUris(uris: List<Uri>) {
        uris.forEach { uri ->
            try {
                getApplication<Application>().contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                // Some providers only grant a one-shot URI; it still works for this session.
            }
        }
        anywhereEngine.stageUris(uris)
        proximityEngine.stageUris(uris)
        addFiles(uris)
    }

    fun stageTextNote(title: String, content: String) {
        val cleanContent = content.trim()
        if (cleanContent.isEmpty()) {
            _userMessage.value = "Enter or paste some text first."
            return
        }
        val contentBytes = cleanContent.toByteArray(Charsets.UTF_8)
        if (contentBytes.size > MAX_TEXT_NOTE_BYTES) {
            _userMessage.value = "Text notes are limited to 1 MB."
            return
        }

        try {
            val app = getApplication<Application>()
            val directory = File(app.cacheDir, "outgoing_text").apply { mkdirs() }
            val baseName = dev.tap.app.security.TapSecurity.sanitizeFilename(
                title.trim().ifBlank { "TAP Note" }
            ).substringBeforeLast(".txt")
            val file = File(directory, "${baseName}_${System.currentTimeMillis()}.txt")
            file.writeBytes(contentBytes)
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
            stageAnywhereUris(listOf(uri))
            _userMessage.value = "Text note added to this transfer."
        } catch (e: Exception) {
            _userMessage.value = "Could not create text note: ${e.localizedMessage ?: "Unknown error"}"
        }
    }

    fun removeStagedAnywhereFile(file: dev.tap.app.proximity.ProximityFile) {
        anywhereEngine.removeStagedFile(file)
        proximityEngine.removeStagedFile(file)
        _selectedFiles.value = _selectedFiles.value.filterNot { it.uri == file.uri }
    }

    fun moveStagedAnywhereFile(file: dev.tap.app.proximity.ProximityFile, offset: Int) {
        anywhereEngine.moveStagedFile(file, offset)
        proximityEngine.moveStagedFile(file, offset)
        val current = _selectedFiles.value
        val currentIndex = current.indexOfFirst { it.uri == file.uri }
        if (currentIndex == -1) return
        _selectedFiles.value = TransferQueue.move(current, currentIndex, offset)
    }

    fun clearStagedAnywhereFiles() {
        anywhereEngine.clearStagedFiles()
        proximityEngine.clearStagedFiles()
        _selectedFiles.value = emptyList()
    }

    fun startAnywhereShare() {
        _mode.value = "Send"
        lastJoinCode = null
        lastTransferAction = LastTransferAction.ANYWHERE_SEND
        anywhereEngine.startAnywhereShare()
    }

    fun joinAnywhereShare(codeOrId: String) {
        _mode.value = "Receive"
        lastJoinCode = codeOrId
        lastTransferAction = LastTransferAction.ANYWHERE_JOIN
        anywhereEngine.joinAnywhereShare(codeOrId)
    }

    fun respondToTransferConsent(accepted: Boolean) {
        anywhereEngine.respondToTransferConsent(accepted)
    }

    fun respondToVerifiedTransferConsent(accepted: Boolean, rememberPeer: Boolean) {
        if (accepted && rememberPeer) {
            preferencesRepo.trustDevice(anywhereEngine.currentRemoteDeviceId())
        }
        anywhereEngine.respondToTransferConsent(accepted)
    }

    fun isCurrentPeerTrusted(): Boolean = preferencesRepo.isTrustedDevice(anywhereEngine.currentRemoteDeviceId())

    fun pauseTransfer() {
        anywhereEngine.pauseTransfer()
        transferClient.pause()
    }

    fun resumeTransfer() {
        anywhereEngine.resumeTransfer()
        transferClient.resume()
    }

    fun cancelAnywhereTransfer() {
        if (_groupTransferState.value != null) {
            cancelGroupTransfer()
            return
        }
        anywhereEngine.cancelActiveTransfer()
    }

    fun startOfflineNearbyShare() {
        anywhereEngine.startOfflineNearbyShare()
    }

    fun retryLastTransfer() {
        anywhereEngine.cancelActiveTransfer()
        when (lastTransferAction) {
            LastTransferAction.ANYWHERE_JOIN -> lastJoinCode?.let(anywhereEngine::joinAnywhereShare)
            LastTransferAction.ANYWHERE_SEND -> anywhereEngine.startAnywhereShare()
            LastTransferAction.DIRECT -> lastDirectOffer?.let(::connectAndSend)
            else -> navigateTo(TapScreen.FilePicker)
        }
    }

    fun stageProximityUris(uris: List<Uri>) {
        proximityEngine.stageUris(uris)
    }

    fun removeProximityFile(file: dev.tap.app.proximity.ProximityFile) {
        proximityEngine.removeStagedFile(file)
    }

    fun clearProximityFiles() {
        proximityEngine.clearStagedFiles()
    }

    fun activatePhysicalTapToShare() {
        proximityEngine.activatePhysicalTapToShare(viewModelScope)
    }

    fun deactivatePhysicalTapToShare() {
        proximityEngine.deactivatePhysicalTapToShare()
    }

    fun handleIncomingProximityNdefJson(json: String) {
        proximityEngine.handleIncomingProximityNdefJson(json, viewModelScope)
    }

    fun launchQuickShareHandoff() {
        proximityEngine.launchSamsungQuickShareHandoff()
    }

    fun cancelProximityTransfer() {
        proximityEngine.cancelActiveTransfer()
    }

    fun startProximityReceiver() {
        proximityEngine.startReceiverMode(viewModelScope)
    }

    fun stopProximityReceiver() {
        proximityEngine.stopReceiverMode()
    }

    fun respondToProximityApproval(accepted: Boolean) {
        proximityEngine.respondToApproval(accepted)
    }

    fun dismissProximityConnectionEvent(eventId: String) {
        proximityEngine.clearConnectionEvent(eventId)
    }

    fun startProximityDiscovery() {
        proximityEngine.startProximityDiscovery(viewModelScope)
    }

    fun stopProximityDiscovery() {
        proximityEngine.stopProximityDiscovery()
    }

    fun sendProximityToHost(host: String) {
        proximityEngine.sendToHost(host, scope = viewModelScope)
    }

    // Navigation state
    private val _currentScreen = MutableStateFlow<TapScreen>(TapScreen.Home)
    val currentScreen: StateFlow<TapScreen> = _currentScreen.asStateFlow()

    private val _backStack = mutableListOf<TapScreen>(TapScreen.Home)

    // Mode state ("Send" vs "Receive")
    private val _mode = MutableStateFlow("Send")
    val mode: StateFlow<String> = _mode.asStateFlow()

    // Device identity & Capabilities
    val deviceName: String = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"

    private val _capabilities = MutableStateFlow(CompatibilityEngine.detectCapabilities(application))
    val capabilities: StateFlow<DeviceCapabilities> = _capabilities.asStateFlow()

    // Contact Card
    private val _contactCard = MutableStateFlow(contactRepo.getContactCard())
    val contactCard: StateFlow<ContactCard> = _contactCard.asStateFlow()

    // NFC Mode & Background Tap Sharing
    private val nfcSettingsRepo = dev.tap.app.nfc.NfcSettingsRepository.getInstance(application)
    val isBackgroundTapSharing: StateFlow<Boolean> = nfcSettingsRepo.isBackgroundSharingEnabled

    fun setBackgroundTapSharing(enabled: Boolean) {
        nfcSettingsRepo.setBackgroundSharingEnabled(enabled)
    }

    fun activateBeam(durationMinutes: Int = 5) {
        nfcSettingsRepo.activateBeam(durationMinutes)
    }

    fun deactivateBeam() {
        nfcSettingsRepo.deactivateBeam()
    }

    // In-App Apple NameDrop-style Beamed Contact Event
    private val _beamedContactEvent = MutableStateFlow<BeamedContactEvent?>(null)
    val beamedContactEvent: StateFlow<BeamedContactEvent?> = _beamedContactEvent.asStateFlow()

    fun showBeamedContact(card: ContactCard, isTwoWay: Boolean) {
        _beamedContactEvent.value = BeamedContactEvent(card, isTwoWay)
    }

    fun dismissBeamedContact() {
        _beamedContactEvent.value = null
    }

    private val _nfcMode = MutableStateFlow(NfcMode.MODE_B_CONTACT_CARD)
    val nfcMode: StateFlow<NfcMode> = _nfcMode.asStateFlow()

    // NFC Tag Writer State
    private val _nfcWriteState = MutableStateFlow<NfcWriteUiState>(NfcWriteUiState.Idle)
    val nfcWriteState: StateFlow<NfcWriteUiState> = _nfcWriteState.asStateFlow()

    // Selected files for sending
    private val _selectedFiles = MutableStateFlow<List<SelectedFile>>(emptyList())
    val selectedFiles: StateFlow<List<SelectedFile>> = _selectedFiles.asStateFlow()

    val totalSelectedSize: Long get() = _selectedFiles.value.sumOf { it.sizeBytes }

    // Active session offer & QR code
    private val _activeSession = MutableStateFlow<TapSession?>(null)
    val activeSession: StateFlow<TapSession?> = _activeSession.asStateFlow()

    private val _sessionOffer = MutableStateFlow<SessionOffer?>(null)
    val sessionOffer: StateFlow<SessionOffer?> = _sessionOffer.asStateFlow()

    private val _qrBitmap = MutableStateFlow<android.graphics.Bitmap?>(null)
    val qrBitmap: StateFlow<android.graphics.Bitmap?> = _qrBitmap.asStateFlow()

    // Local Web Server State (No-app receiver mode)
    private val _isHttpServerRunning = MutableStateFlow(false)
    val isHttpServerRunning: StateFlow<Boolean> = _isHttpServerRunning.asStateFlow()

    private val _httpServerUrl = MutableStateFlow("")
    val httpServerUrl: StateFlow<String> = _httpServerUrl.asStateFlow()

    // Transfer Progress
    val serverProgress: StateFlow<TransferProgress> = transferServer.progress
    val clientProgress: StateFlow<TransferProgress> = transferClient.progress

    val activeProgress: TransferProgress
        get() {
            val anywhere = anywhereProgress.value
            if (anywhere.totalBytes > 0 || anywhere.isComplete) {
                return TransferProgress(
                    state = if (anywhere.isComplete) TransferState.COMPLETE else TransferState.TRANSFERRING,
                    bytesTransferred = anywhere.bytesTransferred,
                    totalBytes = anywhere.totalBytes,
                    currentFileName = anywhere.currentFileName,
                    currentFileIndex = anywhere.currentFileIndex,
                    totalFiles = anywhere.totalFiles,
                    speedBytesPerSec = anywhere.speedBytesPerSec
                )
            }
            return if (_mode.value == "Send") clientProgress.value else serverProgress.value
        }

    private val _isReceiveModeActive = MutableStateFlow(false)
    val isReceiveModeActive: StateFlow<Boolean> = _isReceiveModeActive.asStateFlow()

    fun setReceiveModeActive(active: Boolean) {
        _isReceiveModeActive.value = active
    }

    private val _selectedGroupPeerIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedGroupPeerIds: StateFlow<Set<String>> = _selectedGroupPeerIds.asStateFlow()

    private val _groupTransferState = MutableStateFlow<GroupTransferState?>(null)
    val groupTransferState: StateFlow<GroupTransferState?> = _groupTransferState.asStateFlow()
    private var groupTransferJob: Job? = null

    private val _userMessage = MutableStateFlow<String?>(null)
    val userMessage: StateFlow<String?> = _userMessage.asStateFlow()

    fun clearUserMessage() { _userMessage.value = null }

    fun peerKey(offer: SessionOffer): String = offer.publicKeyBase64.ifBlank {
        "${offer.deviceName}|${offer.hostAddress}"
    }

    fun toggleGroupRecipient(offer: SessionOffer) {
        val key = peerKey(offer)
        _selectedGroupPeerIds.value = _selectedGroupPeerIds.value.toMutableSet().apply {
            if (!add(key)) remove(key)
        }
    }

    fun clearGroupRecipients() { _selectedGroupPeerIds.value = emptySet() }
    fun clearGroupTransferState() { _groupTransferState.value = null }

    fun startGroupTransfer(offers: List<SessionOffer>) {
        _mode.value = "Send"
        val recipients = offers.filter { peerKey(it) in _selectedGroupPeerIds.value }
        if (recipients.isEmpty()) {
            _userMessage.value = "Select at least one nearby device."
            return
        }
        if (_selectedFiles.value.isEmpty()) {
            _userMessage.value = "The selected files are no longer available."
            return
        }

        navigateTo(TapScreen.TransferProgress)
        groupTransferJob?.cancel()
        groupTransferJob = viewModelScope.launch {
            var completed = 0
            var failed = 0
            recipients.forEachIndexed { index, offer ->
                if (!isActive) return@launch
                _groupTransferState.value = GroupTransferState(
                    totalPeers = recipients.size,
                    currentPeerIndex = index + 1,
                    completedPeers = completed,
                    failedPeers = failed,
                    currentPeerName = offer.deviceName
                )
                val session = sessionManager.createSessionWithId(offer.sessionId, deviceName, offer.connectionMethod)
                transferClient.sendFiles(
                    host = offer.hostAddress.ifBlank { "127.0.0.1" },
                    port = offer.port,
                    sessionId = session.sessionId,
                    senderName = deviceName,
                    files = _selectedFiles.value
                )
                if (clientProgress.value.state == TransferState.COMPLETE) completed++ else failed++
            }
            _groupTransferState.value = GroupTransferState(
                totalPeers = recipients.size,
                currentPeerIndex = recipients.size,
                completedPeers = completed,
                failedPeers = failed
            )
            _selectedGroupPeerIds.value = emptySet()
            groupTransferJob = null
            navigateTo(TapScreen.TransferComplete)
        }
    }

    fun cancelGroupTransfer() {
        groupTransferJob?.cancel()
        groupTransferJob = null
        transferClient.cancel()
        _groupTransferState.value = null
        _selectedGroupPeerIds.value = emptySet()
        TapTransferService.stop(getApplication())
    }

    // Pending incoming request on receiver
    val pendingIncomingRequest: StateFlow<TransferRequest?> = transferServer.pendingRequest

    val nfcCapabilities: NfcCapabilities get() = NfcCapabilities.from(getApplication())
    val isBleAvailable: Boolean get() = bleDiscovery.isAvailable && bleDiscovery.isEnabled

    init {
        // Collect server progress
        viewModelScope.launch {
            serverProgress.collect { prog ->
                when (prog.state) {
                    TransferState.CONNECTING, TransferState.VERIFYING, TransferState.AWAITING_ACCEPTANCE -> {
                        TapTransferService.start(getApplication(), "Receiving files...", "Preparing secure transfer")
                    }
                    TransferState.TRANSFERRING -> {
                        TapTransferService.updateProgress(
                            getApplication(),
                            "Receiving files...",
                            "${prog.currentFileName} (${prog.formattedPercent()})",
                            (prog.percentComplete() * 100).toInt(),
                            100
                        )
                    }
                    TransferState.COMPLETE -> {
                        TapTransferService.stop(getApplication())
                        if (_groupTransferState.value == null) {
                            navigateTo(TapScreen.TransferComplete)
                        }
                    }
                    TransferState.FAILED, TransferState.CANCELLED -> {
                        TapTransferService.stop(getApplication())
                    }
                    else -> {}
                }
            }
        }

        // Collect client progress
        viewModelScope.launch {
            clientProgress.collect { prog ->
                when (prog.state) {
                    TransferState.CONNECTING, TransferState.VERIFYING, TransferState.AWAITING_ACCEPTANCE -> {
                        TapTransferService.start(getApplication(), "Sending files...", "Preparing secure transfer")
                    }
                    TransferState.TRANSFERRING -> {
                        TapTransferService.updateProgress(
                            getApplication(),
                            "Sending files...",
                            "${prog.currentFileName} (${prog.formattedPercent()})",
                            (prog.percentComplete() * 100).toInt(),
                            100
                        )
                    }
                    TransferState.COMPLETE -> {
                        TapTransferService.stop(getApplication())
                        if (_groupTransferState.value == null) {
                            navigateTo(TapScreen.TransferComplete)
                        }
                    }
                    TransferState.FAILED, TransferState.CANCELLED -> {
                        TapTransferService.stop(getApplication())
                    }
                    else -> {}
                }
            }
        }

        // Collect incoming requests to navigate receiver to approval screen
        viewModelScope.launch {
            pendingIncomingRequest.collect { req ->
                if (req != null) {
                    navigateTo(TapScreen.ReceiverApproval)
                }
            }
        }

        // Collect anywhereEngine state for automatic screen navigation
        viewModelScope.launch {
            anywhereEngine.engineState.collect { state ->
                when (state) {
                    is dev.tap.app.webrtc.AnywhereEngineState.IncomingTransferRequest -> {
                        navigateTo(TapScreen.ReceiverApproval)
                    }
                    is dev.tap.app.webrtc.AnywhereEngineState.Transferring -> {
                        if (_currentScreen.value != TapScreen.TransferProgress) {
                            navigateTo(TapScreen.TransferProgress)
                        }
                    }
                    is dev.tap.app.webrtc.AnywhereEngineState.Completed -> {
                        navigateTo(TapScreen.TransferComplete)
                    }
                    else -> {}
                }
            }
        }

        viewModelScope.launch {
            anywhereProgress.collect { prog ->
                if (prog.totalBytes > 0 && !prog.isComplete && prog.error == null) {
                    TapTransferService.start(
                        getApplication(),
                        if (mode.value == "Send") "Sending files..." else "Receiving files...",
                        prog.currentFileName.ifBlank { "Encrypted transfer in progress" }
                    )
                    TapTransferService.updateProgress(
                        getApplication(),
                        if (mode.value == "Send") "Sending files..." else "Receiving files...",
                        prog.currentFileName,
                        (prog.percent * 100).toInt(),
                        100
                    )
                } else if (prog.isComplete || prog.error != null) {
                    TapTransferService.stop(getApplication())
                }
            }
        }

        viewModelScope.launch {
            TapTransferService.actions.collect { action ->
                when (action) {
                    TransferNotificationAction.TOGGLE_PAUSE -> {
                        if (anywhereEngine.chunkTransport.isPaused || transferClient.isPaused) resumeTransfer() else pauseTransfer()
                    }
                    TransferNotificationAction.CANCEL -> {
                        cancelAnywhereTransfer()
                        transferClient.cancel()
                        transferServer.stop()
                        TapTransferService.stop(getApplication())
                        navigateTo(TapScreen.Home)
                    }
                }
            }
        }
    }

    // Navigation
    fun navigateTo(screen: TapScreen) {
        _backStack.add(screen)
        _currentScreen.value = screen
    }

    fun navigateBack(): Boolean {
        if (_backStack.size > 1) {
            _backStack.removeAt(_backStack.size - 1)
            _currentScreen.value = _backStack.last()
            return true
        }
        return false
    }

    fun refreshCapabilities() {
        _capabilities.value = CompatibilityEngine.detectCapabilities(getApplication())
    }

    fun shareDiagnosticsReport() {
        val report = DeviceDiagnosticsReport.generate(
            capabilities = _capabilities.value,
            appVersion = dev.tap.app.BuildConfig.VERSION_NAME,
            includePrivateNetworkDetails = false
        )
        shareGeneratedTextFile(
            fileName = "tap_diagnostics_${System.currentTimeMillis()}.txt",
            mimeType = "text/plain",
            content = report,
            chooserTitle = "Share TAP diagnostics"
        )
    }

    fun sharePairingLink(link: String) {
        if (!link.startsWith("https://tap.dev/s/")) {
            _userMessage.value = "The pairing link is invalid."
            return
        }
        val app = getApplication<Application>()
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Receive files with TAP")
            putExtra(Intent.EXTRA_TEXT, "Open this TAP pairing link to receive files:\n$link")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        app.startActivity(Intent.createChooser(intent, "Share pairing link").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // Contact Card Management
    fun updateContactCard(card: ContactCard) {
        _contactCard.value = card
        contactRepo.saveContactCard(card)
    }

    fun toggleContactCardField(field: String) {
        val updated = _contactCard.value.toggleField(field)
        updateContactCard(updated)
    }

    fun resetContactCard() {
        val def = contactRepo.resetToDefault()
        _contactCard.value = def
    }

    fun setNfcMode(mode: NfcMode) {
        _nfcMode.value = mode
    }

    // NFC Tag Writer
    fun startNfcTagWriter() {
        _nfcWriteState.value = NfcWriteUiState.WaitingForTag
        navigateTo(TapScreen.NfcCardWriter)
    }

    fun resetNfcWriteState() {
        _nfcWriteState.value = NfcWriteUiState.Idle
    }

    fun handleNfcTagDiscovered(tag: Tag) {
        if (_nfcWriteState.value is NfcWriteUiState.WaitingForTag || _nfcWriteState.value is NfcWriteUiState.Writing) {
            _nfcWriteState.value = NfcWriteUiState.Writing
            viewModelScope.launch {
                val fallbackUrl = if (_isHttpServerRunning.value) _httpServerUrl.value else _contactCard.value.website
                val res = NfcTagWriter.writeContactCard(tag, _contactCard.value, fallbackUrl)
                when (res) {
                    is NfcTagWriter.WriteResult.Success -> {
                        _nfcWriteState.value = NfcWriteUiState.Success(res.bytesWritten, res.tagCapacity)
                    }
                    is NfcTagWriter.WriteResult.Error -> {
                        _nfcWriteState.value = NfcWriteUiState.Error(res.message)
                    }
                }
            }
        }
    }

    // Local HTTP Server (Universal browser sharing for non-TAP devices)
    fun toggleLocalHttpServer(includeFiles: Boolean = true) {
        if (_isHttpServerRunning.value) {
            stopLocalHttpServer()
        } else {
            startLocalHttpServer(includeFiles)
        }
    }

    fun startLocalHttpServer(includeFiles: Boolean = true) {
        val ip = _capabilities.value.localIpAddress ?: TransferServer.getLocalIpAddress()
        val card = _contactCard.value
        val files = if (includeFiles) _selectedFiles.value else emptyList()

        val res = localHttpServer.start(hostAddress = ip, port = LocalHttpServer.DEFAULT_WEB_PORT, contactCard = card, files = files)
        if (res.isSuccess) {
            _isHttpServerRunning.value = true
            _httpServerUrl.value = res.getOrThrow()
            _qrBitmap.value = QrCodeGenerator.generateQrBitmap(_httpServerUrl.value)
        }
    }

    fun stopLocalHttpServer() {
        localHttpServer.stop()
        _isHttpServerRunning.value = false
        _httpServerUrl.value = ""
    }

    // Mode
    fun setMode(newMode: String) {
        _mode.value = newMode
        if (newMode == "Receive") {
            prepareReceiverSession()
        } else {
            transferServer.stop()
        }
    }

    fun prepareReceiverSession() {
        viewModelScope.launch {
            val session = sessionManager.createSession(deviceName, ConnectionMethod.QR)
            _activeSession.value = session
            val offer = session.toSessionOffer(
                hostAddress = TransferServer.getLocalIpAddress(),
                port = TapProtocol.DEFAULT_PORT
            )
            _sessionOffer.value = offer
            _qrBitmap.value = QrCodeGenerator.generateSessionQr(offer)

            // Start TCP server
            transferServer.start(viewModelScope)
            // Explicit QR/code receiving always works. Nearby broadcasting only
            // happens when the user has chosen public visibility.
            if (TapPreferencesRepository.shouldAdvertiseNearby(deviceVisibility.value)) {
                discoveryManager.startAdvertising(offer)
            }
        }
    }

    fun addFiles(uris: List<Uri>) {
        val current = _selectedFiles.value.toMutableList()
        uris.forEach { uri ->
            SelectedFile.fromUri(getApplication(), uri)?.let { file ->
                if (current.none { it.uri == file.uri }) {
                    current.add(file)
                }
            }
        }
        _selectedFiles.value = current
    }

    fun addLink(url: String) {
        val file = SelectedFile.fromLink(getApplication(), url)
        _selectedFiles.value = _selectedFiles.value + file
    }

    fun addContact(name: String, vcardContent: String) {
        val file = SelectedFile.fromContact(getApplication(), name, vcardContent)
        _selectedFiles.value = _selectedFiles.value + file
    }

    fun removeFile(file: SelectedFile) {
        _selectedFiles.value = _selectedFiles.value.filter { it.uri != file.uri }
    }

    fun clearFiles() {
        _selectedFiles.value = emptyList()
    }

    // Sender initiation
    fun connectAndSend(offer: SessionOffer) {
        _mode.value = "Send"
        lastDirectOffer = offer
        lastTransferAction = LastTransferAction.DIRECT
        viewModelScope.launch {
            val session = sessionManager.createSessionWithId(offer.sessionId, deviceName, offer.connectionMethod)
            _activeSession.value = session
            navigateTo(TapScreen.TransferProgress)

            val host = if (offer.hostAddress.isNotBlank()) offer.hostAddress else "127.0.0.1"
            transferClient.sendFiles(
                host = host,
                port = offer.port,
                sessionId = session.sessionId,
                senderName = deviceName,
                files = _selectedFiles.value
            )
        }
    }

    fun startNearbyDiscovery(activity: Activity) {
        discoveryManager.startListeningForNearby(activity, viewModelScope)
    }

    fun stopNearbyDiscovery(activity: Activity?) {
        discoveryManager.stopAll(activity)
    }

    fun toggleFavorite(offer: SessionOffer) = preferencesRepo.toggleFavorite(offer.deviceName)
    fun isFavorite(offer: SessionOffer): Boolean = preferencesRepo.isFavorite(offer.deviceName)
    fun setThemeMode(mode: ThemeMode) = preferencesRepo.setThemeMode(mode)

    fun setDeviceVisibility(visibility: DeviceVisibility) {
        preferencesRepo.setDeviceVisibility(visibility)
        if (visibility == DeviceVisibility.HIDDEN) deactivateBeam()
    }

    fun clearTrustedDevices() = preferencesRepo.clearTrustedDevices()

    fun resendFromHistory(record: TransferRecord) {
        val source = record.filePath
        if (source.isNullOrBlank()) {
            _userMessage.value = "This older history item has no reusable source file."
            return
        }
        val uri = source.toUri()
        if (SelectedFile.fromUri(getApplication(), uri) == null) {
            _userMessage.value = "The original file is no longer accessible."
            return
        }
        clearStagedAnywhereFiles()
        stageAnywhereUris(listOf(uri))
        navigateTo(TapScreen.FilePicker)
    }

    // Native Sharesheet Integration
    fun shareContactViaSharesheet() {
        NativeSharingAdapter.shareContactCard(getApplication(), _contactCard.value)
    }

    fun shareSelectedFilesViaSharesheet() {
        val uris = ArrayList(_selectedFiles.value.map { it.uri })
        if (uris.isNotEmpty()) {
            NativeSharingAdapter.shareFiles(getApplication(), uris)
        }
    }

    // Receiver decision
    fun acceptIncomingTransfer() {
        transferServer.respondToRequest(true)
        navigateTo(TapScreen.TransferProgress)
    }

    fun rejectIncomingTransfer() {
        transferServer.respondToRequest(false)
        navigateBack()
    }

    fun cancelActiveTransfer() {
        if (_mode.value == "Send") {
            transferClient.cancel()
        } else {
            transferServer.stop()
        }
        TapTransferService.stop(getApplication())
        navigateTo(TapScreen.Home)
    }

    fun clearHistory() {
        viewModelScope.launch {
            historyRepo.clearAll()
        }
    }

    fun exportHistory() {
        val records = historyRepo.records.value
        if (records.isEmpty()) {
            _userMessage.value = "There is no transfer history to export."
            return
        }
        shareGeneratedTextFile(
            fileName = "tap_activity_${System.currentTimeMillis()}.csv",
            mimeType = "text/csv",
            content = TransferHistoryExport.toCsv(records),
            chooserTitle = "Export TAP activity"
        )
    }

    fun deleteHistoryRecord(id: Long) {
        viewModelScope.launch {
            historyRepo.deleteById(id)
        }
    }

    private fun shareGeneratedTextFile(
        fileName: String,
        mimeType: String,
        content: String,
        chooserTitle: String
    ) {
        try {
            val app = getApplication<Application>()
            val directory = File(app.cacheDir, "exports").apply { mkdirs() }
            val file = File(directory, fileName)
            file.writeText(content, Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            app.startActivity(Intent.createChooser(intent, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            _userMessage.value = "Could not create export: ${e.localizedMessage ?: "Unknown error"}"
        }
    }

    override fun onCleared() {
        super.onCleared()
        transferServer.stop()
        transferClient.cancel()
        localHttpServer.stop()
        proximityEngine.stopReceiverMode()
    }

    companion object {
        private const val MAX_TEXT_NOTE_BYTES = 1024 * 1024
    }
}
