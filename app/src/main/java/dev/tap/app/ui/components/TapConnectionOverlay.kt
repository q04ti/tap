package dev.tap.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.tap.app.ui.theme.AnthropicSerifDisplay
import dev.tap.app.ui.theme.AnthropicSerifText
import kotlinx.coroutines.delay

/**
 * Full-screen connection moment shown on both TAP phones after the NFC bootstrap.
 * It is deliberately short and non-interactive so receiver consent is never bypassed.
 */
@Composable
fun TapConnectionOverlay(
    peerName: String,
    fileCount: Int,
    sasCode: String,
    onFinished: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    var connected by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(true) }
    val convergence by animateFloatAsState(
        targetValue = if (connected) 1f else 0f,
        animationSpec = tween(700, easing = FastOutSlowInEasing),
        label = "phoneConvergence"
    )
    val successScale by animateFloatAsState(
        targetValue = if (connected) 1f else 0.25f,
        animationSpec = tween(420, delayMillis = 520, easing = FastOutSlowInEasing),
        label = "connectionSuccess"
    )

    LaunchedEffect(Unit) {
        delay(120)
        connected = true
        delay(620)
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        delay(1700)
        visible = false
        delay(260)
        onFinished()
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(240))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF17221B), TapInk, Color.Black),
                        radius = 1050f
                    )
                )
                .padding(horizontal = 28.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier.size(width = 260.dp, height = 178.dp),
                    contentAlignment = Alignment.Center
                ) {
                    repeat(3) { index ->
                        Box(
                            modifier = Modifier
                                .size((92 + index * 36).dp)
                                .scale(0.72f + convergence * 0.28f)
                                .clip(CircleShape)
                                .border(
                                    width = 1.dp,
                                    color = TapAccent.copy(alpha = (0.28f - index * 0.07f) * convergence),
                                    shape = CircleShape
                                )
                        )
                    }

                    Icon(
                        imageVector = Icons.Rounded.PhoneAndroid,
                        contentDescription = "Your phone",
                        tint = Color.White,
                        modifier = Modifier
                            .offset(x = (-82 + 55 * convergence).dp)
                            .rotate(-12f + 8f * convergence)
                            .size(70.dp)
                    )
                    Icon(
                        imageVector = Icons.Rounded.PhoneAndroid,
                        contentDescription = "Nearby phone",
                        tint = TapAccent,
                        modifier = Modifier
                            .offset(x = (82 - 55 * convergence).dp)
                            .rotate(12f - 8f * convergence)
                            .size(70.dp)
                    )

                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .scale(successScale)
                            .clip(CircleShape)
                            .background(TapAccent),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Connected",
                            tint = TapInk,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }

                Text(
                    text = "TAP CONNECTED",
                    color = TapAccent,
                    fontFamily = AnthropicSerifDisplay,
                    fontWeight = FontWeight.Black,
                    fontSize = 14.sp,
                    letterSpacing = 2.4.sp
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = peerName.ifBlank { "Nearby TAP device" },
                    color = Color.White,
                    fontFamily = AnthropicSerifDisplay,
                    fontWeight = FontWeight.Bold,
                    fontSize = 26.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (fileCount == 1) "1 item ready to share" else "$fileCount items ready to share",
                    color = TapMuted,
                    fontFamily = AnthropicSerifText,
                    fontSize = 14.sp
                )

                if (sasCode.isNotBlank()) {
                    Spacer(Modifier.height(24.dp))
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(TapPanel.copy(alpha = 0.92f))
                            .border(1.dp, TapAccent.copy(alpha = 0.38f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 28.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "MATCH ON BOTH PHONES",
                            color = TapMuted,
                            fontFamily = AnthropicSerifText,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            letterSpacing = 1.2.sp
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = sasCode,
                            color = Color.White,
                            fontFamily = AnthropicSerifDisplay,
                            fontWeight = FontWeight.Black,
                            fontSize = 26.sp,
                            letterSpacing = 4.sp
                        )
                    }
                }
            }
        }
    }
}
