package dev.tap.app.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class TransferQueueTest {
    @Test
    fun `moves an item and keeps all other items ordered`() {
        val result = TransferQueue.move(listOf("one", "two", "three", "four"), 1, 2)

        assertEquals(listOf("one", "three", "four", "two"), result)
    }

    @Test
    fun `clamps movement and ignores invalid positions`() {
        assertEquals(listOf("two", "three", "one"), TransferQueue.move(listOf("one", "two", "three"), 0, 99))

        val original = listOf("one", "two")
        assertSame(original, TransferQueue.move(original, -1, 1))
    }
}
