package dev.tap.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import dev.tap.app.history.data.TransferRecord
import dev.tap.app.history.TransferHistoryExport
import dev.tap.app.navigation.TapScreen
import dev.tap.app.protocol.TransferDirection
import dev.tap.app.proximity.ProximityFile
import dev.tap.app.ui.components.*
import dev.tap.app.ui.theme.AnthropicSerifDisplay
import dev.tap.app.ui.theme.AnthropicSerifText
import dev.tap.app.ui.viewmodels.TransferViewModel

@Composable
fun HistoryScreen(viewModel: TransferViewModel) {
    val context = LocalContext.current
    val records by viewModel.historyRepo.records.collectAsState()
    val userMessage by viewModel.userMessage.collectAsState()
    val summary = remember(records) { TransferHistoryExport.summarize(records) }
    var selectedFilter by remember { mutableStateOf("All") } // "All", "Sent", "Received"
    var searchQuery by remember { mutableStateOf("") }
    var showClearDialog by remember { mutableStateOf(false) }

    LaunchedEffect(userMessage) {
        userMessage?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            viewModel.clearUserMessage()
        }
    }

    val filteredRecords = remember(records, selectedFilter, searchQuery) {
        val directionFiltered = when (selectedFilter) {
            "Sent" -> records.filter { it.direction == TransferDirection.SENT }
            "Received" -> records.filter { it.direction == TransferDirection.RECEIVED }
            "Issues" -> records.filter {
                it.status == dev.tap.app.protocol.TransferStatus.FAILED ||
                    it.status == dev.tap.app.protocol.TransferStatus.CANCELLED
            }
            else -> records
        }
        if (searchQuery.isBlank()) directionFiltered else directionFiltered.filter { record ->
            record.fileName.contains(searchQuery, ignoreCase = true) ||
                record.peerName.contains(searchQuery, ignoreCase = true) ||
                record.connectionMethod.contains(searchQuery, ignoreCase = true)
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Clear Activity History", color = TapText) },
            text = { Text("Are you sure you want to delete all transfer logs?", color = TapMuted) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.clearHistory()
                        showClearDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = TapRed, contentColor = TapText),
                    shape = RoundedCornerShape(8.dp)
                ) { Text("Clear All") }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("Cancel", color = TapMuted) }
            },
            containerColor = TapPanel
        )
    }

    Surface(modifier = Modifier.fillMaxSize(), color = TapInk) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                // Header
                TapTopBar(
                    title = "Activity",
                    subtitle = "${records.count { it.status == dev.tap.app.protocol.TransferStatus.COMPLETED }} verified • ${records.size} total",
                    onBack = null,
                    actions = {
                        if (records.isNotEmpty()) {
                            IconButton(
                                onClick = { viewModel.exportHistory() },
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(TapPanel)
                            ) {
                                Icon(Icons.Rounded.FileDownload, contentDescription = "Export activity", tint = TapAccent, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(6.dp))
                            IconButton(
                                onClick = { showClearDialog = true },
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(TapPanel)
                            ) {
                                Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear", tint = TapRed, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                )

                Surface(
                    color = TapPanel,
                    shape = RoundedCornerShape(14.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, TapBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HistoryMetric("Completed", summary.completedTransfers.toString(), Modifier.weight(1f))
                        HistoryMetric("Transferred", ProximityFile.formatBytes(summary.completedBytes), Modifier.weight(1.2f))
                        HistoryMetric("Issues", summary.issueTransfers.toString(), Modifier.weight(1f), summary.issueTransfers > 0)
                    }
                }

                Spacer(Modifier.height(10.dp))

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search files, people, or methods…", color = TapMuted, fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = TapMuted, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear search", tint = TapMuted, modifier = Modifier.size(16.dp))
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = TapText,
                        unfocusedTextColor = TapText,
                        focusedBorderColor = TapAccent,
                        unfocusedBorderColor = TapBorder,
                        focusedContainerColor = TapPanel,
                        unfocusedContainerColor = TapPanel
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                // Filter Chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("All", "Sent", "Received", "Issues").forEach { filter ->
                        val isSelected = selectedFilter == filter
                        Surface(
                            color = if (isSelected) TapAccent else TapPanel,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(36.dp)
                                .clickable { selectedFilter = filter }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    filter,
                                    fontFamily = AnthropicSerifDisplay,
                                    color = if (isSelected) TapInk else TapMuted,
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                if (filteredRecords.isEmpty()) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Rounded.ReceiptLong, contentDescription = null, tint = TapMuted, modifier = Modifier.size(48.dp))
                            Spacer(Modifier.height(12.dp))
                            Text(if (records.isEmpty()) "No activity recorded yet" else "No matching activity", fontFamily = AnthropicSerifDisplay, color = TapText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(4.dp))
                            Text("Completed transfers will appear here", fontFamily = AnthropicSerifText, color = TapMuted, fontSize = 12.sp)
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filteredRecords, key = { it.id }) { record ->
                            ActivityRecordRow(
                                record = record,
                                onResend = { viewModel.resendFromHistory(record) },
                                onOpen = {
                                    val uri = record.filePath?.let(Uri::parse)
                                    if (uri?.scheme != "content") {
                                        Toast.makeText(context, "This older file cannot be opened directly.", Toast.LENGTH_SHORT).show()
                                    } else {
                                        try {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW).apply {
                                                    setDataAndType(uri, record.mimeType)
                                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                }
                                            )
                                        } catch (_: Exception) {
                                            Toast.makeText(context, "No app can open this file type.", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                onDelete = { viewModel.deleteHistoryRecord(record.id) }
                            )
                        }
                    }
                }
            }

            // Bottom Navigation
            MetroBottomBar(
                currentScreen = TapScreen.History,
                onNavigate = { screen -> viewModel.navigateTo(screen) }
            )
        }
    }
}

@Composable
private fun HistoryMetric(label: String, value: String, modifier: Modifier = Modifier, isIssue: Boolean = false) {
    Column(modifier = modifier) {
        Text(label, color = TapMuted, fontSize = 10.sp, fontFamily = AnthropicSerifText)
        Spacer(Modifier.height(2.dp))
        Text(
            value,
            color = if (isIssue) TapRed else TapText,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = AnthropicSerifDisplay,
            maxLines = 1
        )
    }
}

@Composable
private fun ActivityRecordRow(record: TransferRecord, onResend: () -> Unit, onOpen: () -> Unit, onDelete: () -> Unit) {
    val isSender = record.direction == TransferDirection.SENT
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = TapPanel,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (isSender) TapAccent.copy(alpha = 0.15f) else TapPanelLight),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (isSender) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward,
                    contentDescription = null,
                    tint = if (isSender) TapAccent else TapText,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(record.fileName, fontFamily = AnthropicSerifText, color = TapText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${formatFileSize(record.fileSize)} • ${if (isSender) "Sent to " else "From "}${record.peerName}",
                        fontFamily = AnthropicSerifText,
                        color = TapMuted,
                        fontSize = 11.sp
                    )
                }
            }
            Text(
                when (record.status) {
                    dev.tap.app.protocol.TransferStatus.COMPLETED -> "Verified ✓"
                    dev.tap.app.protocol.TransferStatus.FAILED -> "Failed"
                    dev.tap.app.protocol.TransferStatus.CANCELLED -> "Cancelled"
                    dev.tap.app.protocol.TransferStatus.IN_PROGRESS -> "In progress"
                },
                color = if (record.status == dev.tap.app.protocol.TransferStatus.COMPLETED) TapGreen else TapMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            if (isSender && !record.filePath.isNullOrBlank()) {
                IconButton(onClick = onResend, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.Replay, contentDescription = "Send again", tint = TapAccent, modifier = Modifier.size(17.dp))
                }
            } else if (!isSender && !record.filePath.isNullOrBlank()) {
                IconButton(onClick = onOpen, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.OpenInNew, contentDescription = "Open received file", tint = TapAccent, modifier = Modifier.size(17.dp))
                }
            }
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = onDelete, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete", tint = TapMuted, modifier = Modifier.size(16.dp))
            }
        }
    }
}
