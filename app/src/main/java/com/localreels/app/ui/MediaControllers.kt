package com.localreels.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.localreels.app.data.PreferencesManager
import com.localreels.app.model.DisplayMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** The persisted Fit / Crop / Fill choice. Only the display pill and the media pages read [mode]. */
@Stable
class DisplayModeController(context: Context) {
    private val prefs = PreferencesManager(context.applicationContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var mode by mutableStateOf(DisplayMode.FIT)
        private set

    init {
        scope.launch { mode = prefs.displayMode.first() }
    }

    /** Video: Fit -> Crop -> Fill. Photos: Fit <-> Crop (fill would stretch them). */
    fun cycle(isPhoto: Boolean) {
        val next = if (isPhoto) {
            if (mode == DisplayMode.FIT) DisplayMode.CROP else DisplayMode.FIT
        } else {
            mode.next()
        }
        mode = next
        scope.launch { prefs.setDisplayMode(next) }
    }
}

@Composable
fun rememberDisplayModeController(): DisplayModeController {
    val context = LocalContext.current
    return remember(context) { DisplayModeController(context) }
}

/** Photo slideshow on/off. A coroutine in the feed pager advances the page; this is just the switch. */
@Stable
class SlideshowController {
    var running by mutableStateOf(false)
        private set

    fun toggle() {
        running = !running
    }

    fun stop() {
        running = false
    }
}

/**
 * Brightness (this window only, never the system setting) and music volume, driven by edge swipes.
 * The indicator state is read only by [EdgeLevelIndicator], so dragging never recomposes the feed.
 */
@Stable
class EdgeLevelsController(context: Context) {
    enum class Kind { BRIGHTNESS, VOLUME }

    private val appContext = context.applicationContext
    private val activity: Activity? = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<Activity>()
        .firstOrNull()
    private val audio = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    var indicatorKind by mutableStateOf(Kind.VOLUME)
        private set
    var indicatorLevel by mutableFloatStateOf(0f)
        private set

    /** Non-null while a drag is locked onto an edge; drives the highlight bar along that edge. */
    var dragKind by mutableStateOf<Kind?>(null)

    /** Bumped on every adjustment; the indicator fades out a moment after it stops changing. */
    var tick by mutableIntStateOf(0)
        private set

    private var level = 0f

    /** Starts a drag: reads the current level and returns it. */
    fun begin(kind: Kind): Float {
        level = when (kind) {
            Kind.BRIGHTNESS -> {
                val window = activity?.window?.attributes?.screenBrightness ?: -1f
                if (window >= 0f) {
                    window
                } else {
                    Settings.System.getInt(appContext.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
                }
            }
            Kind.VOLUME -> {
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                audio.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat()
            }
        }
        return level
    }

    fun adjust(kind: Kind, delta: Float) {
        level = (level + delta).coerceIn(if (kind == Kind.BRIGHTNESS) MIN_BRIGHTNESS else 0f, 1f)
        when (kind) {
            Kind.BRIGHTNESS -> activity?.window?.let { window ->
                window.attributes = window.attributes.apply { screenBrightness = level }
            }
            Kind.VOLUME -> {
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, (level * max).roundToInt(), 0)
            }
        }
        indicatorKind = kind
        indicatorLevel = level
        tick++
    }

    private companion object {
        const val MIN_BRIGHTNESS = 0.02f
    }
}

@Composable
fun rememberEdgeLevelsController(): EdgeLevelsController {
    val context = LocalContext.current
    return remember(context) { EdgeLevelsController(context) }
}

/**
 * Left edge: brightness (when [brightnessEnabled]). Right edge: volume. Only a vertical drag that starts in the
 * outer 9% of the screen (and not near the very top or bottom) is claimed; everything else, including every
 * drag that starts in the centre, is left alone for the pager.
 */
internal fun Modifier.edgeLevelSwipes(controller: EdgeLevelsController, brightnessEnabled: Boolean): Modifier =
    pointerInput(controller, brightnessEnabled) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val w = size.width.toFloat()
            val h = size.height.toFloat()
            val x = down.position.x
            val y = down.position.y
            if (y < h * 0.18f || y > h * 0.82f) return@awaitEachGesture
            val kind = when {
                x > w * 0.91f -> EdgeLevelsController.Kind.VOLUME
                brightnessEnabled && x < w * 0.09f -> EdgeLevelsController.Kind.BRIGHTNESS
                else -> return@awaitEachGesture
            }
            // Must be the normal touch slop: the pager claims a vertical drag at exactly that distance, so any larger
            // threshold would always lose to it. Instead the drag must be almost purely vertical to lock; taps and
            // diagonal grazes fall through to the pager.
            val slop = viewConfiguration.touchSlop
            var totalX = 0f
            var totalY = 0f
            var locked = false
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed || event.changes.size > 1) break
                    if (!locked && change.isConsumed) break
                    val delta = change.positionChange()
                    if (!locked) {
                        totalX += delta.x
                        totalY += delta.y
                        when {
                            abs(totalY) > slop && abs(totalY) > abs(totalX) * 3f -> {
                                locked = true
                                controller.begin(kind)
                                controller.dragKind = kind
                            }
                            abs(totalX) > slop -> break
                            else -> continue
                        }
                    }
                    change.consume()
                    controller.adjust(kind, -delta.y / (h * 0.6f))
                }
            } finally {
                controller.dragKind = null
            }
        }
    }

/** Translucent vertical level pill that follows the edge being swiped; fades out on its own. */
@Composable
fun EdgeLevelIndicator(controller: EdgeLevelsController, modifier: Modifier = Modifier) {
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(controller.tick) {
        if (controller.tick > 0) {
            alpha.snapTo(1f)
            delay(700)
            alpha.animateTo(0f)
        }
    }
    val dragging = controller.dragKind
    if (controller.tick == 0 && dragging == null) return
    val isBrightness = controller.indicatorKind == EdgeLevelsController.Kind.BRIGHTNESS
    Box(modifier.fillMaxSize()) {
        // Subtle highlight along the edge being dragged, so it is clear the swipe is adjusting a level.
        if (dragging != null) {
            Box(
                modifier = Modifier
                    .align(if (dragging == EdgeLevelsController.Kind.BRIGHTNESS) Alignment.CenterStart else Alignment.CenterEnd)
                    .fillMaxHeight(0.64f)
                    .width(3.dp)
                    .background(Color.White.copy(alpha = 0.45f), RoundedCornerShape(2.dp)),
            )
        }
        Box(
            modifier = Modifier
                .align(if (isBrightness) Alignment.CenterStart else Alignment.CenterEnd)
                .padding(horizontal = 28.dp)
                .graphicsLayer { this.alpha = alpha.value }
                .width(44.dp)
                .fillMaxHeight(0.28f)
                .clip(RoundedCornerShape(22.dp))
                .background(Color.Black.copy(alpha = 0.55f)),
        ) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(controller.indicatorLevel.coerceIn(0.04f, 1f))
                    .background(Color.White.copy(alpha = 0.85f)),
            )
            Icon(
                imageVector = if (isBrightness) Icons.Filled.BrightnessMedium else Icons.AutoMirrored.Filled.VolumeUp,
                contentDescription = null,
                tint = Color.Black.copy(alpha = 0.7f),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
                    .size(22.dp),
            )
        }
    }
}

/** PlayerView resize mode for the current choice. */
internal fun DisplayModeController.resizeMode(): Int = when (mode) {
    DisplayMode.FIT -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
    DisplayMode.CROP -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    DisplayMode.FILL -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
}

/** Persisted "keep a video's audio playing when the screen turns off" switch (audio files always do). */
@Stable
class BackgroundPlayController(context: Context) {
    private val prefs = PreferencesManager(context.applicationContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var enabled by mutableStateOf(false)
        private set

    init {
        scope.launch { enabled = prefs.backgroundPlay.first() }
    }

    fun toggle() {
        enabled = !enabled
        val value = enabled
        scope.launch { prefs.setBackgroundPlay(value) }
    }
}

@Composable
fun rememberBackgroundPlayController(): BackgroundPlayController {
    val context = LocalContext.current
    return remember(context) { BackgroundPlayController(context) }
}
