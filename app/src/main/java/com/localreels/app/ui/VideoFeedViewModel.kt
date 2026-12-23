package com.localreels.app.ui

import android.app.Application
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.localreels.app.data.FileOperationManager
import com.localreels.app.data.PreferencesManager
import com.localreels.app.data.StorageAccessException
import com.localreels.app.data.VideoRepository
import com.localreels.app.model.FolderItem
import com.localreels.app.model.LocalVideo
import com.localreels.app.model.PlaybackMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

@Immutable
data class SnackbarMessage(val id: Long, val text: String, val canUndo: Boolean = false)

/** Asks the pager to land on [uri] after the feed order changed (shuffle on/off). */
@Immutable
data class ScrollRequest(val id: Long, val uri: String)

@Immutable
data class FeedUiState(
    /** What the pager shows: the selected folder, minus trashed and just-moved videos, newest first. */
    val videos: List<LocalVideo> = emptyList(),
    val trashedVideos: List<LocalVideo> = emptyList(),
    val folders: List<FolderItem> = emptyList(),
    /** Relative path of the selected folder, or null for all folders. */
    val selectedFolder: String? = null,
    /** Most recent move destinations, newest first, at most 3. */
    val pinnedFolders: List<String> = emptyList(),
    val isMuted: Boolean = false,
    val playbackMode: PlaybackMode = PlaybackMode.REPEAT_ONE,
    val isUiHidden: Boolean = false,
    val isSpeed2x: Boolean = false,
    val snackbarMessage: SnackbarMessage? = null,
    val isLoading: Boolean = true,
    val scrollRequest: ScrollRequest? = null,
    /** Where playback stopped last session; read once at startup. */
    val resumeVideoUri: String? = null,
    val resumePositionMs: Long = 0L,
) {
    /** Only REPEAT_ONE loops; ORDER and SHUFFLE auto-advance when a video ends. */
    val isLooping: Boolean get() = playbackMode == PlaybackMode.REPEAT_ONE
}

/**
 * Optimistic by design: every action updates in-memory state first, so the UI reacts on the next frame, and the
 * disk work is queued and run in order afterwards. A failed move is rolled back with a message.
 *
 * All in-memory state is touched on the main thread only; the heavy I/O happens inside [FileOperationManager].
 */
class VideoFeedViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = VideoRepository(application)
    private val prefs = PreferencesManager(application)
    private val fileOps = FileOperationManager(prefs)

    private val _uiState = MutableStateFlow(FeedUiState())
    val uiState: StateFlow<FeedUiState> = _uiState.asStateFlow()

    // Source of truth for the UI. Persistence is write-behind.
    private var allVideos: List<LocalVideo> = emptyList()
    private var trashedUris: Set<String> = emptySet()
    private var favoriteUris: Set<String> = emptySet()

    /** Moves still running on disk: hidden from the feed. */
    private val pendingMoves = HashSet<String>()

    /** Moved this session: stays out of the feed until the folder selection changes. */
    private val movedOut = HashSet<String>()

    /** Recently deleted videos (with their favorite flag at delete time) for undo. */
    private val deleteHistory = ArrayDeque<LocalVideo>()

    private var snackbarCounter = 0L

    // SHUFFLE: position of each video in the shuffled feed. Kept so reloads, deletes and moves don't reshuffle.
    private var shuffleRank: Map<String, Int> = emptyMap()
    private var needsShuffle = false
    private var shuffleAnchor: String? = null

    // Ordered write-behind queue. It outlives viewModelScope so pending writes are drained after onCleared.
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ioQueue = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        persistScope.launch {
            for (job in ioQueue) {
                try {
                    job()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Background storage task failed", e)
                }
            }
        }
        viewModelScope.launch {
            loadInitialState()
            repository.changes().collect { reloadVideos() }
        }
    }

    // ---------------------------------------------------------------- actions

    fun deleteVideo(video: LocalVideo) {
        val key = video.uri.toString()
        if (key in trashedUris) return
        trashedUris = trashedUris + key
        favoriteUris = favoriteUris - key
        deleteHistory.addLast(video)
        while (deleteHistory.size > MAX_UNDO) deleteHistory.removeFirst()
        publishVideos()
        showSnackbar("Video deleted", canUndo = true)
        enqueue { fileOps.softDeleteVideo(video) }
    }

    fun undoDelete() {
        val video = deleteHistory.removeLastOrNull() ?: return
        restore(video)
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun restoreFromTrash(video: LocalVideo) {
        // The trash list entry lost its favorite flag; the history entry still has it.
        val original = deleteHistory.firstOrNull { it.uri == video.uri } ?: video
        deleteHistory.removeAll { it.uri == video.uri }
        restore(original)
        showSnackbar("Video restored")
    }

    fun moveVideo(video: LocalVideo, targetRelativePath: String) {
        val target = FileOperationManager.normalizeRelativePath(targetRelativePath)
        if (target.isEmpty()) {
            showSnackbar("Invalid destination folder")
            return
        }
        val label = folderLabel(target)
        if (target == video.relativePath) {
            showSnackbar("Already in $label")
            return
        }
        val key = video.uri.toString()
        if (!pendingMoves.add(key)) return
        publishVideos()
        showSnackbar("Moved to $label")

        enqueue {
            val result = fileOps.moveVideoToFolder(getApplication<Application>(), video, target)
            pendingMoves.remove(key)
            result.onSuccess { newUri ->
                allVideos = allVideos.map {
                    if (it.uri == video.uri) it.copy(uri = newUri, relativePath = target, folderName = label) else it
                }
                movedOut += newUri.toString()
                _uiState.update { it.copy(pinnedFolders = PreferencesManager.withRecent(it.pinnedFolders, target)) }
            }.onFailure { error ->
                Log.w(TAG, "Move failed", error)
                showSnackbar(
                    if (error is StorageAccessException) error.message.orEmpty() else "Couldn't move video"
                )
            }
            publishVideos() // on failure the video reappears at its old position
        }
    }

    fun toggleFavorite(video: LocalVideo) {
        val key = video.uri.toString()
        favoriteUris = if (key in favoriteUris) favoriteUris - key else favoriteUris + key
        publishVideos()
        enqueue { prefs.toggleFavorite(key) }
    }

    fun toggleMute() {
        val muted = !_uiState.value.isMuted
        _uiState.update { it.copy(isMuted = muted) }
        enqueue { prefs.setMuted(muted) }
    }

    /**
     * ORDER -> REPEAT_ONE -> SHUFFLE -> ORDER. [currentVideoUri] is the video on screen: shuffling keeps it at
     * index 0 and going back to ORDER keeps it playing, so playback is never interrupted.
     */
    fun cyclePlaybackMode(currentVideoUri: String?) {
        val old = _uiState.value.playbackMode
        val mode = old.next()
        _uiState.update { it.copy(playbackMode = mode) }
        enqueue { prefs.setPlaybackMode(mode) }
        showSnackbar(
            when (mode) {
                PlaybackMode.ORDER -> "Play in order"
                PlaybackMode.REPEAT_ONE -> "Repeat current video"
                PlaybackMode.SHUFFLE -> "Shuffle"
            },
        )
        if (mode == PlaybackMode.SHUFFLE) {
            needsShuffle = true
            shuffleAnchor = currentVideoUri
        }
        val reordered = mode == PlaybackMode.SHUFFLE || old == PlaybackMode.SHUFFLE
        publishVideos(scrollTo = if (reordered) currentVideoUri else null)
    }

    fun toggleHideUi() {
        _uiState.update { it.copy(isUiHidden = !it.isUiHidden) }
    }

    /** Held-down 2x playback; not persisted. */
    fun setSpeed2x(active: Boolean) {
        _uiState.update { it.copy(isSpeed2x = active) }
    }

    /** [relativePath] = null shows all folders. */
    fun selectFolder(relativePath: String?) {
        if (relativePath == _uiState.value.selectedFolder) return
        movedOut.clear()
        needsShuffle = true // a new folder gets its own shuffle
        shuffleAnchor = null
        _uiState.update { it.copy(selectedFolder = relativePath) }
        publishVideos()
        enqueue { prefs.setSelectedFolder(relativePath) }
    }

    /** Permanently deletes everything in the trash. */
    fun purgeTrash() {
        val targets = _uiState.value.trashedVideos
        if (targets.isEmpty()) return
        enqueue {
            val purged = fileOps.purgeTrash(getApplication<Application>(), targets)
            val gone = purged.mapTo(HashSet()) { it.uri.toString() }
            trashedUris = trashedUris - gone
            allVideos = allVideos.filterNot { it.uri.toString() in gone }
            deleteHistory.removeAll { it.uri.toString() in gone }
            publishVideos()
            val failed = targets.size - purged.size
            showSnackbar(
                when {
                    failed == 0 -> "Permanently deleted ${purged.size} video(s)"
                    purged.isEmpty() -> "Couldn't delete the videos. Allow \"All files access\" in settings."
                    else -> "Deleted ${purged.size} video(s), $failed couldn't be deleted"
                }
            )
        }
    }

    /** Safe to call often (e.g. on pause and page change). Survives the ViewModel being cleared. */
    fun saveResumePosition(videoUri: String, positionMs: Long) {
        persistScope.launch { prefs.saveLastPlayback(videoUri, positionMs) }
    }

    fun consumeScrollRequest(id: Long) {
        _uiState.update { if (it.scrollRequest?.id == id) it.copy(scrollRequest = null) else it }
    }

    fun consumeSnackbar(id: Long) {
        _uiState.update { if (it.snackbarMessage?.id == id) it.copy(snackbarMessage = null) else it }
    }

    /** Re-queries MediaStore, e.g. right after permission is granted. */
    fun refresh() {
        viewModelScope.launch { reloadVideos() }
    }

    override fun onCleared() {
        ioQueue.close() // the consumer drains the remaining jobs, then ends
    }

    // ---------------------------------------------------------------- internals

    private fun restore(video: LocalVideo) {
        val key = video.uri.toString()
        trashedUris = trashedUris - key
        if (video.isFavorite) favoriteUris = favoriteUris + key
        publishVideos()
        enqueue { fileOps.restoreVideo(video) }
    }

    private suspend fun loadInitialState() {
        trashedUris = prefs.trashedUris.first()
        favoriteUris = prefs.favoriteUris.first()
        val selectedFolder = prefs.selectedFolder.first()
        val pinned = prefs.pinnedFolders.first()
        val muted = prefs.isMuted.first()
        val mode = prefs.playbackMode.first()
        val resumeUri = prefs.lastVideoUri.first()
        val resumePosition = prefs.lastPositionMs.first()
        _uiState.update {
            it.copy(
                selectedFolder = selectedFolder,
                pinnedFolders = pinned,
                isMuted = muted,
                playbackMode = mode,
                resumeVideoUri = resumeUri,
                resumePositionMs = resumePosition,
            )
        }
        needsShuffle = true
        shuffleAnchor = resumeUri // keep the resumed video first
        reloadVideos()
    }

    private suspend fun reloadVideos() {
        val loaded = try {
            repository.getVideos(null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not query videos", e) // e.g. permission not granted yet: keep what we have
            null
        }
        if (loaded != null) {
            allVideos = loaded
            // An empty result may just mean access was revoked, so never prune on it.
            if (loaded.isNotEmpty()) {
                pruneStaleTrash(loaded)
                val selected = _uiState.value.selectedFolder
                if (selected != null && loaded.none { it.relativePath == selected }) {
                    _uiState.update { it.copy(selectedFolder = null) }
                    enqueue { prefs.setSelectedFolder(null) }
                }
            }
        }
        publishVideos()
    }

    /** Forgets trashed videos that were deleted outside the app. */
    private fun pruneStaleTrash(loaded: List<LocalVideo>) {
        val existing = HashSet<String>(loaded.size * 2)
        loaded.forEach { existing += it.uri.toString() }
        val stale = trashedUris.filterNot { it in existing }
        if (stale.isEmpty()) return
        trashedUris = trashedUris - stale.toSet()
        enqueue { prefs.removeFromTrash(stale) }
    }

    /** Rebuilds the list-derived parts of the UI state from the in-memory mirrors. */
    private fun publishVideos(scrollTo: String? = null) {
        val selected = _uiState.value.selectedFolder
        val library = ArrayList<LocalVideo>(allVideos.size)
        val trashed = ArrayList<LocalVideo>()
        val feed = ArrayList<LocalVideo>(allVideos.size)

        for (video in allVideos) {
            val key = video.uri.toString()
            val isFavorite = key in favoriteUris
            // Reuse the same instance when nothing changed so Compose can skip unchanged items.
            val item = if (isFavorite == video.isFavorite) video else video.copy(isFavorite = isFavorite)
            if (key in trashedUris) {
                trashed += item
                continue
            }
            library += item
            if ((selected == null || item.relativePath == selected) && key !in pendingMoves && key !in movedOut) {
                feed += item
            }
        }

        if (_uiState.value.playbackMode == PlaybackMode.SHUFFLE) {
            if (needsShuffle && feed.isNotEmpty()) {
                val anchor = shuffleAnchor
                val keys = feed.map { it.uri.toString() }.toMutableList()
                keys.shuffle()
                if (anchor != null && keys.remove(anchor)) keys.add(0, anchor)
                shuffleRank = keys.withIndex().associate { (i, k) -> k to i }
                needsShuffle = false
            }
            // Videos that appeared after the shuffle (sort is stable) keep newest-first order at the end.
            feed.sortBy { shuffleRank[it.uri.toString()] ?: Int.MAX_VALUE }
        }

        val folders = library
            .groupBy { it.relativePath }
            .map { (path, items) -> FolderItem(items.first().folderName, path, items.size) }
            .sortedBy { it.bucketName.lowercase() }

        _uiState.update {
            it.copy(
                videos = feed,
                trashedVideos = trashed,
                folders = folders,
                isLoading = false,
                scrollRequest = if (scrollTo != null) ScrollRequest(++snackbarCounter, scrollTo) else it.scrollRequest,
            )
        }
    }

    private fun showSnackbar(text: String, canUndo: Boolean = false) {
        _uiState.update { it.copy(snackbarMessage = SnackbarMessage(++snackbarCounter, text, canUndo)) }
    }

    private fun enqueue(job: suspend () -> Unit) {
        ioQueue.trySend(job)
    }

    private fun folderLabel(relativePath: String) = relativePath.trimEnd('/').substringAfterLast('/')

    private companion object {
        const val TAG = "VideoFeedViewModel"
        const val MAX_UNDO = 20
    }
}
