package com.proshottimer.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Dark by default: dim indoor ranges, night-vision preservation. The range-mode
 * cue colors below are NOT theme colors - they are fixed, maximum-contrast
 * signal colors mirroring EST lights and must look identical in both themes.
 */
object RangeColors {
    val Closed = Color(0xFFB3001B)   // red: wait / window closed
    val Open = Color(0xFF00C853)     // green: window open - fire
    val ReadyAccent = Color(0xFFFFC400) // amber accents on the red READY screen
    val Load = Color(0xFF1A237E)     // indigo: loading phase
    val Rest = Color(0xFF263238)     // blue-grey: inter-series rest
    val Paused = Color(0xFF424242)
    val OnCue = Color.White
}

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
