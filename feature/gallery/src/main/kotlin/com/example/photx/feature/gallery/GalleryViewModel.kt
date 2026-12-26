package com.example.photx.feature.gallery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.insertSeparators
import androidx.paging.map
import com.example.photx.core.common.Outcome
import com.example.photx.core.data.GalleryPagingRepository
import com.example.photx.core.domain.auth.AuthRepository
import com.example.photx.core.domain.auth.AuthState
import com.example.photx.core.domain.backup.BackupPreferencesRepository
import com.example.photx.core.domain.backup.BackupScheduler
import com.example.photx.core.domain.gallery.ActiveUploadRegistry
import com.example.photx.core.domain.gallery.DeviceFolderSummary
import com.example.photx.core.domain.gallery.GalleryMediaItem
import com.example.photx.core.domain.gallery.GalleryRepository
import com.example.photx.core.domain.gallery.ObserveGalleryTimelineUseCase
import com.example.photx.core.domain.gallery.RefreshLocalMediaUseCase
import com.example.photx.core.model.SyncState
import com.example.photx.core.ui.PhotxAlbumCardUiModel
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val RECENT_WINDOW_LIMIT = 500
private const val STOP_TIMEOUT_MS = 5_000L

/**
 * Coordinates offline-first Room Paging 3 timeline, MediaStore reconciliation, permissions,
 * album grouping, Room backup counts, and local search.
 */
@HiltViewModel
@Suppress("TooManyFunctions")
public class GalleryViewModel @Inject constructor(
    private val galleryRepository: GalleryRepository,
    pagingRepository: GalleryPagingRepository,
    observeTimelineUseCase: ObserveGalleryTimelineUseCase,
    private val refreshLocalMediaUseCase: RefreshLocalMediaUseCase,
    private val backupScheduler: BackupScheduler,
    activeUploadRegistry: ActiveUploadRegistry,
    authRepository: AuthRepository,
    private val backupPreferencesRepository: BackupPreferencesRepository
) : ViewModel() {
    private val localState = MutableStateFlow(
        LocalMutableState(permissionState = galleryRepository.evaluatePermissionState())
    )

    public val pagedTimeline: Flow<PagingData<GalleryTimelineUiModel>> =
        pagingRepository.observePagedTimeline()
            .map { pagingData ->
                val today = LocalDate.now()
                pagingData
                    .map { item -> GalleryTimelineUiModel.MediaItem(item = item, tile = item.toTileUiModel()) }
                    .insertSeparators { before, after ->
                        val afterItem = after ?: return@insertSeparators null
                        val afterDate = formatDateSectionKey(afterItem.item.takenAt)
                        val sectionKey = timelineSectionKey(afterDate, today)
                        val previousKey = before?.let {
                            timelineSectionKey(formatDateSectionKey(it.item.takenAt), today)
                        }
                        if (previousKey != sectionKey) {
                            GalleryTimelineUiModel.DateHeader(
                                dateKey = sectionKey,
                                title = formatDateHeaderTitle(date = afterDate, today = today)
                            )
                        } else {
                            null
                        }
                    }
            }
            .cachedIn(viewModelScope)

    public val recentItems: StateFlow<List<GalleryMediaItem>> =
        observeTimelineUseCase(limit = RECENT_WINDOW_LIMIT)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    public val deviceFolders: StateFlow<List<DeviceFolderSummary>> =
        galleryRepository.observeDeviceFolders()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    public val albums: StateFlow<List<Pair<GalleryAlbumId, PhotxAlbumCardUiModel>>> =
        combine(recentItems, deviceFolders) { items, folders ->
            deriveAlbums(items, cameraFolder = resolveFolderForAlbum(GalleryAlbumId.CAMERA, folders))
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    public val searchResults: StateFlow<List<GalleryMediaItem>> =
        combine(recentItems, localState) { items, state ->
            filterSearchItems(items, state.searchQuery)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    public fun observeFolderMedia(folderId: String): Flow<List<GalleryMediaItem>> =
        galleryRepository.observeFolderMedia(folderId)

    @OptIn(ExperimentalCoroutinesApi::class)
    public fun observeAlbumMedia(albumId: GalleryAlbumId): Flow<List<GalleryMediaItem>> =
        if (albumId == GalleryAlbumId.CAMERA) {
            deviceFolders
                .map { resolveFolderForAlbum(albumId, it)?.folderId }
                .distinctUntilChanged()
                .flatMapLatest { id -> id?.let(::observeFolderMedia) ?: flowOf(emptyList()) }
        } else {
            recentItems.map { filterItemsForAlbum(it, albumId) }
        }

    public val uiState: StateFlow<GalleryUiState> = combine(
        localState,
        observeTimelineUseCase.observeTotalCount(),
        galleryRepository.observeBackupStatusCounts(),
        combine(activeUploadRegistry.observeExecutionState(), galleryRepository.observeFreeUpSpaceSummary(), ::Pair),
        combine(authRepository.authState, backupPreferencesRepository.observePreferences(), ::Pair)
    ) { local, totalCount, backupCounts, (executionState, freeUpSummary), (authState, backupPrefs) ->
        val accountLabel = (authState as? AuthState.Authenticated)
            ?.accountDisplayLabel
            ?.takeIf { it.isNotBlank() }
            ?: if (authState is AuthState.Authenticated) "Connected" else null
        GalleryUiState(
            permissionState = local.permissionState,
            isRefreshing = local.isRefreshing,
            refreshErrorMessage = local.refreshErrorMessage,
            totalIndexedCount = totalCount,
            selectedIds = local.selectedIds,
            isSelectionMode = local.isSelectionMode,
            searchQuery = local.searchQuery,
            accountLabel = accountLabel,
            backupSummary = backupCounts.toUiState(),
            backupExecutionState = executionState,
            backupPreferences = backupPrefs,
            freeUpSummary = freeUpSummary,
            isPreparingFreeUp = local.isPreparingFreeUp,
            freeUpProgress = local.freeUpProgress,
            backupFeedbackMessage = local.backupFeedbackMessage,
            backupErrorMessage = local.backupErrorMessage,
            pendingDeleteUris = local.pendingDeleteUris
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = GalleryUiState(permissionState = galleryRepository.evaluatePermissionState())
    )

    init {
        refreshPermissionsAndMedia()
    }

    public fun refreshPermissionsAndMedia() {
        val currentPermission = galleryRepository.evaluatePermissionState()
        localState.update { it.copy(permissionState = currentPermission) }
        if (!currentPermission.canScanDeviceMedia || localState.value.isRefreshing) {
            return
        }
        viewModelScope.launch {
            localState.update { it.copy(isRefreshing = true, refreshErrorMessage = null) }
            when (val result = refreshLocalMediaUseCase()) {
                is Outcome.Success -> localState.update { it.copy(isRefreshing = false, refreshErrorMessage = null) }

                is Outcome.Failure -> localState.update {
                    it.copy(isRefreshing = false, refreshErrorMessage = result.error.message)
                }
            }
        }
    }

    public fun toggleSelection(itemId: String) {
        localState.update { state ->
            val updated = if (itemId in state.selectedIds) {
                state.selectedIds - itemId
            } else {
                state.selectedIds + itemId
            }
            state.copy(selectedIds = updated, isSelectionMode = updated.isNotEmpty())
        }
    }

    public fun enterSelectionMode() {
        localState.update { it.copy(isSelectionMode = true) }
    }

    public fun selectAllVisible() {
        val visibleIds = recentItems.value.mapTo(LinkedHashSet()) { it.id }
        localState.update { it.copy(selectedIds = visibleIds, isSelectionMode = true) }
    }

    public fun clearSelection() {
        localState.update { it.copy(selectedIds = emptySet(), isSelectionMode = false) }
    }

    public fun updateSearchQuery(query: String) {
        localState.update { it.copy(searchQuery = query) }
    }

    public fun clearBackupMessages() {
        localState.update { it.copy(backupFeedbackMessage = null, backupErrorMessage = null) }
    }

    public fun ensureCloudThumbnail(itemId: String) {
        viewModelScope.launch {
            galleryRepository.ensureCloudThumbnail(itemId)
        }
    }

    public fun discoverCloudMedia() {
        viewModelScope.launch {
            when (val result = galleryRepository.discoverCloudOnlyMedia()) {
                is Outcome.Success -> {
                    val s = result.value
                    val matchedTotal = s.matchedExistingCount + s.matchedLocalPromotedCount
                    val message = buildString {
                        append("Cloud sync: ${s.discoveredCount} PhotX backup(s)")
                        append(" · $matchedTotal matched")
                        if (s.matchedLocalPromotedCount > 0) {
                            append(" (${s.matchedLocalPromotedCount} local marked backed up)")
                        }
                        if (s.duplicateCloudSkippedCount > 0) {
                            append(" · ${s.duplicateCloudSkippedCount} duplicate skipped")
                        }
                        append(" · ${s.insertedCloudOnlyCount} new cloud-only")
                        if (s.ignoredNonPhotxCount > 0) {
                            append(" · ${s.ignoredNonPhotxCount} ignored")
                        }
                        append(".")
                    }
                    localState.update { it.copy(backupErrorMessage = null, backupFeedbackMessage = message) }
                }

                is Outcome.Failure -> localState.update {
                    it.copy(backupFeedbackMessage = null, backupErrorMessage = result.error.message)
                }
            }
        }
    }

    public fun requestVerifiedLocalDeletion() {
        val currentIds = localState.value.selectedIds
        if (currentIds.isEmpty()) {
            localState.update {
                it.copy(backupErrorMessage = "Select at least one backed-up item to remove its local copy.")
            }
            return
        }
        viewModelScope.launch {
            val recentById = recentItems.value.associateBy { it.id }
            val verifiedUris = mutableListOf<String>()
            var firstFailure: String? = null
            currentIds.forEach { id ->
                val item = recentById[id] ?: galleryRepository.getMediaById(id)
                val uri = item?.localUri
                if (uri != null) {
                    when (val verified = galleryRepository.verifyRemoteBackupForDeletion(id)) {
                        is Outcome.Success -> verifiedUris.add(uri)
                        is Outcome.Failure -> if (firstFailure == null) firstFailure = verified.error.message
                    }
                }
            }
            if (verifiedUris.isEmpty()) {
                localState.update {
                    it.copy(
                        backupFeedbackMessage = null,
                        backupErrorMessage =
                            firstFailure ?: "Selected items are not verified in Telegram Saved Messages."
                    )
                }
            } else {
                localState.update { it.copy(pendingDeleteUris = verifiedUris, backupErrorMessage = null) }
            }
        }
    }

    public fun onLocalDeletionResult(confirmed: Boolean) {
        val removedUris = localState.value.pendingDeleteUris
        localState.update {
            it.copy(
                pendingDeleteUris = emptyList(),
                selectedIds = if (confirmed) emptySet() else it.selectedIds,
                isSelectionMode = if (confirmed) false else it.isSelectionMode,
                backupFeedbackMessage = null
            )
        }
        if (!confirmed) return
        viewModelScope.launch {
            val freedCount = galleryRepository.completeFreeUpForUris(removedUris)
            localState.update {
                it.copy(
                    backupFeedbackMessage = "$freedCount item(s) moved to this phone's Trash. They are still in " +
                        "PhotX and safe in Telegram."
                )
            }
            refreshPermissionsAndMedia()
        }
    }

    public fun queueSelectedForBackup() {
        val currentIds = localState.value.selectedIds
        if (currentIds.isEmpty()) {
            localState.update {
                it.copy(
                    backupFeedbackMessage = null,
                    backupErrorMessage = "Select at least one local photo or video to back up."
                )
            }
            return
        }
        viewModelScope.launch {
            val recentById = recentItems.value.associateBy { it.id }
            val eligibleIds = currentIds.mapNotNull { id ->
                val item = recentById[id] ?: galleryRepository.getMediaById(id)
                item?.takeIf { it.localUri != null && it.syncState in ELIGIBLE_BACKUP_STATES }?.id
            }
            if (eligibleIds.isEmpty()) {
                localState.update {
                    it.copy(
                        selectedIds = emptySet(),
                        isSelectionMode = false,
                        backupErrorMessage = null,
                        backupFeedbackMessage = "Selected media is already backed up or queued."
                    )
                }
                return@launch
            }
            runCatching { backupScheduler.enqueueBackup(eligibleIds) }
                .onSuccess {
                    localState.update {
                        it.copy(
                            selectedIds = emptySet(),
                            isSelectionMode = false,
                            backupErrorMessage = null,
                            backupFeedbackMessage = "Queued ${eligibleIds.size} item(s) for backup."
                        )
                    }
                }
                .onFailure { error ->
                    localState.update {
                        it.copy(
                            backupFeedbackMessage = null,
                            backupErrorMessage = error.message ?: "Unable to schedule backup."
                        )
                    }
                }
        }
    }

    public fun toggleFolderAutoBackup(folderId: String, enabled: Boolean) {
        viewModelScope.launch {
            when (val result = galleryRepository.setFolderAutoBackupEnabled(folderId, enabled)) {
                is Outcome.Success -> {
                    val feedback = if (result.value.enabled) {
                        if (result.value.queuedCount > 0) {
                            "Folder backup enabled (${result.value.queuedCount} item(s) queued)."
                        } else {
                            "Folder backup enabled. New items will be backed up automatically."
                        }
                    } else {
                        "Folder backup paused (${result.value.cancelledCount} queued auto-backup item(s) stopped)."
                    }
                    localState.update { it.copy(backupErrorMessage = null, backupFeedbackMessage = feedback) }
                }

                is Outcome.Failure -> {
                    localState.update {
                        it.copy(backupFeedbackMessage = null, backupErrorMessage = result.error.message)
                    }
                }
            }
        }
    }

    public fun pauseBackup() {
        viewModelScope.launch {
            runCatching { backupScheduler.pauseBackup() }
                .onSuccess {
                    localState.update {
                        it.copy(backupErrorMessage = null, backupFeedbackMessage = "Backup paused.")
                    }
                }
                .onFailure { error ->
                    localState.update {
                        it.copy(
                            backupFeedbackMessage = null,
                            backupErrorMessage = error.message ?: "Unable to pause backup."
                        )
                    }
                }
        }
    }

    public fun resumeBackup() {
        viewModelScope.launch {
            runCatching { backupScheduler.resumeBackup() }
                .onSuccess {
                    localState.update {
                        it.copy(backupErrorMessage = null, backupFeedbackMessage = "Backup resumed.")
                    }
                }
                .onFailure { error ->
                    localState.update {
                        it.copy(
                            backupFeedbackMessage = null,
                            backupErrorMessage = error.message ?: "Unable to resume backup."
                        )
                    }
                }
        }
    }

    public fun retryFailedBackups() {
        viewModelScope.launch {
            runCatching { backupScheduler.retryFailedBackups() }
                .onSuccess { requeuedCount ->
                    val message = if (requeuedCount > 0) {
                        "Re-queued $requeuedCount failed item(s) for backup."
                    } else {
                        "No eligible failed items to retry."
                    }
                    localState.update { it.copy(backupErrorMessage = null, backupFeedbackMessage = message) }
                }
                .onFailure { error ->
                    localState.update {
                        it.copy(
                            backupFeedbackMessage = null,
                            backupErrorMessage = error.message ?: "Unable to retry failed backups."
                        )
                    }
                }
        }
    }

    public fun setWifiOnly(enabled: Boolean) {
        viewModelScope.launch {
            backupPreferencesRepository.setWifiOnly(enabled)
            backupScheduler.refreshConstraints()
        }
    }

    public fun setChargingOnly(enabled: Boolean) {
        viewModelScope.launch {
            backupPreferencesRepository.setChargingOnly(enabled)
            backupScheduler.refreshConstraints()
        }
    }

    public fun requestFreeUpAllSpace() {
        if (localState.value.isPreparingFreeUp) return
        localState.update {
            it.copy(
                isPreparingFreeUp = true,
                freeUpProgress = null,
                backupErrorMessage = null,
                backupFeedbackMessage = null
            )
        }
        viewModelScope.launch {
            val outcome = galleryRepository.prepareFreeUpSpace { checked, total ->
                localState.update { it.copy(freeUpProgress = checked to total) }
            }
            when (outcome) {
                is Outcome.Success -> localState.update {
                    it.copy(
                        isPreparingFreeUp = false,
                        freeUpProgress = null,
                        pendingDeleteUris = outcome.value,
                        backupErrorMessage = null
                    )
                }

                is Outcome.Failure -> localState.update {
                    it.copy(
                        isPreparingFreeUp = false,
                        freeUpProgress = null,
                        backupFeedbackMessage = null,
                        backupErrorMessage = outcome.error.message
                    )
                }
            }
        }
    }

    private data class LocalMutableState(
        val permissionState: com.example.photx.core.domain.gallery.MediaPermissionState,
        val isRefreshing: Boolean = false,
        val refreshErrorMessage: String? = null,
        val selectedIds: Set<String> = emptySet(),
        val isSelectionMode: Boolean = false,
        val searchQuery: String = "",
        val backupFeedbackMessage: String? = null,
        val backupErrorMessage: String? = null,
        val pendingDeleteUris: List<String> = emptyList(),
        val isPreparingFreeUp: Boolean = false,
        val freeUpProgress: Pair<Int, Int>? = null
    )

    private companion object {
        val ELIGIBLE_BACKUP_STATES: Set<SyncState> = setOf(SyncState.LOCAL_ONLY, SyncState.FAILED)
    }
}
