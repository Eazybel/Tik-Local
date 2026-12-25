package com.localreels.app.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.localreels.app.data.PreferencesManager
import com.localreels.app.player.ExoPlayerPool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The persisted hands-free speed (1x / 1.5x / 2x / 3x), applied straight to the player pool.
 *
 * [speed] is snapshot state that only the speed button composes against; the feed never reads it. Holding the
 * screen for 2x goes through [setHeld], which overrides the pool speed and restores [speed] on release.
 */
@Stable
class PlaybackSpeedController(context: Context, private val pool: ExoPlayerPool) {
    private val prefs = PreferencesManager(context.applicationContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var held = false

    var speed by mutableFloatStateOf(1f)
        private set

    init {
        scope.launch {
            speed = prefs.playbackSpeed.first()
            applyToPool()
        }
    }

    /** 1x -> 1.5x -> 2x -> 3x -> 1x. */
    fun cycle() {
        val speeds = PreferencesManager.SPEEDS
        set(speeds[(speeds.indexOf(speed) + 1) % speeds.size])
    }

    fun reset() = set(1f)

    /** Press-and-hold 2x on the video: plays at 2x while [active], then returns to the selected speed. */
    fun setHeld(active: Boolean) {
        held = active
        applyToPool()
    }

    private fun set(newSpeed: Float) {
        speed = newSpeed
        applyToPool()
        scope.launch { prefs.setPlaybackSpeed(newSpeed) }
    }

    private fun applyToPool() = pool.setPlaybackSpeed(if (held) HOLD_SPEED else speed)

    private companion object {
        const val HOLD_SPEED = 2f
    }
}

@Composable
fun rememberPlaybackSpeedController(pool: ExoPlayerPool): PlaybackSpeedController {
    val context = LocalContext.current
    return remember(context, pool) { PlaybackSpeedController(context, pool) }
}
