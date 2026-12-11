package dev.tap.app.transfer

object TransferQueue {
    fun <T> move(items: List<T>, currentIndex: Int, offset: Int): List<T> {
        if (currentIndex !in items.indices || offset == 0) return items
        val targetIndex = (currentIndex + offset).coerceIn(items.indices)
        if (targetIndex == currentIndex) return items

        return items.toMutableList().apply {
            val item = removeAt(currentIndex)
            add(targetIndex, item)
        }
    }
}
