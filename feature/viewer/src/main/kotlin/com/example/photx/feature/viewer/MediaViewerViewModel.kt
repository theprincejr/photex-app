package com.example.photx.feature.viewer

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.photx.core.common.Outcome
import com.example.photx.core.domain.backup.BackupScheduler
import com.example.photx.core.domain.gallery.CompleteFreeUpResult
import com.example.photx.core.domain.gallery.GalleryMediaItem
import com.example.photx.core.domain.gallery.GalleryRepository
import com.example.photx.core.domain.gallery.ObserveGalleryTimelineUseCase
import com.example.photx.core.domain.gallery.RefreshLocalMediaUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val VIEWER_WINDOW_LIMIT = 1_000
private const val STOP_TIMEOUT_MS = 5_000L

@Immutable
public sealed interface CloudOriginalUiState {
    public data object Idle : CloudOriginalUiState

    public data class Downloading(public val downloadedBytes: Long = 0L, public val totalBytes: Long = 0L) :
        CloudOriginalUiState

    public data class Ready(public val cachedFilePath: String, public val fromCache: Boolean) : CloudOriginalUiState

    public data class Failed(public val message: String, public val isIntegrityError: Boolean) : CloudOriginalUiState
}

@Immutable
public sealed interface CloudRestoreUiState {
    public data object Idle : CloudRestoreUiState

    public data class Restoring(public val downloadedBytes: Long = 0L, public val totalBytes: Long = 0L) :
        CloudRestoreUiState

    public data class Completed(public val restoredUri: String, public val fileName: String) : CloudRestoreUiState

    public data class Failed(public val message: String) : CloudRestoreUiState
}

@Immutable
public data class MediaViewerUiState(
    public val items: List<GalleryMediaItem> = emptyList(),
    public val initialIndex: Int = 0,
    public val isLoading: Boolean = true,
    public val cloudOriginalStates: Map<String, CloudOriginalUiState> = emptyMap(),
    public val restoreStates: Map<String, CloudRestoreUiState> = emptyMap(),
    public val isVerifyingFreeUp: Boolean = false,
    public val pendingDeleteItemId: String = "",
    public val pendingDeleteUris: List<String> = emptyList(),
    public val pendingDeleteLaunched: Boolean = false,
    public val pendingApi29RetryUri: String? = null,
    public val actionFeedbackMessage: String? = null,
    public val actionErrorMessage: String? = null
)

/**
 * Loads the tapped media item and surrounding timeline items for horizontal swipe navigation.
 */
@HiltViewModel
public class MediaViewerViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val galleryRepository: GalleryRepository,
    observeTimelineUseCase: ObserveGalleryTimelineUseCase,
    private val backupScheduler: BackupScheduler,
    private val refreshLocalMediaUseCase: RefreshLocalMediaUseCase
) : ViewModel() {
    private val initialItemId: String = savedStateHandle.get<String>(ARG_MEDIA_ID).orEmpty()
    private val fallbackItem = MutableStateFlow<GalleryMediaItem?>(null)
    private val resolvedInitial = MutableStateFlow(false)
    private val cloudOriginalStates = MutableStateFlow<Map<String, CloudOriginalUiState>>(emptyMap())
    private val restoreStates = MutableStateFlow<Map<String, CloudRestoreUiState>>(emptyMap())
    private val actionState = MutableStateFlow(
        ViewerActionMutableState(
            pendingDeleteItemId = savedStateHandle.get<String>(KEY_PENDING_DELETE_ITEM_ID).orEmpty(),
            pendingDeleteUris = savedStateHandle.get<ArrayList<String>>(KEY_PENDING_DELETE_URIS)?.toList().orEmpty(),
            pendingDeleteLaunched = savedStateHandle.get<Boolean>(KEY_PENDING_DELETE_LAUNCHED) == true,
            pendingApi29RetryUri = savedStateHandle.get<String>(KEY_PENDING_API29_RETRY_URI)
        )
    )

    init {
        if (initialItemId.isNotBlank()) {
            viewModelScope.launch {
                fallbackItem.value = galleryRepository.getMediaById(initialItemId)
                resolvedInitial.value = true
            }
        } else {
            resolvedInitial.value = true
        }
    }

    public val uiState: StateFlow<MediaViewerUiState> = combine(
        observeTimelineUseCase(limit = VIEWER_WINDOW_LIMIT),
        fallbackItem,
        resolvedInitial,
        combine(cloudOriginalStates, restoreStates, ::Pair),
        actionState
    ) { recent, single, loaded, (originals, restores), actions ->
        val list = when {
            recent.any { it.id == initialItemId } -> recent

            // Outside the window means older than everything in it.
            single != null -> recent + single

            else -> recent
        }
        val idx = list.indexOfFirst { it.id == initialItemId }.coerceAtLeast(0)
        MediaViewerUiState(
            items = list,
            initialIndex = idx,
            isLoading = !loaded && list.none { it.id == initialItemId },
            cloudOriginalStates = originals,
            restoreStates = restores,
            isVerifyingFreeUp = actions.isVerifyingFreeUp,
            pendingDeleteItemId = actions.pendingDeleteItemId,
            pendingDeleteUris = actions.pendingDeleteUris,
            pendingDeleteLaunched = actions.pendingDeleteLaunched,
            pendingApi29RetryUri = actions.pendingApi29RetryUri,
            actionFeedbackMessage = actions.feedbackMessage,
            actionErrorMessage = actions.errorMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = MediaViewerUiState()
    )

    public fun ensureCloudThumbnail(itemId: String) {
        viewModelScope.launch {
            galleryRepository.ensureCloudThumbnail(itemId)
            if (fallbackItem.value?.id == itemId) {
                fallbackItem.value = galleryRepository.getMediaById(itemId)
            }
        }
    }

    public fun ensureCloudOriginalLoaded(itemId: String, forceRetry: Boolean = false) {
        val current = cloudOriginalStates.value[itemId]
        if (!forceRetry && (current is CloudOriginalUiState.Downloading || current is CloudOriginalUiState.Ready)) {
            return
        }
        if (forceRetry && current is CloudOriginalUiState.Ready) {
            runCatching { java.io.File(current.cachedFilePath).delete() }
        }
        cloudOriginalStates.update { it + (itemId to CloudOriginalUiState.Downloading()) }
        viewModelScope.launch {
            val outcome = galleryRepository.prepareCloudOriginalForViewer(itemId) { progress ->
                cloudOriginalStates.update { map ->
                    map + (itemId to CloudOriginalUiState.Downloading(progress.downloadedBytes, progress.totalBytes))
                }
            }
            when (outcome) {
                is Outcome.Success -> cloudOriginalStates.update { map ->
                    map + (
                        itemId to CloudOriginalUiState.Ready(
                            cachedFilePath = outcome.value.cachedFilePath,
                            fromCache = outcome.value.fromCache
                        )
                        )
                }

                is Outcome.Failure -> {
                    val msg = outcome.error.message
                    val isIntegrity = msg.contains("SHA-256", ignoreCase = true) ||
                        msg.contains("byte count", ignoreCase = true)
                    cloudOriginalStates.update { map ->
                        map + (itemId to CloudOriginalUiState.Failed(msg, isIntegrityError = isIntegrity))
                    }
                }
            }
        }
    }

    public fun restoreToDevice(itemId: String) {
        if (restoreStates.value[itemId] is CloudRestoreUiState.Restoring) return
        restoreStates.update { it + (itemId to CloudRestoreUiState.Restoring()) }
        viewModelScope.launch {
            val outcome = galleryRepository.restoreCloudItemToDevice(itemId) { progress ->
                restoreStates.update { map ->
                    map + (itemId to CloudRestoreUiState.Restoring(progress.downloadedBytes, progress.totalBytes))
                }
            }
            when (outcome) {
                is Outcome.Success -> {
                    restoreStates.update { map ->
                        map + (
                            itemId to CloudRestoreUiState.Completed(
                                restoredUri = outcome.value.restoredUri,
                                fileName = outcome.value.fileName
                            )
                            )
                    }
                    fallbackItem.value = galleryRepository.getMediaById(itemId)
                }

                is Outcome.Failure -> restoreStates.update { map ->
                    map + (itemId to CloudRestoreUiState.Failed(outcome.error.message))
                }
            }
        }
    }

    public fun backupItem(itemId: String) {
        viewModelScope.launch {
            runCatching { backupScheduler.enqueueBackup(listOf(itemId)) }
                .onSuccess {
                    fallbackItem.value = galleryRepository.getMediaById(itemId)
                    actionState.update {
                        it.copy(errorMessage = null, feedbackMessage = "Queued for backup.")
                    }
                }
                .onFailure { error ->
                    actionState.update {
                        it.copy(
                            feedbackMessage = null,
                            errorMessage = error.message ?: "Unable to queue backup."
                        )
                    }
                }
        }
    }

    public fun requestFreeUpItem(itemId: String) {
        if (actionState.value.isVerifyingFreeUp) return
        actionState.update { it.copy(isVerifyingFreeUp = true, errorMessage = null, feedbackMessage = null) }
        viewModelScope.launch {
            val item = galleryRepository.getMediaById(itemId)
            val uri = item?.localUri
            if (uri == null) {
                actionState.update {
                    it.copy(isVerifyingFreeUp = false, errorMessage = "Local copy is already removed.")
                }
                return@launch
            }
            when (val verified = galleryRepository.verifyRemoteBackupForDeletion(itemId)) {
                is Outcome.Success -> {
                    savedStateHandle.savePendingDelete(itemId = itemId, uris = listOf(uri), launched = false)
                    actionState.update {
                        it.copy(
                            isVerifyingFreeUp = false,
                            pendingDeleteItemId = itemId,
                            pendingDeleteUris = listOf(uri),
                            pendingDeleteLaunched = false,
                            pendingApi29RetryUri = null,
                            errorMessage = null
                        )
                    }
                }

                is Outcome.Failure -> actionState.update {
                    it.copy(isVerifyingFreeUp = false, errorMessage = verified.error.message)
                }
            }
        }
    }

    public fun markDeleteRequestLaunched() {
        savedStateHandle[KEY_PENDING_DELETE_LAUNCHED] = true
        actionState.update { it.copy(pendingDeleteLaunched = true) }
    }

    public fun markApi29ConsentPending(uri: String) {
        savedStateHandle[KEY_PENDING_API29_RETRY_URI] = uri
        actionState.update { it.copy(pendingApi29RetryUri = uri) }
    }

    public fun consumeApi29RetryUri(): String? {
        val uri = actionState.value.pendingApi29RetryUri
            ?: savedStateHandle.get<String>(KEY_PENDING_API29_RETRY_URI)
        savedStateHandle.remove<String>(KEY_PENDING_API29_RETRY_URI)
        actionState.update { it.copy(pendingApi29RetryUri = null) }
        return uri
    }

    public fun onDeleteLaunchFailed(message: String) {
        savedStateHandle.clearPendingDelete()
        actionState.update {
            it.copy(
                pendingDeleteItemId = "",
                pendingDeleteUris = emptyList(),
                pendingDeleteLaunched = false,
                pendingApi29RetryUri = null,
                feedbackMessage = null,
                errorMessage = message
            )
        }
    }

    public fun onLocalDeletionResult(confirmed: Boolean, currentItemId: String = "") {
        val currentAction = actionState.value
        val targetItemId = currentAction.pendingDeleteItemId.ifBlank { currentItemId }
        val targetUri = currentAction.pendingDeleteUris.firstOrNull().orEmpty()
        savedStateHandle.clearPendingDelete()
        actionState.update {
            it.copy(
                pendingDeleteItemId = "",
                pendingDeleteUris = emptyList(),
                pendingDeleteLaunched = false,
                pendingApi29RetryUri = null,
                feedbackMessage = null,
                errorMessage = null
            )
        }
        if (!confirmed || targetItemId.isBlank()) return
        viewModelScope.launch {
            val resolvedUri = targetUri.ifBlank { galleryRepository.getMediaById(targetItemId)?.localUri.orEmpty() }
            if (resolvedUri.isBlank()) {
                actionState.update { it.copy(errorMessage = "Local URI unavailable after deletion.") }
                return@launch
            }
            when (galleryRepository.completeFreeUpAfterLocalDeletion(targetItemId, resolvedUri)) {
                CompleteFreeUpResult.TRANSITIONED -> {
                    fallbackItem.value = galleryRepository.getMediaById(targetItemId)
                    actionState.update {
                        it.copy(feedbackMessage = "Moved to this phone's Trash. Still safe in Telegram.")
                    }
                    refreshLocalMediaUseCase()
                }

                CompleteFreeUpResult.STILL_EXISTS -> actionState.update {
                    it.copy(errorMessage = "Local copy is still present on device.")
                }

                CompleteFreeUpResult.ACCESS_RESTRICTED -> actionState.update {
                    it.copy(errorMessage = "Unable to verify local file removal.")
                }

                CompleteFreeUpResult.STALE_ITEM,
                CompleteFreeUpResult.NOT_FOUND -> actionState.update {
                    it.copy(errorMessage = "Media state changed; local copy kept.")
                }
            }
        }
    }

    public fun clearActionMessages() {
        actionState.update { it.copy(feedbackMessage = null, errorMessage = null) }
    }

    private data class ViewerActionMutableState(
        val isVerifyingFreeUp: Boolean = false,
        val pendingDeleteItemId: String = "",
        val pendingDeleteUris: List<String> = emptyList(),
        val pendingDeleteLaunched: Boolean = false,
        val pendingApi29RetryUri: String? = null,
        val feedbackMessage: String? = null,
        val errorMessage: String? = null
    )

    public companion object {
        public const val ARG_MEDIA_ID: String = "mediaId"
        internal const val KEY_PENDING_DELETE_ITEM_ID: String = "pending_delete_item_id"
        internal const val KEY_PENDING_DELETE_URIS: String = "pending_delete_uris"
        internal const val KEY_PENDING_DELETE_LAUNCHED: String = "pending_delete_launched"
        internal const val KEY_PENDING_API29_RETRY_URI: String = "pending_api29_retry_uri"
    }
}

private fun SavedStateHandle.savePendingDelete(itemId: String, uris: List<String>, launched: Boolean) {
    this[MediaViewerViewModel.KEY_PENDING_DELETE_ITEM_ID] = itemId
    this[MediaViewerViewModel.KEY_PENDING_DELETE_URIS] = ArrayList(uris)
    this[MediaViewerViewModel.KEY_PENDING_DELETE_LAUNCHED] = launched
    remove<String>(MediaViewerViewModel.KEY_PENDING_API29_RETRY_URI)
}

private fun SavedStateHandle.clearPendingDelete() {
    remove<String>(MediaViewerViewModel.KEY_PENDING_DELETE_ITEM_ID)
    remove<ArrayList<String>>(MediaViewerViewModel.KEY_PENDING_DELETE_URIS)
    remove<Boolean>(MediaViewerViewModel.KEY_PENDING_DELETE_LAUNCHED)
    remove<String>(MediaViewerViewModel.KEY_PENDING_API29_RETRY_URI)
}
