package com.localreels.app.ui

import android.os.SystemClock
import androidx.compose.animation.core.animateDpAsState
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
    videoId: Long,
    fallbackDurationMs: Long,
    modifier: Modifier = Modifier,
    active: Boolean = true,
) {
    var positionMs by remember(player, videoId) { mutableLongStateOf(player?.currentPosition ?: 0L) }
    var durationMs by remember(player, videoId) { mutableLongStateOf(fallbackDurationMs) }
    var dragFraction by remember(player, videoId) { mutableStateOf<Float?>(null) }
    val lastSeekAt = remember(player, videoId) { LongArray(1) }

    LaunchedEffect(player, videoId, active) {
        if (player == null || !active) return@LaunchedEffect
        while (isActive) {
            if (dragFraction == null) {
                positionMs = player.currentPosition.coerceAtLeast(0L)
                val duration = player.duration
                if (duration != C.TIME_UNSET && duration > 0L) durationMs = duration
            }
            delay(POLL_INTERVAL_MS)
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
        Text(
            text = "${formatDuration(shownPositionMs)} / ${formatDuration(duration)}",
            style = TextStyle(
                color = Color.White.copy(alpha = 0.9f),
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                fontFeatureSettings = "tnum",
            ),
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .align(Alignment.Start),
        )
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
