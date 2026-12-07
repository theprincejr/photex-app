package com.example.photx.navigation

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.photx.core.ui.LocalPhotxAnimatedVisibilityScope
import com.example.photx.core.ui.LocalPhotxSharedTransitionScope
import com.example.photx.core.ui.PhotxDockDestination
import com.example.photx.core.ui.PhotxNavigationDock
import com.example.photx.feature.auth.AuthRoute
import com.example.photx.feature.gallery.AlbumDetailRoute
import com.example.photx.feature.gallery.AlbumsRoute
import com.example.photx.feature.gallery.BackupRoute
import com.example.photx.feature.gallery.DeviceFoldersRoute
import com.example.photx.feature.gallery.GalleryAlbumId
import com.example.photx.feature.gallery.PhotosRoute
import com.example.photx.feature.gallery.SearchRoute
import com.example.photx.feature.viewer.MediaViewerRoute
import com.example.photx.feature.viewer.MediaViewerViewModel

private const val ROUTE_AUTH = "auth"
private const val ROUTE_PHOTOS = "photos"
private const val ROUTE_ALBUMS = "albums"
private const val ROUTE_BACKUP = "backup"
private const val ROUTE_DEVICE_FOLDERS = "device_folders"
private const val ROUTE_SEARCH = "search"
private const val ARG_ALBUM_ID = "albumId"
private const val ROUTE_ALBUM_DETAIL = "album/{$ARG_ALBUM_ID}"
private const val ROUTE_VIEWER = "viewer/{${MediaViewerViewModel.ARG_MEDIA_ID}}"

private const val TAB_FADE_MS = 200
private const val VIEWER_FADE_MS = 220
private const val PARALLAX_DIVISOR = 4
private const val PARALLAX_MIN_ALPHA = 0.85f

private fun albumDetailRoute(albumId: GalleryAlbumId): String = "album/${albumId.name}"
private fun viewerRoute(mediaId: String): String = "viewer/${Uri.encode(mediaId)}"

private val iosPushSpring = spring<IntOffset>(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow)

/**
 * Root navigation graph connecting Telegram auth, the 4 floating-dock destinations,
 * album detail browsing, and the full-screen media viewer with iOS Photos-style transitions.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
public fun PhotxAppShell(isDarkTheme: Boolean, onToggleTheme: () -> Unit, modifier: Modifier = Modifier) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val currentDockDestination = currentRoute.toDockDestinationOrNull()

    Box(modifier = modifier.fillMaxSize()) {
        SharedTransitionLayout {
            PhotxNavGraph(
                navController = navController,
                sharedTransitionScope = this,
                isDarkTheme = isDarkTheme,
                onToggleTheme = onToggleTheme
            )
        }
        AnimatedVisibility(
            visible = currentDockDestination != null,
            enter = slideInVertically(animationSpec = iosPushSpring) { it } + fadeIn(tween(TAB_FADE_MS)),
            exit = slideOutVertically(animationSpec = iosPushSpring) { it } + fadeOut(tween(TAB_FADE_MS)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            currentDockDestination?.let { selected ->
                PhotxNavigationDock(
                    selectedDestination = selected,
                    onSelectDestination = { destination ->
                        val targetRoute = destination.toRoute()
                        if (targetRoute != currentRoute) {
                            navController.navigate(targetRoute) {
                                popUpTo(ROUTE_PHOTOS) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun PhotxNavGraph(
    navController: NavHostController,
    sharedTransitionScope: SharedTransitionScope,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit
) {
    NavHost(
        navController = navController,
        startDestination = ROUTE_AUTH,
        modifier = Modifier.fillMaxSize(),
        enterTransition = { fadeIn(tween(TAB_FADE_MS)) },
        exitTransition = { fadeOut(tween(TAB_FADE_MS)) },
        popEnterTransition = { fadeIn(tween(TAB_FADE_MS)) },
        popExitTransition = { fadeOut(tween(TAB_FADE_MS)) }
    ) {
        photxAuthAndViewerDestinations(navController, sharedTransitionScope)
        photxGalleryDestinations(navController, sharedTransitionScope, isDarkTheme, onToggleTheme)
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
private fun NavGraphBuilder.photxAuthAndViewerDestinations(
    navController: NavHostController,
    sharedTransitionScope: SharedTransitionScope
) {
    val enterPhotosClearingAuth: () -> Unit = {
        navController.navigate(ROUTE_PHOTOS) {
            popUpTo(ROUTE_AUTH) { inclusive = true }
            launchSingleTop = true
        }
    }
    composable(ROUTE_AUTH) {
        AuthRoute(onAuthenticated = enterPhotosClearingAuth, onBrowseOffline = enterPhotosClearingAuth)
    }
    composable(
        route = ROUTE_VIEWER,
        arguments = listOf(navArgument(MediaViewerViewModel.ARG_MEDIA_ID) { type = NavType.StringType }),
        enterTransition = { fadeIn(tween(VIEWER_FADE_MS)) },
        exitTransition = { fadeOut(tween(VIEWER_FADE_MS)) },
        popEnterTransition = { fadeIn(tween(VIEWER_FADE_MS)) },
        popExitTransition = { fadeOut(tween(VIEWER_FADE_MS)) }
    ) {
        CompositionLocalProvider(
            LocalPhotxSharedTransitionScope provides sharedTransitionScope,
            LocalPhotxAnimatedVisibilityScope provides this
        ) { MediaViewerRoute(onBack = { navController.popBackStack() }) }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
private fun NavGraphBuilder.photxGalleryDestinations(
    navController: NavHostController,
    sharedTransitionScope: SharedTransitionScope,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit
) {
    composable(ROUTE_PHOTOS) {
        CompositionLocalProvider(
            LocalPhotxSharedTransitionScope provides sharedTransitionScope,
            LocalPhotxAnimatedVisibilityScope provides this
        ) {
            PhotosRoute(
                isDarkTheme = isDarkTheme,
                onToggleTheme = onToggleTheme,
                onOpenAuth = { navController.navigate(ROUTE_AUTH) },
                onOpenMedia = { mediaId -> navController.navigate(viewerRoute(mediaId)) }
            )
        }
    }
    composable(ROUTE_ALBUMS) {
        AlbumsRoute(onOpenAlbum = { albumId -> navController.navigate(albumDetailRoute(albumId)) })
    }
    composable(
        route = ROUTE_ALBUM_DETAIL,
        arguments = listOf(navArgument(ARG_ALBUM_ID) { type = NavType.StringType }),
        enterTransition = { slideInHorizontally(iosPushSpring) { it } },
        exitTransition = {
            slideOutHorizontally(iosPushSpring) { -it / PARALLAX_DIVISOR } +
                fadeOut(tween(TAB_FADE_MS), targetAlpha = PARALLAX_MIN_ALPHA)
        },
        popEnterTransition = {
            slideInHorizontally(iosPushSpring) { -it / PARALLAX_DIVISOR } +
                fadeIn(tween(TAB_FADE_MS), initialAlpha = PARALLAX_MIN_ALPHA)
        },
        popExitTransition = { slideOutHorizontally(iosPushSpring) { it } }
    ) { entry ->
        val rawAlbumId = entry.arguments?.getString(ARG_ALBUM_ID)
        val albumId = GalleryAlbumId.entries.firstOrNull { it.name == rawAlbumId } ?: GalleryAlbumId.RECENTS
        CompositionLocalProvider(
            LocalPhotxSharedTransitionScope provides sharedTransitionScope,
            LocalPhotxAnimatedVisibilityScope provides this
        ) {
            AlbumDetailRoute(
                albumId = albumId,
                onBack = { navController.popBackStack() },
                onOpenMedia = { mediaId -> navController.navigate(viewerRoute(mediaId)) }
            )
        }
    }
    photxBackupAndSearchDestinations(navController, sharedTransitionScope)
}

@OptIn(ExperimentalSharedTransitionApi::class)
private fun NavGraphBuilder.photxBackupAndSearchDestinations(
    navController: NavHostController,
    sharedTransitionScope: SharedTransitionScope
) {
    composable(ROUTE_BACKUP) {
        BackupRoute(
            onOpenAuth = { navController.navigate(ROUTE_AUTH) },
            onRetryScan = { navController.navigateToPhotos() },
            onOpenDeviceFolders = { navController.navigate(ROUTE_DEVICE_FOLDERS) }
        )
    }
    composable(
        route = ROUTE_DEVICE_FOLDERS,
        enterTransition = { slideInHorizontally(iosPushSpring) { it } },
        exitTransition = { slideOutHorizontally(iosPushSpring) { -it / PARALLAX_DIVISOR } },
        popEnterTransition = { slideInHorizontally(iosPushSpring) { -it / PARALLAX_DIVISOR } },
        popExitTransition = { slideOutHorizontally(iosPushSpring) { it } }
    ) { DeviceFoldersRoute(onBack = { navController.popBackStack() }) }
    composable(ROUTE_SEARCH) {
        CompositionLocalProvider(
            LocalPhotxSharedTransitionScope provides sharedTransitionScope,
            LocalPhotxAnimatedVisibilityScope provides this
        ) { SearchRoute(onOpenMedia = { mediaId -> navController.navigate(viewerRoute(mediaId)) }) }
    }
}

private fun androidx.navigation.NavHostController.navigateToPhotos() {
    navigate(ROUTE_PHOTOS) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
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
