package dev.tap.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.tap.app.webrtc.PairingSessionExpiry
import kotlinx.coroutines.delay

@Composable
fun rememberPairingSecondsRemaining(expiresAtMillis: Long): Long {
    var seconds by remember(expiresAtMillis) {
        mutableLongStateOf(PairingSessionExpiry.secondsRemaining(expiresAtMillis, System.currentTimeMillis()))
    }

    LaunchedEffect(expiresAtMillis) {
        do {
            seconds = PairingSessionExpiry.secondsRemaining(expiresAtMillis, System.currentTimeMillis())
            if (seconds > 0L) delay(1_000L)
        } while (seconds > 0L)
    }

    return seconds
}
