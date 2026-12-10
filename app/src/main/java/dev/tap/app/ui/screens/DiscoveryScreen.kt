package dev.tap.app.ui.screens

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.tap.app.navigation.TapScreen
import dev.tap.app.protocol.ConnectionMethod
import dev.tap.app.protocol.SessionOffer
import dev.tap.app.ui.components.*
import dev.tap.app.ui.viewmodels.TransferViewModel

@Composable
fun DiscoveryScreen(viewModel: TransferViewModel) {
    val activity = LocalActivity.current
    val discoveredDevices by viewModel.discoveryManager.discoveredDevices.collectAsState()
    val selectedPeerIds by viewModel.selectedGroupPeerIds.collectAsState()
    val favoriteNames by viewModel.favoriteDeviceNames.collectAsState()
    var groupMode by remember { mutableStateOf(false) }

    DisposableEffect(activity) {
        activity?.let(viewModel::startNearbyDiscovery)
        onDispose { viewModel.stopNearbyDiscovery(activity) }
    }

    val sortedDevices = remember(discoveredDevices, favoriteNames) {
        discoveredDevices.sortedWith(
            compareByDescending<SessionOffer> { viewModel.isFavorite(it) }
                .thenBy { it.deviceName.lowercase() }
        )
    }

    val infiniteTransition = rememberInfiniteTransition(label = "radar")
    val radarScale by infiniteTransition.animateFloat(
        initialValue = 0.8f,
        targetValue = 1.4f,
        animationSpec = infiniteRepeatable(
            animation = tween(2000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "radarScale"
    )

    Surface(modifier = Modifier.fillMaxSize(), color = TapInk) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            TapTopBar(
                title = "Nearby Devices",
                subtitle = if (groupMode) "Select multiple recipients" else "Favorites appear first",
                onBack = { viewModel.navigateBack() },
                actions = {
                    IconButton(onClick = {
                        groupMode = !groupMode
                        if (!groupMode) viewModel.clearGroupRecipients()
                    }) {
                        Icon(
                            if (groupMode) Icons.Rounded.Person else Icons.Rounded.Groups,
                            contentDescription = if (groupMode) "Single recipient" else "Group sharing",
                            tint = if (groupMode) TapAccent else TapMuted
                        )
                    }
                }
            )

            Spacer(Modifier.height(20.dp))

            // Radar scanning visualizer
            Box(
                modifier = Modifier
                    .size(160.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(140.dp)
                        .scale(radarScale)
                        .clip(CircleShape)
                        .border(1.dp, TapAccent.copy(alpha = (1.4f - radarScale).coerceIn(0f, 1f)), CircleShape)
                )

                Box(
                    modifier = Modifier
                        .size(80.dp)
                        .clip(CircleShape)
                        .background(TapPanel)
                        .border(1.dp, TapBorder, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Search,
                        contentDescription = null,
                        tint = TapAccent,
                        modifier = Modifier.size(36.dp)
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                "Searching for TAP devices...",
                color = TapText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Hold devices back-to-back for NFC tap, or select from list below.",
                color = TapMuted,
                fontSize = 13.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )

            Spacer(Modifier.height(24.dp))

            // List of discovered devices
            if (discoveredDevices.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(
                            color = TapAccent,
                            modifier = Modifier.size(32.dp),
                            strokeWidth = 3.dp
                        )
                        Spacer(Modifier.height(12.dp))
                        Text("Looking for nearby peers...", color = TapMuted, fontSize = 14.sp)
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(sortedDevices, key = { viewModel.peerKey(it) }) { offer ->
                        DeviceCard(
                            offer = offer,
                            isFavorite = viewModel.isFavorite(offer),
                            groupMode = groupMode,
                            selected = viewModel.peerKey(offer) in selectedPeerIds,
                            onFavorite = { viewModel.toggleFavorite(offer) },
                            onSelect = {
                                if (groupMode) viewModel.toggleGroupRecipient(offer)
                                else viewModel.connectAndSend(offer)
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            if (groupMode && selectedPeerIds.isNotEmpty()) {
                Button(
                    onClick = { viewModel.startGroupTransfer(sortedDevices) },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = TapAccent, contentColor = TapInk),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.Groups, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Send to ${selectedPeerIds.size} devices", fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(8.dp))
            }

            // Fallback QR Button
            OutlinedButton(
                onClick = { viewModel.navigateTo(TapScreen.QrConnect) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, TapBorder),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = TapText)
            ) {
                Icon(Icons.Rounded.QrCode2, contentDescription = null, tint = TapAccent)
                Spacer(Modifier.width(8.dp))
                Text("Scan Receiver QR Code", fontWeight = FontWeight.SemiBold)
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun DeviceCard(
    offer: SessionOffer,
    isFavorite: Boolean,
    groupMode: Boolean,
    selected: Boolean,
    onFavorite: () -> Unit,
    onSelect: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(TapPanel)
            .border(1.dp, if (selected) TapAccent else TapBorder, RoundedCornerShape(14.dp))
            .clickable(onClick = onSelect)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(Color(0x22B7F36B)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.Smartphone,
                contentDescription = null,
                tint = TapAccent,
                modifier = Modifier.size(24.dp)
            )
        }

        Spacer(Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = offer.deviceName,
                color = TapText,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "Method: ${offer.connectionMethod.name} • ${offer.hostAddress}",
                color = TapMuted,
                fontSize = 12.sp
            )
        }

        Column(horizontalAlignment = Alignment.End) {
            Row {
                IconButton(onClick = onFavorite, modifier = Modifier.size(30.dp)) {
                    Icon(
                        if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        contentDescription = "Favorite",
                        tint = if (isFavorite) Color(0xFFFFC857) else TapMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            if (groupMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onSelect() },
                    colors = CheckboxDefaults.colors(checkedColor = TapAccent, checkmarkColor = TapInk)
                )
            } else {
                Button(
                    onClick = onSelect,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = TapAccent, contentColor = TapInk),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text("Send", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }
    }
}
