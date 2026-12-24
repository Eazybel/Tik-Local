package com.localreels.app.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.localreels.app.data.PreferencesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The persisted fast-seek step (5/10/15/30 s), shared by the seek button and double-tap skipping.
 *
 * [seconds] is snapshot state, but only the seek button composes against it. Nobody above it (feed, pager,
 * overlay) reads it, and the gestures read it inside pointer callbacks, so changing the step never recomposes them.
 */
@Stable
class SeekStepController(context: Context) {
    private val prefs = PreferencesManager(context.applicationContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var seconds by mutableIntStateOf(PreferencesManager.DEFAULT_SEEK_STEP)
        private set

    init {
        scope.launch { seconds = prefs.seekStepSeconds.first() }
    }

    val millis: Long get() = seconds * 1000L

    /** 5 -> 10 -> 15 -> 30 -> 5. Returns the new step. */
    fun cycle(): Int {
        val steps = PreferencesManager.SEEK_STEPS
        val next = steps[(steps.indexOf(seconds) + 1) % steps.size]
        seconds = next
        scope.launch { prefs.setSeekStepSeconds(next) }
        return next
    }
}

@Composable
fun rememberSeekStepController(): SeekStepController {
    val context = LocalContext.current
    return remember(context) { SeekStepController(context) }
}
