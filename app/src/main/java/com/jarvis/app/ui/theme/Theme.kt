package com.jarvis.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Pitch-black OLED theme (spec 11.2.1). */
val OledBlack = Color(0xFF000000)
val Accent = Color(0xFF00E5FF)

private val Scheme = darkColorScheme(
    primary = Accent,
    onPrimary = OledBlack,
    secondary = Accent,
    background = OledBlack,
    onBackground = Color(0xFFECECEC),
    surface = OledBlack,
    onSurface = Color(0xFFECECEC),
    surfaceVariant = Color(0xFF101010),
    onSurfaceVariant = Color(0xFFB0B0B0),
    surfaceContainer = OledBlack,
    surfaceContainerLow = OledBlack,
    surfaceContainerHigh = Color(0xFF0A0A0A),
    surfaceContainerHighest = Color(0xFF121212),
    outline = Color(0xFF2A2A2A),
    error = Color(0xFFFF5370),
)

@Composable
fun JarvisTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, content = content)
}
