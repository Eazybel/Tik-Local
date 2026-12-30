package com.localreels.app.ui

import android.os.SystemClock
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

private const val POLL_INTERVAL_MS = 100L
private const val IDLE_POLL_INTERVAL_MS = 250L // paused or buffering: nothing moves, so poll less
private const val LIVE_SEEK_THROTTLE_MS = 80L

/**
 * Scrubber that owns its own clock. It polls [player] every 100 ms into state that only this composable reads,
 * so the position ticking never recomposes the feed. Polling stops while the user drags (the finger is the
 * source of truth) and while [active] is false (UI hidden). A paused video changes no state, so it costs nothing.
 *
 * Dragging seeks live (throttled) so the video scrubs under the finger; release makes the final exact seek.
 */
@OptIn(ExperimentalMaterial3Api::class) // custom thumb/track slots on Slider
@Composable
fun IsolatedSeekBar(
    player: ExoPlayer?,
    videoKey: String,
    fallbackDurationMs: Long,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    playbackSpeed: PlaybackSpeedController? = null,
) {
    var positionMs by remember(player, videoKey) { mutableLongStateOf(player?.currentPosition ?: 0L) }
    var durationMs by remember(player, videoKey) { mutableLongStateOf(fallbackDurationMs) }
    var dragFraction by remember(player, videoKey) { mutableStateOf<Float?>(null) }
    val lastSeekAt = remember(player, videoKey) { LongArray(1) }

    LaunchedEffect(player, videoKey, active) {
        if (player == null || !active) return@LaunchedEffect
        while (isActive) {
            if (dragFraction == null) {
                positionMs = player.currentPosition.coerceAtLeast(0L)
                val duration = player.duration
                if (duration != C.TIME_UNSET && duration > 0L) durationMs = duration
            }
            delay(if (player.isPlaying) POLL_INTERVAL_MS else IDLE_POLL_INTERVAL_MS)
        }
    }

    val duration = durationMs.coerceAtLeast(1L)
    val fraction = (dragFraction ?: (positionMs.toFloat() / duration)).coerceIn(0f, 1f)
    val shownPositionMs = dragFraction?.let { (it * duration).toLong() } ?: positionMs
    val enabled = active && player != null
    val thumbSize by animateDpAsState(if (dragFraction != null) 16.dp else 10.dp, label = "thumbSize")

    val colors = SliderDefaults.colors(
        thumbColor = Color.White,
        activeTrackColor = Color.White,
        inactiveTrackColor = Color.White.copy(alpha = 0.28f),
        disabledThumbColor = Color.White.copy(alpha = 0.5f),
        disabledActiveTrackColor = Color.White.copy(alpha = 0.5f),
        disabledInactiveTrackColor = Color.White.copy(alpha = 0.16f),
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .height(OverlayMetrics.SeekBarHeight),
    ) {
        Slider(
            value = fraction,
            onValueChange = { value ->
                dragFraction = value
                val now = SystemClock.uptimeMillis()
                if (player != null && now - lastSeekAt[0] >= LIVE_SEEK_THROTTLE_MS) {
                    lastSeekAt[0] = now
                    player.seekTo((value * duration).toLong())
                }
            },
            onValueChangeFinished = {
                val value = dragFraction
                if (value != null && player != null) {
                    val target = (value * duration).toLong()
                    player.seekTo(target)
                    positionMs = target
                }
                dragFraction = null
            },
            enabled = enabled,
            colors = colors,
            modifier = Modifier.padding(horizontal = 8.dp),
            thumb = {
                Box(
                    Modifier
                        .size(thumbSize)
                        .background(if (enabled) Color.White else Color.White.copy(alpha = 0.5f), CircleShape)
                )
            },
            track = { sliderState ->
                SliderDefaults.Track(
                    sliderState = sliderState,
                    modifier = Modifier.height(3.dp),
                    enabled = enabled,
                    colors = colors,
                    thumbTrackGapSize = 0.dp,
                    drawStopIndicator = null,
                )
            },
        )
        // Rebuilt only when a displayed second changes, not on every 100 ms poll.
        val shownSeconds = shownPositionMs / 1000L
        val durationSeconds = duration / 1000L
        val label = remember(shownSeconds, durationSeconds) {
            "${formatDuration(shownSeconds * 1000L)} / ${formatDuration(durationSeconds * 1000L)}"
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(TIME_ROW_HEIGHT)
                .padding(start = 20.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = TextStyle(
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    fontFeatureSettings = "tnum",
                ),
            )
            Spacer(Modifier.weight(1f))
            if (playbackSpeed != null) {
                SpeedButton(
                    speed = playbackSpeed.speed,
                    enabled = enabled,
                    onCycle = playbackSpeed::cycle,
                    onReset = playbackSpeed::reset,
                )
            }
        }
    }
}

/** "MM:SS", or "H:MM:SS" from an hour up. Locale-independent so the digits stay tabular. */
internal fun formatDuration(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1000L
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

private val TIME_ROW_HEIGHT = 32.dp

/**
 * Speed pill. Tap cycles 1x -> 1.5x -> 2x -> 3x; long-press snaps back to 1x. Subtle at 1x, cyan when faster.
 * Its state is local to the seek bar, so neither gesture recomposes anything above it.
 */
@Composable
private fun SpeedButton(
    speed: Float,
    enabled: Boolean,
    onCycle: () -> Unit,
    onReset: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    var pressed by remember { mutableStateOf(false) }
    val scale = animateFloatAsState(if (pressed) 0.92f else 1f, label = "speedScale")
    val latestCycle by rememberUpdatedState(onCycle)
    val latestReset by rememberUpdatedState(onReset)
    val boosted = speed > 1f
    val shape = RoundedCornerShape(50)

    Box(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
                alpha = if (enabled) 1f else 0.5f
            }
            .height(28.dp)
            .clip(shape)
            .background(if (boosted) SpeedAccent.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.42f))
            .border(
                width = if (boosted) 1.dp else 0.5.dp,
                color = if (boosted) SpeedAccent else Color.White.copy(alpha = 0.14f),
                shape = shape,
            )
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    onLongPress = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        latestReset()
                    },
                    onTap = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        latestCycle()
                    },
                )
            }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = speedLabel(speed),
            style = TextStyle(
                color = if (boosted) SpeedAccent else Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
            ),
        )
    }
}

private val SpeedAccent = Color(0xFF25F4EE)

private fun speedLabel(speed: Float): String =
    if (speed % 1f == 0f) "${speed.toInt()}x" else "${speed}x"
