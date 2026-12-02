package com.pintagrama.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** The score is always printed on light paper, whatever the app theme is. */
val PaperColor = Color(0xFFFDFDFF)
val InkColor = Color(0xFF141824)
val HighlightColor = Color(0xFFF0A400)

/** Colours of the voices of a staff that has several: index 1 is the first voice. Chosen to stay apart for colour-blind readers. */
val VoiceColors: List<Color> = listOf(InkColor, Color(0xFF1F5FD6), Color(0xFFD9731A), Color(0xFF1E8E5A), Color(0xFF8A3FC4))

private val LightColors = lightColorScheme(
    primary = Color(0xFF2A4FD8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE3E8F8),
    onPrimaryContainer = Color(0xFF141824),
    background = Color(0xFFECEFF6),
    onBackground = Color(0xFF141824),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF141824),
    surfaceVariant = Color(0xFFE3E8F8),
    onSurfaceVariant = Color(0xFF5D6882),
    outline = Color(0xFFD3D8E6),
    error = Color(0xFFC4361F),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF7B97FF),
    onPrimary = Color(0xFF0F121A),
    primaryContainer = Color(0xFF262E47),
    onPrimaryContainer = Color(0xFFEEF1F9),
    background = Color(0xFF0F121A),
    onBackground = Color(0xFFEEF1F9),
    surface = Color(0xFF1A1F2D),
    onSurface = Color(0xFFEEF1F9),
    surfaceVariant = Color(0xFF262E47),
    onSurfaceVariant = Color(0xFF98A2BD),
    outline = Color(0xFF2B3247),
    error = Color(0xFFFF8A73),
)

@Composable
fun PintagramaTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors, content = content)
}
