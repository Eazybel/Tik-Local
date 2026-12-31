package com.localreels.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.crossfade
import com.localreels.app.model.MediaItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Audio page: album art (or a minimal vinyl), title, artist and album. Playback uses the shared capped pool but
 * no PlayerView or surface is ever attached. Tap pauses, double-tap skips by the seek step, and the right edge
 * adjusts volume. The seekbar, speed button and playback mode live in the shared overlay.
 */
@Composable
fun AudioPage(
    item: MediaItem,
    player: ExoPlayer?,
    isCurrent: Boolean,
    isUserPaused: Boolean,
    isUiHidden: Boolean,
    thumbnailLoader: ImageLoader,
    onUserPausedChange: (paused: Boolean) -> Unit,
    onRestoreUi: () -> Unit,
    seekStep: SeekStepController,
    edgeLevels: EdgeLevelsController,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val currentPlayer by rememberUpdatedState(player)
    val uiHidden by rememberUpdatedState(isUiHidden)
    val restoreUi by rememberUpdatedState(onRestoreUi)
    val pausedChange by rememberUpdatedState(onUserPausedChange)
    val currentPage by rememberUpdatedState(isCurrent)

    val skipAlpha = remember { Animatable(0f) }
    var skipLabel by remember { mutableStateOf("") }
    var skipForward by remember { mutableStateOf(true) }
    var skipJob by remember { mutableStateOf<Job?>(null) }

    val badgeAlpha = remember { Animatable(1f) }
    LaunchedEffect(isCurrent) {
        if (isCurrent) {
            badgeAlpha.snapTo(1f)
            delay(1800)
            badgeAlpha.animateTo(0f, tween(300))
        }
    }

    val hasArt = item.albumArtUri != null
    val request = remember(item.key) { thumbnailRequest(context, item).newBuilder().crossfade(true).build() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { offset ->
                        val p = currentPlayer
                        if (p != null && currentPage && !uiHidden) {
                            val forward = offset.x >= size.width / 2f
                            val stepMs = seekStep.millis
                            val duration = p.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: item.durationMs
                            p.seekTo(
                                (p.currentPosition + if (forward) stepMs else -stepMs)
                                    .coerceIn(0L, duration.coerceAtLeast(1L)),
                            )
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            skipForward = forward
                            skipLabel = if (forward) "${seekStep.seconds}s >>" else "<< ${seekStep.seconds}s"
                            skipJob?.cancel()
                            skipJob = scope.launch {
                                skipAlpha.snapTo(1f)
                                delay(450)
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
            .edgeLevelSwipes(edgeLevels, brightnessEnabled = false),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 32.dp)) {
            Box(Modifier.size(260.dp), contentAlignment = Alignment.Center) {
                Vinyl(Modifier.size(240.dp))
                if (hasArt) {
                    AsyncImage(
                        model = request,
                        imageLoader = thumbnailLoader,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(20.dp)),
                    )
                }
            }
            Text(
                text = item.displayName.substringBeforeLast('.'),
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 24.dp),
            )
            item.artist?.let {
                Text(
                    text = it,
                    color = Color.White.copy(alpha = 0.75f),
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            item.album?.let {
                Text(
                    text = it,
                    color = Color.White.copy(alpha = 0.5f),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }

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
                modifier = Modifier.size(72.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = "Paused", tint = Color.White, modifier = Modifier.size(44.dp))
            }
        }

        Text(
            text = "AUDIO",
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = 16.dp, top = 108.dp)
                .graphicsLayer { alpha = badgeAlpha.value }
                .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/** Pure-black minimal vinyl, drawn once; no animation while idle. */
@Composable
private fun Vinyl(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension / 2f
        drawCircle(Color(0xFF101014), radius = r, center = c)
        listOf(0.92f, 0.82f, 0.72f, 0.62f).forEach {
            drawCircle(Color.White.copy(alpha = 0.06f), radius = r * it, center = c, style = Stroke(width = 1.5f))
        }
        drawCircle(Color(0xFFFF2D55).copy(alpha = 0.85f), radius = r * 0.3f, center = c)
        drawCircle(Color.Black, radius = r * 0.05f, center = c)
    }
}
