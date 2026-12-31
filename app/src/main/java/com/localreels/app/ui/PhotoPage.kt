package com.localreels.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.crossfade
import com.localreels.app.model.DisplayMode
import com.localreels.app.model.MediaItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val MAX_ZOOM = 6f
private const val DOUBLE_TAP_ZOOM = 2.5f

/**
 * Photo page. No ExoPlayer: Coil decodes straight to a (hardware) bitmap that is drawn through graphicsLayer, so
 * zooming and panning never recompose anything. Pinch and double-tap (1x <-> 2.5x) zoom; a single finger only
 * pans while zoomed, so at 1x vertical swipes reach the pager and scroll the feed as usual.
 */
@Composable
fun PhotoPage(
    item: MediaItem,
    isCurrent: Boolean,
    displayMode: DisplayModeController,
    thumbnailLoader: ImageLoader,
    onToggleUi: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val toggleUi by rememberUpdatedState(onToggleUi)

    // Live gesture state: plain snapshot floats read only in the draw phase (graphicsLayer), never in composition.
    var scale by mutableFloatStateOf(1f)
    var offsetX by mutableFloatStateOf(0f)
    var offsetY by mutableFloatStateOf(0f)

    LaunchedEffect(isCurrent) {
        if (!isCurrent) {
            scale = 1f
            offsetX = 0f
            offsetY = 0f
        }
    }

    val request = remember(item.key) { thumbnailRequest(context, item).newBuilder().crossfade(true).build() }
    val contentScale = if (displayMode.mode == DisplayMode.FIT) ContentScale.Fit else ContentScale.Crop

    // Auto-hiding type badge.
    val badgeAlpha = remember { Animatable(1f) }
    LaunchedEffect(isCurrent) {
        if (isCurrent) {
            badgeAlpha.snapTo(1f)
            delay(BADGE_VISIBLE_MS)
            badgeAlpha.animateTo(0f, tween(300))
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { toggleUi() },
                    onDoubleTap = { pos ->
                        scope.launch {
                            val fromScale = scale
                            val fromX = offsetX
                            val fromY = offsetY
                            val zoomIn = fromScale < 1.05f
                            val toScale = if (zoomIn) DOUBLE_TAP_ZOOM else 1f
                            // Zoom towards the tapped point; zooming out recentres.
                            val centre = Offset(size.width / 2f, size.height / 2f)
                            val target = if (zoomIn) clamp((centre - pos) * (toScale - 1f), toScale, size.width, size.height) else Offset.Zero
                            animate(0f, 1f, animationSpec = tween(220)) { t, _ ->
                                scale = fromScale + (toScale - fromScale) * t
                                offsetX = fromX + (target.x - fromX) * t
                                offsetY = fromY + (target.y - fromY) * t
                            }
                        }
                    },
                )
            }
            .pointerInput(Unit) { photoTransformGestures(
                getScale = { scale },
                getOffset = { Offset(offsetX, offsetY) },
                onChange = { s, o ->
                    scale = s
                    offsetX = o.x
                    offsetY = o.y
                },
            ) },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = request,
            imageLoader = thumbnailLoader,
            contentDescription = item.displayName,
            contentScale = contentScale,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offsetX
                    translationY = offsetY
                },
        )

        Text(
            text = "PHOTO",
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

private const val BADGE_VISIBLE_MS = 1800L

/** Keeps [offset] inside what the zoomed image can reveal. [factor] defaults to scale - 1. */
private fun clamp(offset: Offset, scale: Float, width: Int, height: Int, factor: Float = scale - 1f): Offset {
    val maxX = width * factor / 2f
    val maxY = height * factor / 2f
    return Offset(offset.x.coerceIn(-maxX, maxX), offset.y.coerceIn(-maxY, maxY))
}

/**
 * Two fingers always zoom/pan; one finger pans only while zoomed. At 1x with one finger nothing is consumed, so
 * the pager still gets vertical swipes.
 */
private suspend fun PointerInputScope.photoTransformGestures(
    getScale: () -> Float,
    getOffset: () -> Offset,
    onChange: (scale: Float, offset: Offset) -> Unit,
) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        do {
            val event = awaitPointerEvent()
            val fingers = event.changes.count { it.pressed }
            val scale = getScale()
            if (fingers >= 2 || scale > 1.01f) {
                val zoom = if (fingers >= 2) event.calculateZoom() else 1f
                val pan = event.calculatePan()
                if (zoom != 1f || pan != Offset.Zero) {
                    val newScale = (scale * zoom).coerceIn(1f, MAX_ZOOM)
                    val applied = newScale / scale
                    val centroid = event.calculateCentroid(useCurrent = true) -
                        Offset(size.width / 2f, size.height / 2f)
                    // Keep the point under the fingers fixed while scaling, then follow the pan.
                    val moved = getOffset() * applied + centroid * (1f - applied) + pan
                    val newOffset = if (newScale <= 1.01f) Offset.Zero else clamp(moved, newScale, size.width, size.height)
                    onChange(newScale, newOffset)
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
            }
        } while (event.changes.any { it.pressed })
    }
}
