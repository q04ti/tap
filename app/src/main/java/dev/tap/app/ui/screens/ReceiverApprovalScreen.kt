package dev.tap.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.tap.app.navigation.TapScreen
import dev.tap.app.proximity.ProximityFile
import dev.tap.app.ui.components.*
import dev.tap.app.ui.theme.AnthropicSerifDisplay
import dev.tap.app.ui.theme.AnthropicSerifText
import dev.tap.app.ui.viewmodels.TransferViewModel
import dev.tap.app.webrtc.AnywhereEngineState

@Composable
fun ReceiverApprovalScreen(viewModel: TransferViewModel) {
    val anywhereState by viewModel.anywhereState.collectAsState()
    val directRequest by viewModel.pendingIncomingRequest.collectAsState()

    val request = (anywhereState as? AnywhereEngineState.IncomingTransferRequest)
    val incomingName = request?.senderDeviceName ?: directRequest?.senderName.orEmpty()
    val incomingFileCount = request?.files?.size ?: directRequest?.files?.size ?: 0
    val incomingTotalBytes = request?.totalBytes ?: directRequest?.totalBytes ?: 0L
    val alreadyTrusted = viewModel.isCurrentPeerTrusted()
    var codeConfirmed by remember(request?.senderDeviceId) { mutableStateOf(false) }
    var rememberPeer by remember(request?.senderDeviceId) { mutableStateOf(false) }

    Surface(modifier = Modifier.fillMaxSize(), color = TapInk) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Header
            Column {
                TapTopBar(
                    title = "Incoming Transfer",
                    subtitle = "Verify sender identity before downloading",
                    onBack = {
                        if (request != null) {
                            viewModel.respondToTransferConsent(false)
                            viewModel.navigateBack()
                        } else {
                            viewModel.rejectIncomingTransfer()
                        }
                    }
                )

                Spacer(Modifier.height(16.dp))

                if (request != null || directRequest != null) {
                    // Sender Identity Card
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = TapPanel,
                        border = androidx.compose.foundation.BorderStroke(1.dp, TapBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(TapPanelLight),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.PhoneAndroid, contentDescription = null, tint = TapAccent, modifier = Modifier.size(24.dp))
                                }
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(incomingName, color = TapText, fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = AnthropicSerifDisplay)
                                    Text("$incomingFileCount ${if (incomingFileCount == 1) "file" else "files"} • ${ProximityFile.formatBytes(incomingTotalBytes)}", color = TapMuted, fontSize = 12.sp, fontFamily = AnthropicSerifText)
                                    if (request != null && alreadyTrusted) {
                                        Text("Trusted device", color = TapGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }

                            if (request != null) {
                                Spacer(Modifier.height(16.dp))

                                // Minimalist SAS Verification Box
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(TapPanelLight)
                                        .border(1.dp, TapBorder, RoundedCornerShape(12.dp))
                                        .padding(14.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("SECURITY CODE", color = TapMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, fontFamily = AnthropicSerifDisplay)
                                        Spacer(Modifier.height(4.dp))
                                        Text(request.sasCode, color = TapText, fontSize = 28.sp, fontWeight = FontWeight.Black, letterSpacing = 4.sp, fontFamily = AnthropicSerifDisplay)
                                        Spacer(Modifier.height(4.dp))
                                        Text("Verify this code matches sender's screen", color = TapMuted, fontSize = 11.sp, fontFamily = AnthropicSerifText)
                                    }
                                }

                                Spacer(Modifier.height(12.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = codeConfirmed,
                                        onCheckedChange = { codeConfirmed = it },
                                        colors = CheckboxDefaults.colors(checkedColor = TapAccent, checkmarkColor = TapInk)
                                    )
                                    Text(
                                        if (alreadyTrusted) "Trusted device — I confirmed the new code" else "I confirmed the security codes match",
                                        color = TapText,
                                        fontSize = 12.sp,
                                        fontFamily = AnthropicSerifText
                                    )
                                }
                                if (!alreadyTrusted) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(
                                            checked = rememberPeer,
                                            onCheckedChange = { rememberPeer = it },
                                            enabled = codeConfirmed,
                                            colors = CheckboxDefaults.colors(checkedColor = TapAccent, checkmarkColor = TapInk)
                                        )
                                        Text("Remember this verified device", color = TapMuted, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    Text("Files to receive ($incomingFileCount):", color = TapMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(request?.files.orEmpty(), key = { it.name }) { file ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = TapPanel,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Rounded.InsertDriveFile, contentDescription = null, tint = TapAccent, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(file.name, color = TapText, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                                        Text(ProximityFile.formatBytes(file.sizeBytes), color = TapMuted, fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                        items(directRequest?.files.orEmpty(), key = { it.transferId }) { file ->
                            Surface(shape = RoundedCornerShape(10.dp), color = TapPanel, modifier = Modifier.fillMaxWidth()) {
                                Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.InsertDriveFile, contentDescription = null, tint = TapAccent, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(file.fileName, color = TapText, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                                        Text(ProximityFile.formatBytes(file.sizeBytes), color = TapMuted, fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text("No active incoming transfer", color = TapMuted)
                    }
                }
            }

            // Bottom Actions: Decline vs Accept
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        if (request != null) viewModel.respondToTransferConsent(false)
                        else viewModel.rejectIncomingTransfer()
                        viewModel.navigateTo(TapScreen.Home)
                    },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TapRed),
                    border = androidx.compose.foundation.BorderStroke(1.dp, TapBorder),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f).height(50.dp)
                ) {
                    Text("Decline", fontSize = 14.sp)
                }

                Button(
                    onClick = {
                        if (request != null) {
                            viewModel.respondToVerifiedTransferConsent(true, rememberPeer)
                            viewModel.navigateTo(TapScreen.TransferProgress)
                        } else {
                            viewModel.acceptIncomingTransfer()
                        }
                    },
                    enabled = directRequest != null || (request != null && codeConfirmed),
                    colors = ButtonDefaults.buttonColors(containerColor = TapAccent, contentColor = TapInk),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1.5f).height(50.dp)
                ) {
                    Text("Accept & Download", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }
        }
    }
}
