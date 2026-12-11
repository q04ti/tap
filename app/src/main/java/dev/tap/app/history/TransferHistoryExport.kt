package dev.tap.app.history

import dev.tap.app.history.data.TransferRecord
import dev.tap.app.protocol.TransferDirection
import dev.tap.app.protocol.TransferStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class TransferHistorySummary(
    val totalTransfers: Int,
    val completedTransfers: Int,
    val issueTransfers: Int,
    val sentTransfers: Int,
    val receivedTransfers: Int,
    val completedBytes: Long
)

object TransferHistoryExport {
    private val spreadsheetFormulaPrefixes = setOf('=', '+', '-', '@')

    fun summarize(records: List<TransferRecord>): TransferHistorySummary = TransferHistorySummary(
        totalTransfers = records.size,
        completedTransfers = records.count { it.status == TransferStatus.COMPLETED },
        issueTransfers = records.count { it.status == TransferStatus.FAILED || it.status == TransferStatus.CANCELLED },
        sentTransfers = records.count { it.direction == TransferDirection.SENT },
        receivedTransfers = records.count { it.direction == TransferDirection.RECEIVED },
        completedBytes = records
            .asSequence()
            .filter { it.status == TransferStatus.COMPLETED }
            .fold(0L) { total, record ->
                val size = record.fileSize.coerceAtLeast(0L)
                if (Long.MAX_VALUE - total < size) Long.MAX_VALUE else total + size
            }
    )

    fun toCsv(records: List<TransferRecord>): String = buildString {
        appendLine("timestamp,direction,status,file_name,file_size_bytes,mime_type,peer,connection_method,transfer_id")
        records.forEach { record ->
            appendLine(
                listOf(
                    formatTimestamp(record.timestamp),
                    record.direction.name,
                    record.status.name,
                    record.fileName,
                    record.fileSize.toString(),
                    record.mimeType,
                    record.peerName,
                    record.connectionMethod,
                    record.transferId
                ).joinToString(",", transform = ::escapeCsvCell)
            )
        }
    }

    private fun formatTimestamp(timestamp: Long): String = SimpleDateFormat(
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        Locale.US
    ).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(timestamp))

    private fun escapeCsvCell(raw: String): String {
        val protected = if (raw.firstOrNull()?.let { it in spreadsheetFormulaPrefixes } == true) "'$raw" else raw
        return "\"${protected.replace("\"", "\"\"")}\""
    }
}
