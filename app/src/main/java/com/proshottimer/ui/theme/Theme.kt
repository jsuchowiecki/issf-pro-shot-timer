package com.proshottimer.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.proshottimer.R

/**
 * "Signal lamp": the app is black and white, and red and green belong to the
 * range lights and to shots judged against them. Dark only, for dim halls;
 * range mode turns the brightness up for sunlit benches.
 */
object Ink {
    val Background = Color(0xFF0B0D0C)
    val Panel = Color(0xFF171B19)
    /** Hairlines between rows; decorative, so contrast does not apply. */
    val Line = Color(0xFF2B322F)
    /** Borders of controls: at least 3:1 on both backgrounds. */
    val Outline = Color(0xFF727D77)
    val Text = Color(0xFFF3F6F4)
    val Dim = Color(0xFFB4BEB9)
    /** A shot outside its window. */
    val Miss = Color(0xFFFF8A7E)
    /** Something the app is not sure about, or warns of. */
    val Caution = Color(0xFFFFC400)
    val CautionPanel = Color(0xFF241F0A)
}

object Space {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 20.dp
    val xl = 32.dp

    /** Smallest touch target, and the one for gloves. */
    val touch = 48.dp
    val glove = 64.dp
}

/** Fixed, maximum-contrast signal colours mirroring the lights on an electronic range. */
data class RangePalette(
    val open: Color,
    val closed: Color,
    /** Everything that is not a signal: load, rest, armed, paused. */
    val neutral: Color,
    /** Text and icons on the closed and neutral fields. */
    val onCue: Color,
    /** Text and icons on the open field. */
    val onOpen: Color,
    /** Window and closed time on the review timeline, dark enough for white markers. */
    val openTrack: Color,
    val closedTrack: Color,
)

object RangeColors {
    /** Red and green, like the range lights. Luminance contrast between them is about 3:1. */
    val Standard = RangePalette(
        open = Color(0xFF00C853),
        closed = Color(0xFFB3001B),
        neutral = Ink.Panel,
        onCue = Color.White,
        onOpen = Color.Black,
        openTrack = Color(0xFF0A7A39),
        closedTrack = Color(0xFF5A0A14),
    )

    /**
     * For red-green colour blindness (about 8% of men): bright orange open
     * against dark blue closed, separated by luminance as well as hue.
     */
    val ColorBlind = RangePalette(
        open = Color(0xFFFFB300),
        closed = Color(0xFF0D3C8C),
        neutral = Ink.Panel,
        onCue = Color.White,
        onOpen = Color.Black,
        openTrack = Color(0xFF8A6100),
        closedTrack = Color(0xFF0A2A63),
    )
}

/** The palette range mode and its review draw with; set from Settings. */
val LocalRangePalette = staticCompositionLocalOf { RangeColors.Standard }

@OptIn(ExperimentalTextApi::class)
private fun variable(file: Int, vararg weights: FontWeight) = FontFamily(
    weights.map { Font(file, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight))) },
)

private val Sans = variable(R.font.sofia_sans, FontWeight.Normal, FontWeight.SemiBold, FontWeight.Bold)
private val Condensed = variable(R.font.sofia_sans_extra_condensed, FontWeight.ExtraBold)

/** Condensed and heavy, with figures of equal width so that changing numbers stand still. */
private fun figures(size: Int) = TextStyle(
    fontFamily = Condensed, fontWeight = FontWeight.ExtraBold,
    fontSize = size.sp, lineHeight = size.sp, fontFeatureSettings = "tnum",
)

private fun prose(size: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = Sans, fontWeight = weight, fontSize = size.sp, lineHeight = (size * 1.3f).sp,
)

/** Display and headline are for titles and numbers, the rest for reading. */
private val type = Typography(
    displayLarge = figures(104),
    displayMedium = figures(72),
    displaySmall = figures(44),
    headlineLarge = figures(40),
    headlineMedium = figures(36),
    headlineSmall = figures(26),
    titleLarge = prose(22, FontWeight.Bold),
    titleMedium = prose(18, FontWeight.SemiBold),
    titleSmall = prose(16, FontWeight.Bold),
    bodyLarge = prose(18),
    bodyMedium = prose(16),
    bodySmall = prose(15),
    labelLarge = prose(17, FontWeight.Bold),
    labelMedium = prose(15, FontWeight.SemiBold),
    labelSmall = prose(14, FontWeight.SemiBold),
)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(16.dp),
)

private val colors = darkColorScheme(
    primary = Ink.Text,
    onPrimary = Ink.Background,
    primaryContainer = Ink.Text,
    onPrimaryContainer = Ink.Background,
    secondary = Ink.Dim,
    onSecondary = Ink.Background,
    secondaryContainer = Ink.Line,
    onSecondaryContainer = Ink.Text,
    background = Ink.Background,
    onBackground = Ink.Text,
    surface = Ink.Background,
    onSurface = Ink.Text,
    surfaceVariant = Ink.Panel,
    onSurfaceVariant = Ink.Dim,
    surfaceContainerLowest = Ink.Background,
    surfaceContainerLow = Ink.Panel,
    surfaceContainer = Ink.Panel,
    surfaceContainerHigh = Ink.Panel,
    surfaceContainerHighest = Ink.Line,
    outline = Ink.Outline,
    outlineVariant = Ink.Line,
    error = Ink.Miss,
    onError = Ink.Background,
)

@Composable
fun ProShotTimerTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = type, shapes = shapes, content = content)
}
