package com.example.photx.navigation

import android.net.Uri
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.example.photx.core.designsystem.PhotxMotion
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

private const val PARALLAX_DIVISOR = 4
private const val PARALLAX_MIN_ALPHA = 0.85f

internal fun albumDetailRoute(albumId: GalleryAlbumId): String = "album/${albumId.name}"
internal fun folderDetailRoute(folderId: String): String = "folder/${Uri.encode(folderId)}"
internal fun viewerRoute(mediaId: String): String = "viewer/${Uri.encode(mediaId)}"

private val drillDownRoutes = setOf(ROUTE_ALBUM_DETAIL, ROUTE_FOLDER_DETAIL, ROUTE_DEVICE_FOLDERS)

/** True for screens that slide in over the one that opened them, unlike tabs, which cross-fade. */
internal fun NavBackStackEntry.isDrillDown(): Boolean = destination.route in drillDownRoutes

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.iosDrillDownExit(): ExitTransition =
    if (targetState.destination.route == ROUTE_VIEWER) {
        ExitTransition.None
    } else {
        slideOutHorizontally(PhotxMotion.push) { -it / PARALLAX_DIVISOR } +
            fadeOut(PhotxMotion.fade, targetAlpha = PARALLAX_MIN_ALPHA)
    }

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.iosDrillDownPopEnter(): EnterTransition =
    if (initialState.destination.route == ROUTE_VIEWER) {
        EnterTransition.None
    } else {
        slideInHorizontally(PhotxMotion.push) { -it / PARALLAX_DIVISOR } +
            fadeIn(PhotxMotion.fade, initialAlpha = PARALLAX_MIN_ALPHA)
    }

internal fun NavGraphBuilder.photxAlbumAndFolderDetailDestinations(navController: NavHostController) {
    composable(
        route = ROUTE_FOLDER_DETAIL,
        arguments = listOf(navArgument(ARG_FOLDER_ID) { type = NavType.StringType }),
        enterTransition = { slideInHorizontally(PhotxMotion.push) { it } },
        exitTransition = { iosDrillDownExit() },
        popEnterTransition = { iosDrillDownPopEnter() },
        popExitTransition = { slideOutHorizontally(PhotxMotion.push) { it } }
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
        enterTransition = { slideInHorizontally(PhotxMotion.push) { it } },
        exitTransition = { iosDrillDownExit() },
        popEnterTransition = { iosDrillDownPopEnter() },
        popExitTransition = { slideOutHorizontally(PhotxMotion.push) { it } }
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
        enterTransition = { slideInHorizontally(PhotxMotion.push) { it } },
        exitTransition = { slideOutHorizontally(PhotxMotion.push) { -it / PARALLAX_DIVISOR } },
        popEnterTransition = { slideInHorizontally(PhotxMotion.push) { -it / PARALLAX_DIVISOR } },
        popExitTransition = { slideOutHorizontally(PhotxMotion.push) { it } }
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
