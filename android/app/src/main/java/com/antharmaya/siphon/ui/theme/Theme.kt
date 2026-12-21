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
    drench = Color(0xFF0C172A),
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
    primaryContainer = Color(0xFF172D50),
    onPrimaryContainer = Color(0xFFD5E4FF),
    secondary = Color(0xFF9BC2FB),
    onSecondary = Color(0xFF0C172A),
    background = Color(0xFF0C1422),
    onBackground = Color(0xFFEEECE9),
    surface = Color(0xFF111C2E),
    onSurface = Color(0xFFEEECE9),
    surfaceVariant = Color(0xFF18263D),
    onSurfaceVariant = Color(0xFFA3B1C6),
    outline = Color(0xFF2A3A57),
    error = Color(0xFFF08A7E),
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF1256B2),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE9FF),
    onPrimaryContainer = Color(0xFF0A2756),
    secondary = Color(0xFF2B6CC4),
    onSecondary = Color.White,
    background = Color(0xFFF9F7F4),
    onBackground = Color(0xFF241C17),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF241C17),
    surfaceVariant = Color(0xFFF1EEE8),
    onSurfaceVariant = Color(0xFF675E57),
    outline = Color(0xFFD7D2C9),
    error = Color(0xFFA2362C),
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
