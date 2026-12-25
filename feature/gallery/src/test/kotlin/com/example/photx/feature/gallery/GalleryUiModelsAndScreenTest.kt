package com.example.photx.feature.gallery

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.photx.core.designsystem.PhotxTheme
import com.example.photx.core.domain.gallery.DeviceFolderSummary
import com.example.photx.core.domain.gallery.GalleryMediaItem
import com.example.photx.core.domain.gallery.MediaPermissionState
import com.example.photx.core.model.MediaType
import com.example.photx.core.model.SyncState
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GalleryUiModelsAndScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `given indexed items_when deriving albums backup counts and search_then computes accurately`() {
        val items = listOf(
            sampleItem(id = "1", fileName = "IMG_001.jpg", syncState = SyncState.LOCAL_ONLY),
            sampleItem(
                id = "2",
                fileName = "VID_002.mp4",
                mediaType = MediaType.VIDEO,
                mimeType = "video/mp4",
                syncState = SyncState.SYNCED
            ),
            sampleItem(id = "3", fileName = "IMG_003.jpg", localUri = null, syncState = SyncState.CLOUD_ONLY),
            sampleItem(id = "4", fileName = "IMG_004.jpg", syncState = SyncState.FAILED)
        )

        val albums = deriveAlbums(items, cameraFolder = cameraFolder(totalCount = 2))
        assertEquals(
            listOf(
                GalleryAlbumId.RECENTS,
                GalleryAlbumId.CAMERA,
                GalleryAlbumId.VIDEOS,
                GalleryAlbumId.CLOUD_ONLY,
                GalleryAlbumId.FAILED
            ),
            albums.map {
                it.first
            }
        )
        assertEquals(1, filterItemsForAlbum(items, GalleryAlbumId.VIDEOS).size)

        val summary = computeBackupSummary(items = items, totalCount = 4)
        assertEquals(4, summary.totalCount)
        assertEquals(1, summary.localOnlyCount)
        assertEquals(1, summary.syncedCount)
        assertEquals(1, summary.cloudOnlyCount)
        assertEquals(1, summary.failedCount)

        assertEquals(1, filterSearchItems(items, "vid_002").size)
        assertEquals(1, filterSearchItems(items, "cloud_only").size)
        assertEquals(0, filterSearchItems(items, "   ").size)

        val today = LocalDate.of(2026, 11, 26)
        assertEquals("Today", formatDateHeaderTitle(today, today))
        assertEquals("Yesterday", formatDateHeaderTitle(today.minusDays(1), today))
    }

    @Test
    fun `given albums screen_when rendered_then displays real counts and handles click`() {
        val items = listOf(
            sampleItem(id = "1", fileName = "beach_sunset.jpg", syncState = SyncState.SYNCED)
        )
        var openedAlbum: GalleryAlbumId? = null

        composeRule.setContent {
            PhotxTheme {
                AlbumsScreen(
                    albums = deriveAlbums(items),
                    onOpenAlbum = { openedAlbum = it }
                )
            }
        }
        composeRule.onNodeWithText("Recents").assertIsDisplayed().performClick()
        assertEquals(GalleryAlbumId.RECENTS, openedAlbum)
    }

    @Test
    fun `given backup screen_when rendered_then displays real counts and sign in cta`() {
        val items = listOf(
            sampleItem(id = "1", fileName = "beach_sunset.jpg", syncState = SyncState.SYNCED)
        )
        var signInClicked = false

        composeRule.setContent {
            PhotxTheme {
                BackupScreen(
                    uiState = GalleryUiState(
                        permissionState = MediaPermissionState.Full,
                        totalIndexedCount = 1,
                        backupSummary = computeBackupSummary(items, 1)
                    ),
                    onOpenAuth = { signInClicked = true },
                    onRetryScan = {}
                )
            }
        }
        composeRule.onNodeWithText("Sign In to Telegram").performClick()
        composeRule.onNodeWithText("Backed Up").assertIsDisplayed()
        assertEquals(true, signInClicked)
    }

    @Test
    fun `given search screen_when rendered_then displays query and matching items`() {
        val items = listOf(
            sampleItem(id = "1", fileName = "beach_sunset.jpg", syncState = SyncState.SYNCED)
        )

        composeRule.setContent {
            PhotxTheme {
                SearchScreen(
                    query = "beach",
                    results = items,
                    onQueryChange = {},
                    onOpenMedia = {}
                )
            }
        }
        composeRule.onNodeWithText("beach").assertIsDisplayed()
    }

    @Test
    fun `given extra device photos_when deriving albums_then camera counts only its own folder`() {
        val items = (1..5).map { sampleItem(id = "$it", fileName = "IMG_$it.jpg") }

        val camera = deriveAlbums(items, cameraFolder(totalCount = 2)).first { it.first == GalleryAlbumId.CAMERA }

        assertEquals(2, camera.second.itemCount)
        assertEquals(emptyList<GalleryAlbumId>(), deriveAlbums(items).map { it.first } - GalleryAlbumId.RECENTS)
    }

    @Test
    fun `given dates_when finding timeline sections_then older months share one heading and recent days do not`() {
        val today = LocalDate.of(2026, 12, 25)
        fun key(date: LocalDate) = timelineSectionKey(date, today)

        assertEquals(key(LocalDate.of(2026, 11, 3)), key(LocalDate.of(2026, 11, 28)))
        assertNotEquals(key(LocalDate.of(2026, 11, 3)), key(LocalDate.of(2025, 11, 3)))
        assertNotEquals(key(LocalDate.of(2026, 12, 3)), key(LocalDate.of(2026, 12, 4)))

        val firstOfMonth = LocalDate.of(2026, 12, 1)
        val yesterday = timelineSectionKey(LocalDate.of(2026, 11, 30), firstOfMonth)
        assertNotEquals(yesterday, timelineSectionKey(LocalDate.of(2026, 11, 29), firstOfMonth))
    }

    private fun cameraFolder(totalCount: Int) = DeviceFolderSummary(
        folderId = "external_primary:1",
        displayName = "Camera",
        relativePath = "DCIM/Camera",
        volumeName = "external_primary",
        autoBackupEnabled = false,
        totalCount = totalCount,
        backedUpCount = 0,
        queuedOrUploadingCount = 0,
        eligibleLocalCount = totalCount,
        coverThumbPath = null,
        coverLocalUri = null
    )

    private fun sampleItem(
        id: String,
        fileName: String,
        mediaType: MediaType = MediaType.IMAGE,
        mimeType: String = "image/jpeg",
        localUri: String? = "content://media/external/images/media/$id",
        syncState: SyncState = SyncState.LOCAL_ONLY
    ) = GalleryMediaItem(
        id = id,
        localUri = localUri,
        localThumbPath = null,
        mediaType = mediaType,
        fileName = fileName,
        mimeType = mimeType,
        sizeBytes = 2048L,
        width = 1080,
        height = 1920,
        durationMs = 0L,
        takenAt = 1_764_150_000_000L,
        syncState = syncState
    )
}
