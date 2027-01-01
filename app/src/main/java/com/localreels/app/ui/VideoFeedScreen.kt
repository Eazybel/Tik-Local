package com.localreels.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.content.ContextCompat
import android.os.Build
import android.content.pm.PackageManager
import android.Manifest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.ImageLoader
import com.localreels.app.model.MediaFilter
import com.localreels.app.model.MediaItem
import com.localreels.app.model.MediaType
import com.localreels.app.playback.PlaybackBridge
import com.localreels.app.player.ExoPlayerPool
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Thumbnails prefetched on each side of the settled page so even a hard fling lands on cached frames. */
private const val PREFETCH_RADIUS = 2

/** Within this distance of the end, a saved resume position restarts the video instead. */
private const val RESUME_END_MARGIN_MS = 1_000L

@Composable
fun rememberExoPlayerPool(): ExoPlayerPool {
    val context = LocalContext.current
    val pool = remember { ExoPlayerPool(context) }
    DisposableEffect(pool) { onDispose { pool.releaseAll() } }
    return pool
}

@Composable
fun VideoFeedScreen(
    viewModel: VideoFeedViewModel = viewModel(),
    exoPlayerPool: ExoPlayerPool = rememberExoPlayerPool(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val thumbnailLoader = rememberThumbnailLoader()
    val playbackSpeed = rememberPlaybackSpeedController(exoPlayerPool) // read only by the speed button
    val seekStep = rememberSeekStepController() // never read here, so a step change doesn't recompose the feed
    var resumeConsumed by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }
    // The video the folder picker is open for, captured at tap time so a later page change can't retarget it.
    var pickerVideo by remember { mutableStateOf<MediaItem?>(null) }
    var showTrash by remember { mutableStateOf(false) }

    // ViewModel messages -> snackbar. A newer message cancels this one; "Undo" restores the last delete.
    LaunchedEffect(state.snackbarMessage?.id) {
        val message = state.snackbarMessage ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = message.text,
            actionLabel = if (message.canUndo) "Undo" else null,
            duration = SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) viewModel.undoDelete()
        viewModel.consumeSnackbar(message.id)
    }

    val view = LocalView.current
    val displayMode = rememberDisplayModeController()
    val slideshow = remember { SlideshowController() }
    val edgeLevels = rememberEdgeLevelsController()
    val backgroundPlay = rememberBackgroundPlayController()

    // The screen stays on only while a video is actually playing (or a photo slideshow is running).
    DisposableEffect(view) { onDispose { view.keepScreenOn = false } }
    LaunchedEffect(view, exoPlayerPool) {
        combine(exoPlayerPool.keepAwake, snapshotFlow { slideshow.running }) { video, show -> video || show }
            .collect { view.keepScreenOn = it }
    }

    val context = LocalContext.current
    // Android 13+ needs a runtime OK for the playback notification; asked once, the first time it would show.
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    var askedNotification by rememberSaveable { mutableStateOf(false) }
    val requestNotificationPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= 33 && !askedNotification &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askedNotification = true
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    // Installs upgraded from video-only have just the video permission: picking Photo or Audio asks for the rest.
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        viewModel.refresh()
    }
    val onSelectMediaFilter: (MediaFilter) -> Unit = { filter ->
        val missing = context.missingPermissionsFor(filter)
        if (missing.isNotEmpty()) permissionLauncher.launch(missing)
        viewModel.selectMediaFilter(filter)
    }

    // Persisted settings flow into the pool (it also applies them to players it creates later).
    LaunchedEffect(exoPlayerPool, state.isMuted) { exoPlayerPool.setMuted(state.isMuted) }
    LaunchedEffect(exoPlayerPool, state.isLooping) { exoPlayerPool.setLooping(state.isLooping) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when {
            state.isLoading -> Unit
            state.videos.isEmpty() -> Text(
                text = "No ${state.mediaFilter.label.lowercase()} found",
                color = Color.White.copy(alpha = 0.7f),
                modifier = Modifier.align(Alignment.Center),
            )
            else -> FeedPager(
                videos = state.videos,
                isUiHidden = state.isUiHidden,
                isSpeed2x = state.isSpeed2x,
                isLooping = state.isLooping,
                resumeVideoUri = if (resumeConsumed) null else state.resumeVideoUri,
                resumePositionMs = state.resumePositionMs,
                pool = exoPlayerPool,
                thumbnailLoader = thumbnailLoader,
                onResumeConsumed = { resumeConsumed = true },
                onSpeed2xChange = { active ->
                    viewModel.setSpeed2x(active)
                    playbackSpeed.setHeld(active) // release restores the selected speed, not 1x
                },
                onRestoreUi = viewModel::toggleHideUi,
                onSaveResume = viewModel::saveResumePosition,
                selectedFolder = state.selectedFolder,
                mediaFilter = state.mediaFilter,
                seekStep = seekStep,
                displayMode = displayMode,
                slideshow = slideshow,
                edgeLevels = edgeLevels,
                backgroundPlay = backgroundPlay,
                onNeedNotificationPermission = requestNotificationPermission,
                onToggleHideUi = viewModel::toggleHideUi,
                scrollRequest = state.scrollRequest,
                onScrollRequestConsumed = viewModel::consumeScrollRequest,
                overlay = { pagerState ->
                    val video = state.videos.getOrNull(pagerState.currentPage)
                    val revision by exoPlayerPool.revision.collectAsState()
                    // Same URI lookup the pages use, so the seekbar always reads the player that is on screen.
                    val player = remember(revision, video?.uri) {
                        video?.let { exoPlayerPool.getPlayerForUri(it.uri) }
                    }
                    VideoOverlayControls(
                        video = video,
                        player = player,
                        folders = state.folders,
                        selectedFolder = state.selectedFolder,
                        mediaFilter = state.mediaFilter,
                        pinnedFolders = state.pinnedFolders,
                        trashedCount = state.trashedVideos.size,
                        isMuted = state.isMuted,
                        playbackMode = state.playbackMode,
                        isUiHidden = state.isUiHidden,
                        onSelectFolder = viewModel::selectFolder,
                        onSelectMediaFilter = onSelectMediaFilter,
                        onToggleFavorite = viewModel::toggleFavorite,
                        onOpenFolderPicker = { pickerVideo = video },
                        onDelete = viewModel::deleteVideo,
                        onToggleMute = viewModel::toggleMute,
                        onCyclePlaybackMode = { viewModel.cyclePlaybackMode(video?.uri?.toString()) },
                        onToggleHideUi = viewModel::toggleHideUi,
                        onMoveToFolder = viewModel::moveVideo,
                        onOpenTrash = { showTrash = true },
                        playbackSpeed = playbackSpeed,
                        displayMode = displayMode,
                        slideshow = slideshow,
                        backgroundPlay = backgroundPlay,
                    )
                },
            )
        }

        pickerVideo?.let { target ->
            FolderPickerSheet(
                video = target,
                folders = state.folders,
                onMove = viewModel::moveVideo,
                onDismiss = { pickerVideo = null },
            )
        }
        if (showTrash) {
            TrashBinSheet(
                trashedVideos = state.trashedVideos,
                thumbnailLoader = thumbnailLoader,
                onRestore = viewModel::restoreFromTrash,
                onEmptyTrash = viewModel::purgeTrash,
                onDismiss = { showTrash = false },
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = OverlayMetrics.SeekBarHeight + OverlayMetrics.ChipRowHeight + 4.dp,
                ),
        ) { data ->
            Snackbar(
                snackbarData = data,
                shape = RoundedCornerShape(14.dp),
                containerColor = Color(0xFF2A2A2D),
                contentColor = Color.White,
                actionColor = Color(0xFFFF2D55),
            )
        }
    }
}

@Composable
private fun FeedPager(
    videos: List<MediaItem>,
    isUiHidden: Boolean,
    isSpeed2x: Boolean,
    isLooping: Boolean,
    resumeVideoUri: String?,
    resumePositionMs: Long,
    pool: ExoPlayerPool,
    thumbnailLoader: ImageLoader,
    onResumeConsumed: () -> Unit,
    onSpeed2xChange: (Boolean) -> Unit,
    onRestoreUi: () -> Unit,
    onSaveResume: (videoUri: String, positionMs: Long) -> Unit,
    selectedFolder: String?,
    mediaFilter: MediaFilter,
    seekStep: SeekStepController,
    displayMode: DisplayModeController,
    slideshow: SlideshowController,
    edgeLevels: EdgeLevelsController,
    backgroundPlay: BackgroundPlayController,
    onNeedNotificationPermission: () -> Unit,
    onToggleHideUi: () -> Unit,
    scrollRequest: ScrollRequest?,
    onScrollRequestConsumed: (Long) -> Unit,
    overlay: @Composable (PagerState) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // ---- initial resume: decided once, when the feed first appears ----
    val resumeIndex = remember { videos.indexOfFirst { it.uri.toString() == resumeVideoUri } }
    var pendingResumeUri by remember { mutableStateOf(if (resumeIndex >= 0) resumeVideoUri else null) }
    var pendingResumeMs by remember { mutableLongStateOf(if (resumeIndex >= 0) resumePositionMs else 0L) }
    LaunchedEffect(Unit) { onResumeConsumed() }

    val pagerState = rememberPagerState(initialPage = maxOf(resumeIndex, 0), pageCount = { videos.size })

    // Switching folder starts at the top of the new list.
    var shownFolder by remember { mutableStateOf(selectedFolder) }
    LaunchedEffect(selectedFolder) {
        if (selectedFolder != shownFolder) {
            shownFolder = selectedFolder
            pagerState.scrollToPage(0)
        }
    }

    // Switching the media filter also starts at the top.
    var shownFilter by remember { mutableStateOf(mediaFilter) }
    LaunchedEffect(mediaFilter) {
        if (mediaFilter != shownFilter) {
            shownFilter = mediaFilter
            pagerState.scrollToPage(0)
        }
    }

    val latestVideos by rememberUpdatedState(videos)

    // Shuffle on/off reorders the feed: land on the video that is playing so it never restarts.
    LaunchedEffect(scrollRequest?.id) {
        val request = scrollRequest ?: return@LaunchedEffect
        val index = latestVideos.indexOfFirst { it.uri.toString() == request.uri }
        if (index >= 0 && index != pagerState.currentPage) pagerState.scrollToPage(index)
        onScrollRequestConsumed(request.id)
    }
    val latestIsLooping by rememberUpdatedState(isLooping)
    val latestOnSaveResume by rememberUpdatedState(onSaveResume)

    // The page the pool was last prepared for, and the video the user paused by hand (if any).
    var preparedPage by remember { mutableIntStateOf(pagerState.currentPage) }
    var pausedUri by remember { mutableStateOf<Uri?>(null) }

    // Fast-fling protection: while the pager is moving more than a page away from what the pool is prepared
    // for, pages draw only their cached thumbnail and the pool is left alone until the pager settles.
    val isFastFling by remember {
        derivedStateOf { pagerState.isScrollInProgress && abs(pagerState.currentPage - preparedPage) > 1 }
    }

    // Rebind trigger: changes after every prepareWindow, including those caused by optimistic delete/move.
    val revision by pool.revision.collectAsState()

    // Prepare the player window only once the pager has settled (or the list changed).
    LaunchedEffect(pagerState, videos) {
        snapshotFlow { pagerState.isScrollInProgress to pagerState.currentPage }
            .collect { (scrolling, page) ->
                if (scrolling) {
                    // Stop the audio of the video being scrolled away from.
                    if (page != preparedPage) pool.pauseAll()
                    return@collect
                }
                val video = videos.getOrNull(page) ?: return@collect

                var startMs = 0L
                if (pendingResumeUri == video.uri.toString()) {
                    val pos = pendingResumeMs
                    if (pos > 0L && pos < video.durationMs - RESUME_END_MARGIN_MS) startMs = pos
                    pendingResumeUri = null // the resume seek happens exactly once
                    pendingResumeMs = 0L
                }

                pool.prepareWindow(videos, page, startMs)
                if (pausedUri == video.uri) pool.pauseAll() else pausedUri = null // keep a manual pause across list changes

                if (page != preparedPage) latestOnSaveResume(video.uri.toString(), 0L)
                preparedPage = page
            }
    }

    // Moves to the next/previous item. With the UI visible it scrolls the pager; with the screen off there are no
    // frames to animate, so the pool is advanced directly and the pager catches up on resume.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun advance(delta: Int, wrap: Boolean) {
        val items = latestVideos
        if (items.isEmpty()) return
        val uiVisible = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        val from = if (uiVisible) pagerState.currentPage else pool.currentIndexValue.takeIf { it >= 0 } ?: pagerState.currentPage
        var target = from + delta
        if (!uiVisible) while (target in items.indices && items[target].type == MediaType.PHOTO) target += delta
        if (target !in items.indices) {
            if (!wrap || delta < 0 || items.size < 2) return
            target = 0
            if (!uiVisible) while (target in items.indices && items[target].type == MediaType.PHOTO) target++
            if (target !in items.indices) return
        }
        if (uiVisible) {
            scope.launch { if (target == 0 && delta > 0) pagerState.scrollToPage(0) else pagerState.animateScrollToPage(target) }
        } else {
            pool.prepareWindow(items, target, 0L)
            preparedPage = target
        }
    }

    // Auto-advance when an item ends while looping is off (end of list wraps to the top).
    DisposableEffect(pool, pagerState) {
        pool.onVideoEnded = { if (!latestIsLooping) advance(1, wrap = true) }
        PlaybackBridge.onSkip = { delta -> advance(delta, wrap = true) }
        onDispose {
            pool.onVideoEnded = null
            PlaybackBridge.onSkip = null
        }
    }

    // Background playback: audio always, video when the toggle is on. The service runs only while one of those
    // is playing (or was paused from the notification a moment ago) and is stopped the instant it isn't.
    val appContext = context.applicationContext
    val latestNeedNotification by rememberUpdatedState(onNeedNotificationPermission)
    LaunchedEffect(pool, backgroundPlay) {
        combine(
            pool.revision,
            pool.playing,
            snapshotFlow { backgroundPlay.enabled },
            lifecycle.currentStateFlow,
        ) { _, playing, bg, state -> Triple(playing, bg, state) }
            .collectLatest { (playing, bg, state) ->
                val item = pool.currentItem
                val player = pool.currentPlayer
                val eligible = item != null && player != null &&
                    (item.type == MediaType.AUDIO || (item.type == MediaType.VIDEO && bg))
                val inBackground = !state.isAtLeast(Lifecycle.State.STARTED)
                when {
                    !eligible -> PlaybackBridge.detach(appContext)
                    playing || inBackground -> {
                        latestNeedNotification()
                        PlaybackBridge.attach(appContext, player!!, item!!)
                        if (inBackground && !playing) {
                            delay(BACKGROUND_IDLE_STOP_MS) // paused from the lock screen and forgotten
                            PlaybackBridge.detach(appContext)
                        }
                    }
                    else -> PlaybackBridge.detach(appContext) // paused while the app is open: nothing to show
                }
            }
    }
    DisposableEffect(Unit) { onDispose { PlaybackBridge.detach(appContext) } }

    // Photo slideshow: after a few seconds on a photo, move on. A swipe or pausing cancels the wait.
    LaunchedEffect(pagerState, slideshow) {
        snapshotFlow { Pair(slideshow.running, pagerState.settledPage) }
            .collectLatest { (running, page) ->
                val items = latestVideos
                if (running && items.getOrNull(page)?.type == MediaType.PHOTO) {
                    delay(SLIDESHOW_INTERVAL_MS)
                    when {
                        page + 1 < items.size -> pagerState.animateScrollToPage(page + 1)
                        items.size > 1 -> pagerState.scrollToPage(0)
                    }
                }
            }
    }

    // Background / foreground.
    // ON_PAUSE (not just ON_STOP) so calls, split-screen and system dialogs also silence playback.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        latestVideos.getOrNull(pagerState.currentPage)?.let { video ->
            latestOnSaveResume(video.uri.toString(), pool.getPlayerForUri(video.uri)?.currentPosition ?: 0L)
        }
        // Background playback keeps going; everything else goes quiet.
        if (!(PlaybackBridge.isAttached && pool.playing.value)) pool.pauseAll()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        // Background skips moved the pool without the pager: catch the pager up.
        val index = pool.currentIndexValue
        if (index >= 0 && index != pagerState.currentPage && index in latestVideos.indices) {
            scope.launch { pagerState.scrollToPage(index) }
        }
        val video = latestVideos.getOrNull(if (index >= 0) index else pagerState.currentPage)
        when {
            video == null -> Unit
            // Kept playing (or was paused from the notification) in the background: just mirror its state.
            PlaybackBridge.isAttached -> pausedUri = if (pool.currentPlayer?.playWhenReady == false) video.uri else null
            pausedUri != video.uri -> pool.resumeCurrent()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val widthPx = constraints.maxWidth
        val heightPx = constraints.maxHeight

        // Warm the thumbnail cache around the settled page.
        LaunchedEffect(videos, widthPx, heightPx) {
            snapshotFlow { pagerState.settledPage }.collectLatest { page ->
                for (i in (page - PREFETCH_RADIUS)..(page + PREFETCH_RADIUS)) {
                    val video = videos.getOrNull(i) ?: continue
                    thumbnailLoader.enqueue(thumbnailRequest(context, video, widthPx, heightPx))
                }
            }
        }

        VerticalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize().background(Color.Black),
            key = { index -> videos[index].key }, // not id: ids repeat across media types
            beyondViewportPageCount = 0,
            flingBehavior = PagerDefaults.flingBehavior(
                state = pagerState,
                pagerSnapDistance = PagerSnapDistance.atMost(1), // one page per swipe
            ),
        ) { page ->
            val video = videos[page]
            when (video.type) {
                MediaType.PHOTO -> {
                    PhotoPage(
                        item = video,
                        isCurrent = page == pagerState.currentPage,
                        displayMode = displayMode,
                        thumbnailLoader = thumbnailLoader,
                        onToggleUi = onToggleHideUi,
                    )
                    return@VerticalPager
                }
                MediaType.AUDIO -> {
                    val audioPlayer = remember(revision, video.uri, isFastFling) {
                        if (isFastFling) null else pool.getPlayerForUri(video.uri)
                    }
                    AudioPage(
                        item = video,
                        player = audioPlayer,
                        isCurrent = page == pagerState.currentPage,
                        isUserPaused = pausedUri == video.uri,
                        isUiHidden = isUiHidden,
                        thumbnailLoader = thumbnailLoader,
                        onUserPausedChange = { paused -> pausedUri = if (paused) video.uri else null },
                        onRestoreUi = onRestoreUi,
                        seekStep = seekStep,
                        edgeLevels = edgeLevels,
                    )
                    return@VerticalPager
                }
                MediaType.VIDEO -> Unit
            }
            // URI lookup + revision: the right player is found even before prepareWindow reruns after a delete.
            val player = remember(revision, video.uri, isFastFling) {
                if (isFastFling) null else pool.getPlayerForUri(video.uri)
            }
            VideoPlayerSurface(
                video = video,
                player = player,
                isCurrent = page == pagerState.currentPage,
                isUserPaused = pausedUri == video.uri,
                isUiHidden = isUiHidden,
                isSpeed2x = isSpeed2x,
                thumbnailLoader = thumbnailLoader,
                onUserPausedChange = { paused -> pausedUri = if (paused) video.uri else null },
                onRestoreUi = onRestoreUi,
                onSpeed2xChange = onSpeed2xChange,
                seekStep = seekStep,
                displayMode = displayMode,
                edgeLevels = edgeLevels,
            )
        }

        EdgeLevelIndicator(edgeLevels)
        overlay(pagerState)
    }
}

private const val SLIDESHOW_INTERVAL_MS = 4_500L
private const val BACKGROUND_IDLE_STOP_MS = 180_000L
