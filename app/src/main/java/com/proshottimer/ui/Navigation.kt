package com.proshottimer.ui

import androidx.lifecycle.Lifecycle
import androidx.navigation.NavController

/**
 * Opens a screen, unless the current one is already on its way out: a quick
 * second tap would open it twice, and closing one of two range screens ends the session.
 */
fun NavController.open(route: String) {
    if (settled) navigate(route)
}

/** Back by one screen. A second tap on the arrow must not close the screen behind it as well. */
fun NavController.back() {
    if (settled) popBackStack()
}

/** Closes the screen at [route] when its work is done, whoever asks first and even while the app is not in front. */
fun NavController.leave(route: String) {
    if (currentDestination?.route == route) popBackStack()
}

private val NavController.settled: Boolean
    get() = currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED
