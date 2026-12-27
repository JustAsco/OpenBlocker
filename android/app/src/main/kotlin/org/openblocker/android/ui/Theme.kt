package org.openblocker.android.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// The desktop app's colors (src/index.css).
private val Dark = darkColorScheme(
    primary = Color(0xFF8B5CF6),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF2E2450),
    onPrimaryContainer = Color(0xFFDDD6FE),
    secondary = Color(0xFF06B6D4),
    onSecondary = Color.Black,
    secondaryContainer = Color(0xFF2E2450),
    onSecondaryContainer = Color(0xFFDDD6FE),
    tertiary = Color(0xFF10B981),
    background = Color(0xFF0A0A10),
    onBackground = Color(0xFFECECF3),
    surface = Color(0xFF0A0A10),
    onSurface = Color(0xFFECECF3),
    onSurfaceVariant = Color(0xFF9A9AB0),
    surfaceContainerLow = Color(0xFF171723),
    surfaceContainer = Color(0xFF12121B),
    surfaceContainerHigh = Color(0xFF1E1E2D),
    surfaceContainerHighest = Color(0xFF262637),
    outline = Color(0xFF66667D),
    outlineVariant = Color(0xFF262637),
    error = Color(0xFFF87171),
)

private val Light = lightColorScheme(
    primary = Color(0xFF7C3AED),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEDE9FE),
    onPrimaryContainer = Color(0xFF4C1D95),
    secondary = Color(0xFF0891B2),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEDE9FE),
    onSecondaryContainer = Color(0xFF4C1D95),
    tertiary = Color(0xFF059669),
    background = Color(0xFFF4F4F8),
    onBackground = Color(0xFF16161F),
    surface = Color(0xFFF4F4F8),
    onSurface = Color(0xFF16161F),
    onSurfaceVariant = Color(0xFF555569),
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFECECF3),
    surfaceContainerHighest = Color(0xFFE0E0EA),
    outline = Color(0xFF85859A),
    outlineVariant = Color(0xFFE0E0EA),
    error = Color(0xFFDC2626),
)

val Amber: Color @Composable get() = if (isSystemInDarkTheme()) Color(0xFFFBBF24) else Color(0xFFB45309)

/** Behind the shield, as in public/logo.svg. */
val LogoGradient = Brush.linearGradient(listOf(Color(0xFF8B5CF6), Color(0xFF06B6D4)))

/** For buttons: dark enough all the way for white text. */
val BrandGradient = Brush.linearGradient(listOf(Color(0xFF7C3AED), Color(0xFF3F6FE0)))

@Composable
fun OpenBlockerTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
