package dev.tap.app.ui

import android.content.Intent
import android.provider.ContactsContract
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.tap.app.navigation.TapScreen
import dev.tap.app.ui.components.BeamedContactDialog
import dev.tap.app.ui.components.TapConnectionOverlay
import dev.tap.app.ui.components.TapInk
import dev.tap.app.ui.screens.*
import dev.tap.app.ui.viewmodels.TransferViewModel

@Composable
fun TapApp(viewModel: TransferViewModel = viewModel()) {
    val context = LocalContext.current
    val currentScreen by viewModel.currentScreen.collectAsState()
    val beamedContact by viewModel.beamedContactEvent.collectAsState()
    val proximityConnection by viewModel.proximityConnectionEvent.collectAsState()

    BackHandler(enabled = currentScreen !is TapScreen.Home) {
        viewModel.navigateBack()
    }

    Surface(modifier = Modifier.fillMaxSize(), color = TapInk) {
        AnimatedContent(
            targetState = currentScreen,
            transitionSpec = {
                (fadeIn(tween(220)) + slideInVertically(tween(260)) { it / 14 }) togetherWith
                    (fadeOut(tween(160)) + slideOutVertically(tween(180)) { -it / 20 })
            },
            label = "screenTransition"
        ) { screen ->
            when (screen) {
                is TapScreen.Home -> HomeScreen(viewModel)
                is TapScreen.Send, is TapScreen.FilePicker -> FilePickerScreen(viewModel)
                is TapScreen.Receive, is TapScreen.QrConnect -> QrConnectScreen(viewModel)
                is TapScreen.NearbyDevices, is TapScreen.Discovery -> DiscoveryScreen(viewModel)
                is TapScreen.NfcReadiness -> NfcReadinessScreen(viewModel)
                is TapScreen.ContactCard -> ContactCardScreen(viewModel)
                is TapScreen.NfcCardWriter -> NfcCardWriterScreen(viewModel)
                is TapScreen.QrScanner -> QrScannerScreen(viewModel)
                is TapScreen.ReceiverApproval -> ReceiverApprovalScreen(viewModel)
                is TapScreen.TransferProgress, is TapScreen.AnywhereTransfer -> TransferProgressScreen(viewModel)
                is TapScreen.TransferComplete -> TransferCompleteScreen(viewModel)
                is TapScreen.History, is TapScreen.Activity -> HistoryScreen(viewModel)
                is TapScreen.Settings -> SettingsScreen(viewModel)
                is TapScreen.CompatibilityDiagnostics -> CompatibilityDiagnosticsScreen(viewModel)
                is TapScreen.About -> AboutScreen(viewModel)
                is TapScreen.ProximityShare -> ProximityShareScreen(viewModel)
            }
        }

        // Apple NameDrop-style Minimal In-App Contact Card Exchange
        beamedContact?.let { event ->
            BeamedContactDialog(
                card = event.card,
                isTwoWay = event.isTwoWay,
                onSaveToContacts = {
                    val insertIntent = Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI).apply {
                        putExtra(ContactsContract.Intents.Insert.NAME, event.card.displayName)
                        putExtra(ContactsContract.Intents.Insert.COMPANY, event.card.company)
                        putExtra(ContactsContract.Intents.Insert.JOB_TITLE, event.card.jobTitle)
                        putExtra(ContactsContract.Intents.Insert.PHONE, event.card.phone)
                        putExtra(ContactsContract.Intents.Insert.EMAIL, event.card.email)
                        putExtra(ContactsContract.Intents.Insert.NOTES, event.card.notes)
                    }
                    try {
                        context.startActivity(insertIntent)
                    } catch (_: Exception) {}
                },
                onDismiss = {
                    viewModel.dismissBeamedContact()
                }
            )
        }

        proximityConnection?.let { event ->
            TapConnectionOverlay(
                peerName = event.peerName,
                fileCount = event.fileCount,
                sasCode = event.sasCode,
                onFinished = {
                    viewModel.dismissProximityConnectionEvent(event.id)
                }
            )
        }
    }
}
