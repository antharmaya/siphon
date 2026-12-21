package com.antharmaya.siphon.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

data class SiphonSemanticColors(
    val accent: Color,
    val ok: Color,
    val bad: Color,
    val warn: Color,
    val subtleBorder: Color,
    val pillBg: Color,
    val drench: Color,
)

private val DarkSemantic = SiphonSemanticColors(
    accent = Color(0xFF6DA5F8),
    ok = Color(0xFF81C995),
    bad = Color(0xFFF08A7E),
    warn = Color(0xFFF6C667),
    subtleBorder = Color(0xFF22314A),
    pillBg = Color(0xFF152238),
    drench = Color(0xFF0A1220),
)

private val LightSemantic = SiphonSemanticColors(
    accent = Color(0xFF1256B2),
    ok = Color(0xFF1F6F43),
    bad = Color(0xFFA2362C),
    warn = Color(0xFF9E6B08),
    subtleBorder = Color(0xFFE0DDD6),
    pillBg = Color(0xFFECE9E2),
    drench = Color(0xFF0C172A),
)

val LocalSiphonColors = staticCompositionLocalOf { DarkSemantic }

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF6DA5F8),
    onPrimary = Color(0xFF081426),
    primaryContainer = Color(0xFF172E52),
    onPrimaryContainer = Color(0xFFD5E6FF),
    secondary = Color(0xFF8AB8FA),
    onSecondary = Color(0xFF081426),
    secondaryContainer = Color(0xFF1B3358),
    onSecondaryContainer = Color(0xFFD8E7FF),
    tertiary = Color(0xFF81C995),
    onTertiary = Color(0xFF072112),
    background = Color(0xFF0B1220),
    onBackground = Color(0xFFEEECE9),
    surface = Color(0xFF101A2B),
    onSurface = Color(0xFFEEECE9),
    surfaceVariant = Color(0xFF162338),
    onSurfaceVariant = Color(0xFF9EADC2),
    surfaceContainerLowest = Color(0xFF09101C),
    surfaceContainerLow = Color(0xFF101A2B),
    surfaceContainer = Color(0xFF132034),
    surfaceContainerHigh = Color(0xFF172740),
    surfaceContainerHighest = Color(0xFF1C2F4C),
    outline = Color(0xFF2B3E5E),
    outlineVariant = Color(0xFF1E2D45),
    error = Color(0xFFF08A7E),
    errorContainer = Color(0xFF3E1F1D),
    onErrorContainer = Color(0xFFFFD8D3),
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF1256B2),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE9FF),
    onPrimaryContainer = Color(0xFF0A2756),
    secondary = Color(0xFF2B6CC4),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE9FF),
    onSecondaryContainer = Color(0xFF0E3268),
    tertiary = Color(0xFF1F6F43),
    onTertiary = Color.White,
    background = Color(0xFFF9F7F4),
    onBackground = Color(0xFF241C17),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF241C17),
    surfaceVariant = Color(0xFFF1EEE8),
    onSurfaceVariant = Color(0xFF675E57),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F4F0),
    surfaceContainer = Color(0xFFF1EEE8),
    surfaceContainerHigh = Color(0xFFEBE7E0),
    surfaceContainerHighest = Color(0xFFE5E0D7),
    outline = Color(0xFFCFC9BE),
    outlineVariant = Color(0xFFE3DFD7),
    error = Color(0xFFA2362C),
    errorContainer = Color(0xFFFBE7E5),
    onErrorContainer = Color(0xFF6B1E18),
)

@Composable
fun SiphonTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val semantic = if (darkTheme) DarkSemantic else LightSemantic
    val scheme = if (darkTheme) DarkScheme else LightScheme
    CompositionLocalProvider(LocalSiphonColors provides semantic) {
        MaterialTheme(
            colorScheme = scheme,
            content = content,
        )
    }
}
