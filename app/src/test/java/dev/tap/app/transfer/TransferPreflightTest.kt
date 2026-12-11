package dev.tap.app.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferPreflightTest {
    @Test
    fun `preflight detects duplicates empty files and estimates duration`() {
        val summary = TransferPreflight.analyze(
            listOf(
                TransferPreflightItem("Photo.jpg", 5_000_000, "image/jpeg"),
                TransferPreflightItem("photo.JPG", 5_000_000, "image/jpeg"),
                TransferPreflightItem("empty.txt", 0, "text/plain")
            )
        )

        assertEquals(3, summary.fileCount)
        assertEquals(10_000_000, summary.totalBytes)
        assertEquals(setOf("photo.jpg"), summary.duplicateNames)
        assertEquals(1, summary.emptyFileCount)
        assertEquals(2, summary.estimatedSeconds(5_000_000))
        assertTrue(summary.warnings.any { it.contains("Empty") })
        assertTrue(summary.warnings.any { it.contains("Duplicate") })
    }

    @Test
    fun `preflight rejects invalid sizes and warns for huge transfers`() {
        val summary = TransferPreflight.analyze(
            listOf(
                TransferPreflightItem("broken.bin", -1, "application/octet-stream"),
                TransferPreflightItem("huge.bin", 6L * 1024 * 1024 * 1024, "application/octet-stream")
            )
        )

        assertEquals(1, summary.invalidSizeCount)
        assertTrue(summary.warnings.any { it.contains("unreadable") })
        assertTrue(summary.warnings.any { it.contains("over 5 GB") })
        assertEquals(0, summary.estimatedSeconds(0))
    }
}
