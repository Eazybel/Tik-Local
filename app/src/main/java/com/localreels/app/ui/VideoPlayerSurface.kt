@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.localreels.app.ui

import android.content.Context
import android.view.LayoutInflater
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.video.VideoFrameDecoder
import coil3.video.videoFrameMillis
import com.localreels.app.R
import com.localreels.app.model.DisplayMode
import com.localreels.app.model.MediaItem
import com.localreels.app.model.MediaType
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One shared loader so the feed's prefetched thumbnails hit the same memory cache as every page. */
@Composable
fun rememberThumbnailLoader(): ImageLoader {
    val context = LocalContext.current
    return remember(context) {
        ImageLoader.Builder(context)
            .components { add(VideoFrameDecoder.Factory()) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.25).build() }
            .build()
    }
}

/**
 * First-frame thumbnail request. The explicit cache key makes a prefetch (sized to the screen) and the on-screen
 * [AsyncImage] share one cache entry. Pass [width] and [height] only for prefetching.
 */
internal fun thumbnailRequest(context: Context, video: MediaItem, width: Int = 0, height: Int = 0): ImageRequest =
    ImageRequest.Builder(context)
        // Videos: first frame. Photos: the image itself. Audio: embedded album art (null when there is none).
        .data(if (video.type == MediaType.AUDIO) video.albumArtUri else video.uri)
        .memoryCacheKey("thumb:${video.key}") // ids repeat across media types, URIs don't
        .apply {
            if (video.type == MediaType.VIDEO) videoFrameMillis(0L)
            if (width > 0 && height > 0) size(width, height)
        }
        .build()

/**
 * One feed page: a SurfaceView-backed [PlayerView] with the first-frame thumbnail layered on top of it, fading
 * out once a frame is rendered. (A SurfaceView punches a hole through the window, so anything placed beneath
 * it would never be visible.) With no [player] only the thumbnail is shown, which keeps fast flings cheap.
 *
 * Gestures: tap toggles pause (or restores the UI when it is hidden); press-and-hold plays at 2x until release.
 */
@Composable
fun VideoPlayerSurface(
    video: MediaItem,
    player: ExoPlayer?,
    isCurrent: Boolean,
    isUserPaused: Boolean,
    isUiHidden: Boolean,
    isSpeed2x: Boolean,
    thumbnailLoader: ImageLoader,
    onUserPausedChange: (paused: Boolean) -> Unit,
    onRestoreUi: () -> Unit,
    onSpeed2xChange: (active: Boolean) -> Unit,
    seekStep: SeekStepController,
    displayMode: DisplayModeController,
    edgeLevels: EdgeLevelsController,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current

    // ---- thumbnail crossfade ----
    var firstFrameRendered by remember(player) { mutableStateOf(false) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                firstFrameRendered = true
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) firstFrameRendered = true
            }
        }
        player?.addListener(listener)
        if (player != null && player.playbackState == Player.STATE_READY && player.isPlaying) {
            firstFrameRendered = true
        }
        onDispose { player?.removeListener(listener) }
    }
    // Safety net for a paused, already-rendered player that never fires the event after being re-attached.
    LaunchedEffect(player) {
        if (player != null) {
            delay(FIRST_FRAME_FALLBACK_MS)
            if (player.playbackState == Player.STATE_READY) firstFrameRendered = true
        }
    }
    val videoShowing = player != null && firstFrameRendered
    val thumbnailAlpha = animateFloatAsState(
        targetValue = if (videoShowing) 0f else 1f,
        animationSpec = if (videoShowing) tween(durationMillis = 160) else snap(),
        label = "thumbnailAlpha",
    )

    // ---- gestures ----
    val currentPlayer by rememberUpdatedState(player)
    val uiHidden by rememberUpdatedState(isUiHidden)
    val restoreUi by rememberUpdatedState(onRestoreUi)
    val pausedChange by rememberUpdatedState(onUserPausedChange)
    val speedChange by rememberUpdatedState(onSpeed2xChange)
    val currentPage by rememberUpdatedState(isCurrent)

    // Double-tap skip feedback. All of it lives in this page; the alpha is animated in the draw phase, so
    // showing the indicator never recomposes the feed.
    val scope = rememberCoroutineScope()
    val skipAlpha = remember { Animatable(0f) }
    var skipLabel by remember { mutableStateOf("") }
    var skipForward by remember { mutableStateOf(true) }
    var skipJob by remember { mutableStateOf<Job?>(null) }
    var speedHeld by remember { mutableStateOf(false) }

    // If the page leaves composition mid-hold, never leave the feed stuck at 2x.
    DisposableEffect(Unit) {
        onDispose { if (speedHeld) speedChange(false) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        tryAwaitRelease() // returns on finger up or when the pager takes over the gesture
                        if (speedHeld) {
                            speedHeld = false
                            speedChange(false)
                        }
                    },
                    onLongPress = {
                        speedHeld = true
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        speedChange(true)
                    },
                    onDoubleTap = { offset ->
                        val p = currentPlayer
                        if (p != null && currentPage && !uiHidden) {
                            val forward = offset.x >= size.width / 2f
                            val stepMs = seekStep.millis
                            val duration = p.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: video.durationMs
                            val target = (p.currentPosition + if (forward) stepMs else -stepMs)
                                .coerceIn(0L, duration.coerceAtLeast(1L))
                            p.seekTo(target)
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            skipForward = forward
                            skipLabel = if (forward) "${seekStep.seconds}s >>" else "<< ${seekStep.seconds}s"
                            skipJob?.cancel()
                            skipJob = scope.launch {
                                skipAlpha.snapTo(1f)
                                delay(SKIP_HOLD_MS)
                                skipAlpha.animateTo(0f, tween(250))
                            }
                        }
                    },
                    onTap = {
                        val p = currentPlayer
                        when {
                            uiHidden -> restoreUi()
                            p != null -> {
                                val wasPlaying = p.playWhenReady
                                p.playWhenReady = !wasPlaying
                                pausedChange(wasPlaying)
                            }
                        }
                    },
                )
            }
            // Innermost, so it sees a drag first: edge swipes adjust brightness / volume, the centre stays the pager's.
            .edgeLevelSwipes(edgeLevels, brightnessEnabled = true),
    ) {
        if (player != null) {
            AndroidView(
                factory = { ctx ->
                    LayoutInflater.from(ctx).inflate(R.layout.view_player_surface, null, false) as PlayerView
                },
                update = { view ->
                    if (view.player !== player) view.player = player
                    val resize = displayMode.resizeMode()
                    if (view.resizeMode != resize) view.resizeMode = resize
                },
                onRelease = { view -> view.player = null },
                modifier = Modifier.fillMaxSize(),
            )
        }

        AsyncImage(
            model = remember(video.key) { thumbnailRequest(context, video) },
            contentDescription = null,
            imageLoader = thumbnailLoader,
            contentScale = when (displayMode.mode) {
                DisplayMode.FIT -> ContentScale.Fit
                DisplayMode.CROP -> ContentScale.Crop
                DisplayMode.FILL -> ContentScale.FillBounds
            },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = thumbnailAlpha.value },
        )

        if (skipLabel.isNotEmpty()) {
            Text(
                text = skipLabel,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(if (skipForward) Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(horizontal = 32.dp)
                    .graphicsLayer { alpha = skipAlpha.value }
                    .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(50))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }

        AnimatedVisibility(
            visible = isCurrent && isUserPaused,
            modifier = Modifier.align(Alignment.Center),
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(120)),
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = "Paused",
                    tint = Color.White,
                    modifier = Modifier.size(44.dp),
                )
            }
        }

        AnimatedVisibility(
            visible = isCurrent && isSpeed2x,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                // Sits under the overlay's top bar, or near the top edge when the UI is hidden.
                .padding(top = if (isUiHidden) 12.dp else 108.dp),
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(120)),
        ) {
            Text(
                text = "2x >>",
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

private const val FIRST_FRAME_FALLBACK_MS = 500L
private const val SKIP_HOLD_MS = 450L
