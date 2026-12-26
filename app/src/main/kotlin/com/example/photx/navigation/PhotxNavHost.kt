package com.example.photx.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.photx.core.designsystem.PhotxMotion
import com.example.photx.core.ui.LocalPhotxMediaOrigins
import com.example.photx.core.ui.PhotxBackdropState
import com.example.photx.core.ui.PhotxDockDestination
import com.example.photx.core.ui.PhotxMediaOrigins
import com.example.photx.core.ui.PhotxNavigationDock
import com.example.photx.core.ui.photxBackdropSource
import com.example.photx.core.ui.rememberPhotxBackdropState
import com.example.photx.feature.auth.AuthRoute
import com.example.photx.feature.gallery.AlbumsRoute
import com.example.photx.feature.gallery.PhotosRoute
import com.example.photx.feature.viewer.MediaViewerRoute
import com.example.photx.feature.viewer.MediaViewerViewModel

/**
 * Root navigation graph connecting Telegram auth, the 4 floating-dock destinations,
 * album/folder detail browsing, and the full-screen media viewer with smooth GPU transitions.
 */
@Composable
public fun PhotxAppShell(isDarkTheme: Boolean, onToggleTheme: () -> Unit, modifier: Modifier = Modifier) {
    val overlayNavigator = remember { OverlayNavigator() }
    val navController = rememberNavController(overlayNavigator)
    val mediaOrigins = remember { PhotxMediaOrigins() }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val isViewerOpen = backStackEntry?.destination?.route == ROUTE_VIEWER
    // The viewer opens on top, so the screen below it, and its dock, stay as they were.
    val currentRoute = (if (isViewerOpen) navController.previousBackStackEntry else backStackEntry)?.destination?.route
    val currentDockDestination = currentRoute.toDockDestinationOrNull()

    // Remembers the last tab, so the dock still has something to show while it slides away.
    var lastDockDestination by remember { mutableStateOf(PhotxDockDestination.PHOTOS) }
    LaunchedEffect(currentDockDestination) {
        currentDockDestination?.let { lastDockDestination = it }
    }
    val backdrop = rememberPhotxBackdropState()

    CompositionLocalProvider(LocalPhotxMediaOrigins provides mediaOrigins) {
        Box(modifier = modifier.fillMaxSize()) {
            // Screen readers should only find the viewer while it covers everything else.
            Box(modifier = if (isViewerOpen) Modifier.clearAndSetSemantics {} else Modifier) {
                Box(modifier = Modifier.photxBackdropSource(backdrop, enabled = currentDockDestination != null)) {
                    PhotxNavGraph(
                        navController = navController,
                        isDarkTheme = isDarkTheme,
                        onToggleTheme = onToggleTheme
                    )
                }
                PhotxDockHost(
                    isVisible = currentDockDestination != null,
                    selectedDestination = currentDockDestination ?: lastDockDestination,
                    onSelectDestination = { destination ->
                        val targetRoute = destination.toRoute()
                        if (targetRoute != currentRoute) navController.navigateToTab(targetRoute)
                    },
                    backdrop = backdrop,
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            }
            OverlayHost(overlayNavigator)
        }
    }
}

private fun NavHostController.navigateToTab(route: String) {
    navigate(route) {
        popUpTo(ROUTE_PHOTOS) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
private fun PhotxDockHost(
    isVisible: Boolean,
    selectedDestination: PhotxDockDestination,
    onSelectDestination: (PhotxDockDestination) -> Unit,
    backdrop: PhotxBackdropState,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = isVisible,
        enter = slideInVertically(PhotxMotion.push) { it } + fadeIn(PhotxMotion.fade),
        exit = slideOutVertically(PhotxMotion.push) { it } + fadeOut(PhotxMotion.fade),
        modifier = modifier
    ) {
        PhotxNavigationDock(
            selectedDestination = selectedDestination,
            onSelectDestination = onSelectDestination,
            backdrop = backdrop
        )
    }
}

@Composable
private fun PhotxNavGraph(navController: NavHostController, isDarkTheme: Boolean, onToggleTheme: () -> Unit) {
    NavHost(
        navController = navController,
        startDestination = ROUTE_AUTH,
        modifier = Modifier.fillMaxSize(),
        enterTransition = { fadeIn(PhotxMotion.fade) },
        exitTransition = {
            when {
                targetState.isDrillDown() -> iosDrillDownExit()
                else -> fadeOut(PhotxMotion.fade)
            }
        },
        popEnterTransition = {
            when {
                initialState.isDrillDown() -> iosDrillDownPopEnter()
                else -> fadeIn(PhotxMotion.fade)
            }
        },
        popExitTransition = { fadeOut(PhotxMotion.fade) }
    ) {
        photxAuthAndViewerDestinations(navController)
        photxGalleryDestinations(navController, isDarkTheme, onToggleTheme)
    }
}

private fun NavGraphBuilder.photxAuthAndViewerDestinations(navController: NavHostController) {
    val enterPhotosClearingAuth: () -> Unit = {
        navController.navigate(ROUTE_PHOTOS) {
            popUpTo(ROUTE_AUTH) { inclusive = true }
            launchSingleTop = true
        }
    }
    composable(ROUTE_AUTH) {
        AuthRoute(onAuthenticated = enterPhotosClearingAuth, onBrowseOffline = enterPhotosClearingAuth)
    }
    overlay(
        route = ROUTE_VIEWER,
        arguments = listOf(navArgument(MediaViewerViewModel.ARG_MEDIA_ID) { type = NavType.StringType })
    ) { entry ->
        MediaViewerRoute(
            initialMediaId = entry.arguments?.getString(MediaViewerViewModel.ARG_MEDIA_ID).orEmpty(),
            onBack = { navController.popBackStack(ROUTE_VIEWER, inclusive = true) }
        )
    }
}

private fun NavGraphBuilder.photxGalleryDestinations(
    navController: NavHostController,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit
) {
    composable(ROUTE_PHOTOS) {
        PhotosRoute(
            isDarkTheme = isDarkTheme,
            onToggleTheme = onToggleTheme,
            onOpenAuth = { navController.navigate(ROUTE_AUTH) },
            onOpenMedia = { mediaId -> navController.navigate(viewerRoute(mediaId)) }
        )
    }
    composable(ROUTE_ALBUMS) {
        AlbumsRoute(
            onOpenAlbum = { albumId -> navController.navigate(albumDetailRoute(albumId)) },
            onOpenFolder = { folderId -> navController.navigate(folderDetailRoute(folderId)) }
        )
    }
    photxAlbumAndFolderDetailDestinations(navController)
    photxBackupAndSearchDestinations(navController)
}

private fun String?.toDockDestinationOrNull(): PhotxDockDestination? = when (this) {
    ROUTE_PHOTOS -> PhotxDockDestination.PHOTOS
    ROUTE_ALBUMS -> PhotxDockDestination.ALBUMS
    ROUTE_BACKUP -> PhotxDockDestination.BACKUP
    ROUTE_SEARCH -> PhotxDockDestination.SEARCH
    else -> null
}

private fun PhotxDockDestination.toRoute(): String = when (this) {
    PhotxDockDestination.PHOTOS -> ROUTE_PHOTOS
    PhotxDockDestination.ALBUMS -> ROUTE_ALBUMS
    PhotxDockDestination.BACKUP -> ROUTE_BACKUP
    PhotxDockDestination.SEARCH -> ROUTE_SEARCH
}
