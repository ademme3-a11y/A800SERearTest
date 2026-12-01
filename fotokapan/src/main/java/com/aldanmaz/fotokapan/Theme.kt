package com.aldanmaz.fotokapan

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Tilki turuncusu vurgulu, koyu tema. İkonla aynı renk dilini kullanır. */
private val FotokapanColors = darkColorScheme(
    primary = Color(0xFFFF8A3D),
    onPrimary = Color(0xFF1B0D00),
    secondary = Color(0xFFFFB27A),
    onSecondary = Color(0xFF1B0D00),
    secondaryContainer = Color(0xFF3B2B1F),
    onSecondaryContainer = Color(0xFFFFE2CC),
    background = Color(0xFF0E0E10),
    onBackground = Color(0xFFF2F2F4),
    surface = Color(0xFF17171B),
    onSurface = Color(0xFFF2F2F4),
    surfaceVariant = Color(0xFF232329),
    onSurfaceVariant = Color(0xFFB9B9C2),
    outline = Color(0xFF55555E),
    outlineVariant = Color(0xFF2F2F36),
    error = Color(0xFFFF6B6B)
)

@Composable
fun FotokapanTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = FotokapanColors, content = content)
}
