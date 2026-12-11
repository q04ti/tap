package dev.tap.app.webrtc

object PairingSessionExpiry {
    const val LIFETIME_MS = 10 * 60 * 1000L

    fun secondsRemaining(expiresAtMillis: Long, nowMillis: Long): Long =
        ((expiresAtMillis - nowMillis).coerceAtLeast(0L) + 999L) / 1000L

    fun format(seconds: Long): String {
        val safeSeconds = seconds.coerceAtLeast(0L)
        return "%d:%02d".format(safeSeconds / 60, safeSeconds % 60)
    }
}
