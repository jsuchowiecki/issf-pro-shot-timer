package com.proshottimer.ui

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.proshottimer.App
import com.proshottimer.AppContainer
import com.proshottimer.ui.home.HomeScreen
import com.proshottimer.ui.programs.ProgramBuilderScreen
import com.proshottimer.ui.programs.ProgramsScreen
import com.proshottimer.ui.progress.ProgressScreen
import com.proshottimer.ui.progress.SessionDetailScreen
import com.proshottimer.ui.range.RangeScreen
import com.proshottimer.ui.scope.ScopePickerScreen
import com.proshottimer.ui.settings.SettingsScreen
import com.proshottimer.ui.theme.ProShotTimerTheme

/** Nav routes. The scope code is the ScopeParam encoding (tilde-separated). */
object Routes {
    const val HOME = "home"
    const val SCOPE = "scope/{event}"
    const val RANGE = "range/{scopeCode}"
    const val PROGRAMS = "programs"
    const val PROGRAM_BUILDER = "programBuilder"
    const val PROGRESS = "progress"
    const val SESSION_DETAIL = "session/{sessionId}"
    const val SETTINGS = "settings"

    fun scope(event: String) = "scope/$event"
    fun range(scopeCode: String) = "range/$scopeCode"
    fun sessionDetail(id: Long) = "session/$id"
}

// AppCompatActivity, not ComponentActivity: AppCompatDelegate.setApplicationLocales
// is a silent no-op until an AppCompatActivity has attached (it never learns the
// app context otherwise), so in-app language switching depends on this.
class MainActivity : AppCompatActivity() {

    private val container: AppContainer get() = (application as App).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ProShotTimerTheme {
                // Root Surface establishes LocalContentColor (onBackground) for
                // every screen; without it M3 Text defaults to black-on-black.
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppNav()
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // Backgrounded mid-session: abort an open window loudly, pause otherwise.
        // Never silently keep timing a window nobody can see (spec 17).
        if (!isChangingConfigurations) container.sessionManager.onAppBackgrounded()
    }
}

@Composable
fun appContainer(): AppContainer =
    (LocalContext.current.applicationContext as App).container

private const val TRANSITION_MS = 140

@Composable
private fun AppNav(nav: NavHostController = rememberNavController()) {
    NavHost(
        navController = nav,
        startDestination = Routes.HOME,
        // The library's own cross-fade takes 0.7 s, during which the next screen takes no taps.
        enterTransition = { fadeIn(tween(TRANSITION_MS)) },
        exitTransition = { fadeOut(tween(TRANSITION_MS)) },
    ) {
        composable(Routes.HOME) { HomeScreen(nav) }
        composable(Routes.SCOPE) { entry ->
            ScopePickerScreen(nav, entry.arguments?.getString("event").orEmpty())
        }
        composable(Routes.RANGE) { entry ->
            RangeScreen(nav, entry.arguments?.getString("scopeCode").orEmpty())
        }
        composable(Routes.PROGRAMS) { ProgramsScreen(nav) }
        composable(Routes.PROGRAM_BUILDER) { ProgramBuilderScreen(nav) }
        composable(Routes.PROGRESS) { ProgressScreen(nav) }
        composable(Routes.SESSION_DETAIL) { entry ->
            SessionDetailScreen(nav, entry.arguments?.getString("sessionId")?.toLongOrNull() ?: 0L)
        }
        composable(Routes.SETTINGS) { SettingsScreen(nav) }
    }

    // A screen left in the middle of its opening animation can linger unseen, and its session with it.
    // Whatever becomes of the screen, no session outlives the range destination.
    val manager = appContainer().sessionManager
    DisposableEffect(nav) {
        val stopOutsideRange = NavController.OnDestinationChangedListener { _, destination, _ ->
            if (destination.route != Routes.RANGE) manager.stop()
        }
        nav.addOnDestinationChangedListener(stopOutsideRange)
        onDispose { nav.removeOnDestinationChangedListener(stopOutsideRange) }
    }
}
