package com.example.logcam.presentation.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object LogCamColors {
    val Background = Color(0xFF0A0A0B)
    val PanelSurface = Color(0xCC111419)
    val PanelBorder = Color(0x2EFFFFFF)
    val Amber = Color(0xFFF59E0B)
    val AmberBright = Color(0xFFFBBF24)
    val RecordRed = Color(0xFFEF4444)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextMuted = Color(0xFF9CA3AF)
}

private val LogCamColorScheme = darkColorScheme(
    primary = LogCamColors.Amber,
    secondary = LogCamColors.AmberBright,
    background = LogCamColors.Background,
    surface = Color(0xFF15181E),
    onPrimary = Color.Black,
    onBackground = Color.White,
    onSurface = Color.White,
)

@Composable
fun LogCamTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LogCamColorScheme,
        content = content,
    )
}
