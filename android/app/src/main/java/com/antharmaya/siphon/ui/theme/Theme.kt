package com.antharmaya.siphon.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Lagoon: lime, green, blue and indigo on black. Lime is for the one main button, green for progress
 * and saved, blue for links and choices, amber for "needs you" and nothing else. Indigo is only ever
 * inside the mark: on black it is too dark to read.
 */
data class SiphonSemanticColors(
    val accent: Color,
    val ok: Color,
    val onOk: Color,
    val bad: Color,
    val badFill: Color,
    val warn: Color,
    val warnFill: Color,
    val subtleBorder: Color,
    val pillBg: Color,
    val drench: Color,
    /** The one main button on a screen. */
    val main: Color,
    val onMain: Color,
    /** What the mark sits on. Its colors are too pale for a light page, so there it gets a dark disc. */
    val markHolder: Color,
    val markSize: Dp,
)

private val Lime = Color(0xFFDCF763)
private val Ink = Color(0xFF05070C)

private val DarkSemantic = SiphonSemanticColors(
    accent = Color(0xFF4DB5F0),
    ok = Color(0xFF35DBA6),
    onOk = Ink,
    bad = Color(0xFFFF8270),
    badFill = Color(0xFF341614),
    warn = Color(0xFFF6C667),
    warnFill = Color(0xFF2B2412),
    subtleBorder = Color(0xFF1C2638),
    pillBg = Color(0xFF131D2F),
    drench = Color(0xFF0A0F18),
    main = Lime,
    onMain = Ink,
    markHolder = Color.Transparent,
    markSize = 54.dp,
)

private val LightSemantic = SiphonSemanticColors(
    accent = Color(0xFF0B63A5),
    ok = Color(0xFF0B7A57),
    onOk = Color.White,
    bad = Color(0xFFA2362C),
    badFill = Color(0xFFFBE7E5),
    warn = Color(0xFF7D5200),
    warnFill = Color(0xFFFFEFC9),
    subtleBorder = Color(0xFFE0DDD6),
    pillBg = Color(0xFFECE9E2),
    drench = Color(0xFF0C172A),
    main = Ink,
    onMain = Lime,
    markHolder = Ink,
    markSize = 42.dp,
)

val LocalSiphonColors = staticCompositionLocalOf { DarkSemantic }

private val DarkScheme = darkColorScheme(
    primary = Lime,
    onPrimary = Ink,
    primaryContainer = Color(0xFF2A3312),
    onPrimaryContainer = Color(0xFFEEFBB4),
    secondary = Color(0xFF4DB5F0),
    onSecondary = Ink,
    secondaryContainer = Color(0xFF123A57),
    onSecondaryContainer = Color(0xFFD3ECFC),
    tertiary = Color(0xFF35DBA6),
    onTertiary = Ink,
    background = Color.Black,
    onBackground = Color(0xFFEEECE9),
    surface = Color(0xFF0D131E),
    onSurface = Color(0xFFEEECE9),
    surfaceVariant = Color(0xFF131D2F),
    onSurfaceVariant = Color(0xFF9EADC2),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0D131E),
    surfaceContainer = Color(0xFF111928),
    surfaceContainerHigh = Color(0xFF172235),
    surfaceContainerHighest = Color(0xFF1D2A40),
    outline = Color(0xFF2B3A54),
    outlineVariant = Color(0xFF1C2638),
    error = Color(0xFFFF8270),
    errorContainer = Color(0xFF3E1F1D),
    onErrorContainer = Color(0xFFFFD8D3),
)

private val LightScheme = lightColorScheme(
    primary = Ink,
    onPrimary = Lime,
    primaryContainer = Color(0xFFE6F5A0),
    onPrimaryContainer = Color(0xFF1B2206),
    secondary = Color(0xFF0B63A5),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6EBFA),
    onSecondaryContainer = Color(0xFF08395F),
    tertiary = Color(0xFF0B7A57),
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
