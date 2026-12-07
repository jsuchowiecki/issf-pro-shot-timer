package com.proshottimer.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Dark by default: dim indoor ranges, night-vision preservation. The range-mode
 * cue colors below are NOT theme colors - they are fixed, maximum-contrast
 * signal colors mirroring EST lights and must look identical in both themes.
 */
data class RangePalette(
    val open: Color,
    val closed: Color,
    /** Amber accents on the ATTENTION screen. */
    val readyAccent: Color,
    val load: Color,
    val rest: Color,
    val paused: Color,
    /** Text and icons on the closed/neutral fields. */
    val onCue: Color,
    /** Text and icons on the open field. */
    val onOpen: Color,
    /** Shot markers that are late but inside the EST tolerance band. */
    val estBand: Color,
)

object RangeColors {
    /** Red/green, like EST lights. Open vs closed luminance contrast is about 3:1. */
    val Standard = RangePalette(
        open = Color(0xFF00C853),
        closed = Color(0xFFB3001B),
        readyAccent = Color(0xFFFFC400),
        load = Color(0xFF1A237E),
        rest = Color(0xFF263238),
        paused = Color(0xFF424242),
        onCue = Color.White,
        onOpen = Color.Black,
        estBand = Color(0xFFFF9100),
    )

    /**
     * For red-green colour blindness (about 8% of men; RFP is a men's event):
     * bright orange open against dark blue closed, separated by luminance as
     * well as hue. The icon and the word carry the state too.
     */
    val ColorBlind = RangePalette(
        open = Color(0xFFFFB300),
        closed = Color(0xFF0D3C8C),
        readyAccent = Color(0xFFFFE082),
        load = Color(0xFF37474F),
        rest = Color(0xFF263238),
        paused = Color(0xFF424242),
        onCue = Color.White,
        onOpen = Color.Black,
        estBand = Color(0xFFE040FB),
    )

    // Kept for call sites outside range mode.
    val Closed = Standard.closed
    val Open = Standard.open
    val ReadyAccent = Standard.readyAccent
    val OnCue = Standard.onCue
}

/** The palette range mode and its review sheet draw with; set from Settings. */
val LocalRangePalette = staticCompositionLocalOf { RangeColors.Standard }

private val darkScheme = darkColorScheme(
    primary = Color(0xFF80CBC4),
    secondary = Color(0xFFB0BEC5),
    background = Color(0xFF101314),
    surface = Color(0xFF191E20),
)

private val lightScheme = lightColorScheme(
    primary = Color(0xFF00695C),
    secondary = Color(0xFF455A64),
)

@Composable
fun ProShotTimerTheme(darkTheme: Boolean = true, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme || isSystemInDarkTheme()) darkScheme else lightScheme,
        content = content,
    )
}
