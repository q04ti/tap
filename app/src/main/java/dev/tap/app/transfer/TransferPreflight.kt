package dev.tap.app.transfer

import kotlin.math.ceil

data class TransferPreflightItem(
    val name: String,
    val sizeBytes: Long,
    val mimeType: String
)

data class TransferPreflightSummary(
    val fileCount: Int,
    val totalBytes: Long,
    val duplicateNames: Set<String>,
    val emptyFileCount: Int,
    val invalidSizeCount: Int,
    val warnings: List<String>
) {
    fun estimatedSeconds(bytesPerSecond: Long): Long {
        if (totalBytes <= 0 || bytesPerSecond <= 0) return 0
        return ceil(totalBytes.toDouble() / bytesPerSecond.toDouble()).toLong()
    }
}

object TransferPreflight {
    private const val LARGE_BATCH_FILES = 100
    private const val LARGE_TRANSFER_BYTES = 5L * 1024 * 1024 * 1024

    fun analyze(items: List<TransferPreflightItem>): TransferPreflightSummary {
        val invalidSizeCount = items.count { it.sizeBytes < 0 }
        val safeItems = items.filter { it.sizeBytes >= 0 }
        var totalBytes = 0L
        var overflowed = false
        safeItems.forEach { item ->
            if (Long.MAX_VALUE - totalBytes < item.sizeBytes) overflowed = true
            else totalBytes += item.sizeBytes
        }

        val duplicateNames = items
            .groupBy { it.name.trim().lowercase() }
            .filterValues { it.size > 1 }
            .keys
            .filter { it.isNotBlank() }
            .toSortedSet()

        val warnings = buildList {
            if (items.isEmpty()) add("Add at least one file before sharing.")
            if (invalidSizeCount > 0) add("$invalidSizeCount file(s) have an unreadable size.")
            if (items.any { it.sizeBytes == 0L }) add("Empty files will be sent and preserved as zero-byte files.")
            if (overflowed) add("The selected total is too large to calculate safely.")
            if (items.size > LARGE_BATCH_FILES) add("Large batches may take longer to prepare and verify.")
            if (totalBytes > LARGE_TRANSFER_BYTES) add("This transfer is over 5 GB; keep both phones powered and connected.")
            if (duplicateNames.isNotEmpty()) add("Duplicate file names will be preserved and renamed safely on receipt.")
        }

        return TransferPreflightSummary(
            fileCount = items.size,
            totalBytes = totalBytes,
            duplicateNames = duplicateNames,
            emptyFileCount = items.count { it.sizeBytes == 0L },
            invalidSizeCount = invalidSizeCount,
            warnings = warnings
        )
    }
}
