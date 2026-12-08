package com.example.photx.navigation

import android.net.Uri
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.unit.IntOffset
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.example.photx.feature.gallery.AlbumDetailRoute
import com.example.photx.feature.gallery.BackupRoute
import com.example.photx.feature.gallery.DeviceFoldersRoute
import com.example.photx.feature.gallery.FolderDetailRoute
import com.example.photx.feature.gallery.GalleryAlbumId
import com.example.photx.feature.gallery.SearchRoute
import com.example.photx.feature.viewer.MediaViewerViewModel

internal const val ROUTE_PHOTOS = "photos"
internal const val ROUTE_ALBUMS = "albums"
internal const val ROUTE_BACKUP = "backup"
internal const val ROUTE_DEVICE_FOLDERS = "device_folders"
internal const val ROUTE_SEARCH = "search"
internal const val ROUTE_AUTH = "auth"
internal const val ARG_ALBUM_ID = "albumId"
internal const val ROUTE_ALBUM_DETAIL = "album/{$ARG_ALBUM_ID}"
internal const val ARG_FOLDER_ID = "folderId"
internal const val ROUTE_FOLDER_DETAIL = "folder/{$ARG_FOLDER_ID}"
internal const val ROUTE_VIEWER = "viewer/{${MediaViewerViewModel.ARG_MEDIA_ID}}"

internal const val TAB_FADE_MS = 180
internal const val VIEWER_TRANSITION_MS = 200
internal const val VIEWER_EXIT_MS = 150
private const val PARALLAX_DIVISOR = 4
private const val PARALLAX_MIN_ALPHA = 0.85f

internal fun albumDetailRoute(albumId: GalleryAlbumId): String = "album/${albumId.name}"
internal fun folderDetailRoute(folderId: String): String = "folder/${Uri.encode(folderId)}"
internal fun viewerRoute(mediaId: String): String = "viewer/${Uri.encode(mediaId)}"

internal val iosPushSpring = spring<IntOffset>(dampingRatio = 0.92f, stiffness = Spring.StiffnessMedium)

private fun AnimatedContentTransitionScope<NavBackStackEntry>.iosDrillDownExit(): ExitTransition =
    if (targetState.destination.route == ROUTE_VIEWER) {
        ExitTransition.None
    } else {
        slideOutHorizontally(iosPushSpring) { -it / PARALLAX_DIVISOR } +
            fadeOut(tween(TAB_FADE_MS), targetAlpha = PARALLAX_MIN_ALPHA)
    }

private fun AnimatedContentTransitionScope<NavBackStackEntry>.iosDrillDownPopEnter(): EnterTransition =
    if (initialState.destination.route == ROUTE_VIEWER) {
        EnterTransition.None
    } else {
        slideInHorizontally(iosPushSpring) { -it / PARALLAX_DIVISOR } +
            fadeIn(tween(TAB_FADE_MS), initialAlpha = PARALLAX_MIN_ALPHA)
    }

internal fun NavGraphBuilder.photxAlbumAndFolderDetailDestinations(navController: NavHostController) {
    composable(
        route = ROUTE_FOLDER_DETAIL,
        arguments = listOf(navArgument(ARG_FOLDER_ID) { type = NavType.StringType }),
        enterTransition = { slideInHorizontally(iosPushSpring) { it } },
        exitTransition = { iosDrillDownExit() },
        popEnterTransition = { iosDrillDownPopEnter() },
        popExitTransition = { slideOutHorizontally(iosPushSpring) { it } }
    ) { entry ->
        val folderId = Uri.decode(entry.arguments?.getString(ARG_FOLDER_ID).orEmpty())
        FolderDetailRoute(
            folderId = folderId,
            onBack = { navController.popBackStack() },
            onOpenMedia = { mediaId -> navController.navigate(viewerRoute(mediaId)) }
        )
    }
    composable(
        route = ROUTE_ALBUM_DETAIL,
        arguments = listOf(navArgument(ARG_ALBUM_ID) { type = NavType.StringType }),
        enterTransition = { slideInHorizontally(iosPushSpring) { it } },
        exitTransition = { iosDrillDownExit() },
        popEnterTransition = { iosDrillDownPopEnter() },
        popExitTransition = { slideOutHorizontally(iosPushSpring) { it } }
    ) { entry ->
        val rawAlbumId = entry.arguments?.getString(ARG_ALBUM_ID)
        val albumId = GalleryAlbumId.entries.firstOrNull { it.name == rawAlbumId } ?: GalleryAlbumId.RECENTS
        AlbumDetailRoute(
            albumId = albumId,
            onBack = { navController.popBackStack() },
            onOpenMedia = { mediaId -> navController.navigate(viewerRoute(mediaId)) }
        )
    }
}

internal fun NavGraphBuilder.photxBackupAndSearchDestinations(navController: NavHostController) {
    composable(ROUTE_BACKUP) {
        BackupRoute(
            onOpenAuth = { navController.navigate(ROUTE_AUTH) },
            onRetryScan = {
                navController.navigate(ROUTE_PHOTOS) {
                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            },
            onOpenDeviceFolders = { navController.navigate(ROUTE_DEVICE_FOLDERS) }
        )
    }
    composable(
        route = ROUTE_DEVICE_FOLDERS,
        enterTransition = { slideInHorizontally(iosPushSpring) { it } },
        exitTransition = { slideOutHorizontally(iosPushSpring) { -it / PARALLAX_DIVISOR } },
        popEnterTransition = { slideInHorizontally(iosPushSpring) { -it / PARALLAX_DIVISOR } },
        popExitTransition = { slideOutHorizontally(iosPushSpring) { it } }
    ) {
        DeviceFoldersRoute(
            onBack = { navController.popBackStack() },
            onOpenFolder = { folderId -> navController.navigate(folderDetailRoute(folderId)) }
        )
    }
    composable(ROUTE_SEARCH) {
        SearchRoute(onOpenMedia = { mediaId -> navController.navigate(viewerRoute(mediaId)) })
    }
}
