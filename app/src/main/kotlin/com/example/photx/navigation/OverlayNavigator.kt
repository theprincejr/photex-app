package com.example.photx.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.navigation.FloatingWindow
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavOptions
import androidx.navigation.Navigator
import androidx.navigation.compose.LocalOwnersProvider
import androidx.navigation.get
import kotlinx.coroutines.flow.StateFlow

/**
 * Shows destinations on top of the current screen, which stays alive underneath. An ordinary
 * destination would throw the photo grid away and have to rebuild it on the way back.
 */
@Navigator.Name(OverlayNavigator.NAME)
internal class OverlayNavigator : Navigator<OverlayNavigator.Destination>() {
    val backStack: StateFlow<List<NavBackStackEntry>> get() = state.backStack

    override fun createDestination(): Destination = Destination(this) {}

    override fun navigate(entries: List<NavBackStackEntry>, navOptions: NavOptions?, navigatorExtras: Extras?) {
        entries.forEach { state.push(it) }
    }

    override fun popBackStack(popUpTo: NavBackStackEntry, savedState: Boolean) {
        state.pop(popUpTo, savedState)
    }

    /** Being a [FloatingWindow] is what keeps the screen underneath started. */
    class Destination(navigator: OverlayNavigator, val content: @Composable (NavBackStackEntry) -> Unit) :
        NavDestination(navigator),
        FloatingWindow

    companion object {
        const val NAME = "overlay"
    }
}

/** Declares a destination drawn by [OverlayHost]. It animates itself in, and out before popping. */
internal fun NavGraphBuilder.overlay(
    route: String,
    arguments: List<NamedNavArgument>,
    content: @Composable (NavBackStackEntry) -> Unit
) {
    val destination = OverlayNavigator.Destination(provider[OverlayNavigator::class], content)
    destination.route = route
    arguments.forEach { destination.addArgument(it.name, it.argument) }
    addDestination(destination)
}

@Composable
internal fun OverlayHost(navigator: OverlayNavigator) {
    val stateHolder = rememberSaveableStateHolder()
    val entries by navigator.backStack.collectAsState()
    entries.forEach { entry ->
        key(entry.id) {
            entry.LocalOwnersProvider(stateHolder) {
                (entry.destination as OverlayNavigator.Destination).content(entry)
            }
        }
    }
}
