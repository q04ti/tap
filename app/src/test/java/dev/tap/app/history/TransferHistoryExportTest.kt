package dev.tap.app.history

import dev.tap.app.history.data.TransferRecord
import dev.tap.app.protocol.TransferDirection
import dev.tap.app.protocol.TransferStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferHistoryExportTest {
    private fun record(
        name: String,
        direction: TransferDirection = TransferDirection.SENT,
        status: TransferStatus = TransferStatus.COMPLETED,
        size: Long = 100
    ) = TransferRecord(
        transferId = "id-$name",
        fileName = name,
        fileSize = size,
        mimeType = "text/plain",
        direction = direction,
        status = status,
        peerName = "Peer, Inc.",
        connectionMethod = "WebRTC Anywhere",
        timestamp = 0L
    )

    @Test
    fun `summary counts completed issues and directions`() {
        val records = listOf(
            record("sent.txt"),
            record("received.txt", TransferDirection.RECEIVED, size = 200),
            record("failed.txt", status = TransferStatus.FAILED, size = 300)
        )

        val summary = TransferHistoryExport.summarize(records)
        assertEquals(3, summary.totalTransfers)
        assertEquals(2, summary.completedTransfers)
        assertEquals(1, summary.issueTransfers)
        assertEquals(2, summary.sentTransfers)
        assertEquals(1, summary.receivedTransfers)
        assertEquals(300, summary.completedBytes)
    }

    @Test
    fun `csv escapes commas quotes and spreadsheet formulas`() {
        val csv = TransferHistoryExport.toCsv(listOf(record("=SUM(1,2) \"report\".txt")))

        assertTrue(csv.startsWith("timestamp,direction,status"))
        assertTrue(csv.contains("\"'=SUM(1,2) \"\"report\"\".txt\""))
        assertTrue(csv.contains("\"Peer, Inc.\""))
        assertTrue(csv.contains("1970-01-01T00:00:00Z"))
    }
}
