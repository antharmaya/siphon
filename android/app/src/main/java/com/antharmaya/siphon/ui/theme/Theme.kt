package com.antharmaya.siphon.ui.theme

import com.antharmaya.siphon.R
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.antharmaya.siphon.model.Words
import com.antharmaya.siphon.model.say
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.data.SiphonPrefs

/**
 * Siphon is black, so the only bright things on screen are the person's pictures and the engine
 * (the mark). One accent marks the main action. Colours that carry meaning never follow the accent.
 */
object Night {
    val Bg = Color(0xFF000000)
    val Panel = Color(0xFF12161F)
    val PanelHigh = Color(0xFF1C2230)
    val Line = Color(0xFF262D3B)
    val Ink = Color(0xFFF1F3F5)
    val Muted = Color(0xFF9BA7B9)
    val Live = Color(0xFF54B9F5)
    val Good = Color(0xFF35DBA6)
    val Warn = Color(0xFFFFC95E)
    val Bad = Color(0xFFFF8A70)
    val WarnPanel = Color(0xFF221A08)
}

enum class Accent(val id: String, private val word: Int, val color: Color) {
    LIME("lime", R.string.colour_lime, Color(0xFFDCF763)),
    MINT("mint", R.string.colour_mint, Color(0xFF4FE3B4)),
    SKY("sky", R.string.colour_sky, Color(0xFF6CC5FF)),
    PEACH("peach", R.string.colour_peach, Color(0xFFFFB38A)),
    VIOLET("violet", R.string.colour_violet, Color(0xFFC0A9FF));

    val label get() = say(word)
}

enum class Corners(val id: String, private val word: Int, val scale: Float) { ROUND("round", R.string.corners_round, 1f), SOFT("soft", R.string.corners_soft, .5f), SQUARE("square", R.string.corners_square, .12f); val label get() = say(word) }
enum class Motion(val id: String, private val word: Int) { FULL("full", R.string.motion_full), CALM("calm", R.string.motion_calm), STILL("still", R.string.motion_still); val label get() = say(word) }

/** Home as big pictures, a tighter grid, or quiet rows. */
enum class HomeStyle(val id: String, private val word: Int) { BIG("pictures", R.string.home_big), GRID("grid", R.string.home_grid), LIST("list", R.string.home_list); val label get() = say(word) }
/** Which hand holds the phone: the button used most sits under that thumb. */
enum class Hand(val id: String, private val word: Int) { LEFT("left", R.string.hand_left), RIGHT("right", R.string.hand_right); val label get() = say(word) }
/** What sits beside "Paste a link". */
enum class Beside(val id: String, private val word: Int) { LIBRARY("library", R.string.library), BROWSER("browser", R.string.browser); val label get() = say(word) }

/** How speed is set while something plays: a wheel under the thumb, or the film itself, squeezed. */
enum class Pace(val id: String, private val word: Int) { WHEEL("wheel", R.string.pace_wheel), FILM("film", R.string.pace_film); val label get() = say(word) }

/** What the person chose under Settings, Look. */
@Immutable
data class Look(
    val accent: Accent = Accent.LIME, val home: HomeStyle = HomeStyle.BIG, val corners: Corners = Corners.ROUND, val motion: Motion = Motion.FULL,
    val hand: Hand = Hand.RIGHT, val beside: Beside = Beside.LIBRARY, val pace: Pace = Pace.WHEEL,
) {
    val pictures: Boolean get() = home != HomeStyle.LIST
    fun round(dp: Dp): Dp = dp * corners.scale
    /** Durations: calm is quicker and plainer, still is instant. */
    fun ms(full: Int): Int = when (motion) { Motion.FULL -> full; Motion.CALM -> (full * .6f).toInt(); Motion.STILL -> 0 }

    fun save(p: SiphonPrefs) {
        p.lookAccent = accent.id
        p.lookHome = home.id
        p.lookHand = hand.id
        p.lookBeside = beside.id
        p.lookCorners = corners.id
        p.lookMotion = motion.id
        p.lookPace = pace.id
    }

    companion object {
        fun from(p: SiphonPrefs) = Look(
            Accent.entries.firstOrNull { it.id == p.lookAccent } ?: Accent.LIME,
            HomeStyle.entries.firstOrNull { it.id == p.lookHome } ?: HomeStyle.BIG,
            Corners.entries.firstOrNull { it.id == p.lookCorners } ?: Corners.ROUND,
            Motion.entries.firstOrNull { it.id == p.lookMotion } ?: Motion.FULL,
            Hand.entries.firstOrNull { it.id == p.lookHand } ?: Hand.RIGHT,
            Beside.entries.firstOrNull { it.id == p.lookBeside } ?: Beside.LIBRARY,
            Pace.entries.firstOrNull { it.id == p.lookPace } ?: Pace.WHEEL,
        )
    }
}

val LocalLook = staticCompositionLocalOf { Look() }

/** Freezes the live mark at this many seconds; screenshots use it so a frame never changes. */
val LocalFrozenTime = staticCompositionLocalOf<Float?> { null }

private fun scheme(look: Look) = darkColorScheme(
    primary = look.accent.color, onPrimary = Color(0xFF0B0F05),
    primaryContainer = Night.PanelHigh, onPrimaryContainer = Night.Ink,
    secondary = Night.Ink, onSecondary = Color.Black, secondaryContainer = Night.PanelHigh, onSecondaryContainer = Night.Ink,
    tertiary = Night.Good, onTertiary = Color(0xFF04140D),
    background = Night.Bg, onBackground = Night.Ink, surface = Night.Bg, onSurface = Night.Ink,
    surfaceVariant = Night.Panel, onSurfaceVariant = Night.Muted,
    surfaceContainerLowest = Night.Bg, surfaceContainerLow = Color(0xFF0B0E14), surfaceContainer = Night.Panel,
    surfaceContainerHigh = Night.Panel, surfaceContainerHighest = Night.PanelHigh,
    outline = Color(0xFF6B778F), outlineVariant = Night.Line,
    error = Night.Bad, onError = Color(0xFF2A0B05), errorContainer = Color(0xFF3A1610), onErrorContainer = Color(0xFFFFD9D0),
)

/** Material's defaults, without the extra letter spacing it adds to body text. */
private val type = Typography().let { t ->
    t.copy(bodyLarge = t.bodyLarge.copy(letterSpacing = 0.sp), bodyMedium = t.bodyMedium.copy(letterSpacing = 0.sp), bodySmall = t.bodySmall.copy(letterSpacing = 0.sp), labelLarge = t.labelLarge.copy(letterSpacing = 0.sp))
}

@Composable
fun SiphonTheme(look: Look = Look(), content: @Composable () -> Unit) {
    tongue()
    CompositionLocalProvider(LocalLook provides look, LocalLayoutDirection provides if (Words.fromRight) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        MaterialTheme(colorScheme = scheme(look), typography = type, content = content)
    }
}

/** The language on the screen. It changes when the phone's does, or when one is picked for Siphon. */
@Composable
fun tongue(): Any = LocalConfiguration.current.locales to Words.times
