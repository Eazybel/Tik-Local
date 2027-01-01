package com.localreels.app.player

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import com.localreels.app.model.MediaItem as LocalMedia
import com.localreels.app.model.MediaType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * At most [MAX_PLAYERS] ExoPlayer instances, covering the window [current - 1 .. current + 1], so hardware
 * video decoders are never exhausted by high-resolution local files.
 *
 * - Players are tied to a video URI, not a list index. When a video is deleted or moved and the indices shift,
 *   the already-prepared neighbour is reused as-is, so the feed advances without re-preparing anything.
 * - Players leaving the window are stopped (which releases their codecs) and reused for the next video,
 *   which avoids the cost of constructing a new ExoPlayer on every swipe. They are fully released in [releaseAll].
 *
 * Call everything on the main thread. Compose should read [revision] so it re-fetches
 * [getPlayerForIndex] after each [prepareWindow].
 */
@OptIn(UnstableApi::class)
class ExoPlayerPool(context: Context) {

    private class Slot(val player: ExoPlayer, var uri: Uri? = null, var isVideo: Boolean = true)

    private val appContext = context.applicationContext
    private val slots = ArrayList<Slot>(MAX_PLAYERS)

    private var videos: List<LocalMedia> = emptyList()
    private var currentIndex = -1
    private var currentSlot: Slot? = null

    private var muted = false
    private var looping = true
    private var speed = 1f

    /** Fired on the main thread when the current video finishes. Never fires while looping is on. */
    var onVideoEnded: (() -> Unit)? = null

    private val _revision = MutableStateFlow(0L)

    /** Increments whenever the index-to-player assignment may have changed. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val _playing = MutableStateFlow(false)

    /** True while the current item (video or audio) is actually playing. */
    val playing: StateFlow<Boolean> = _playing.asStateFlow()

    /** The player of the current item, or null (photo page, nothing selected). */
    val currentPlayer: ExoPlayer? get() = currentSlot?.player

    /** Index of the current item in the list last given to [prepareWindow], or -1. */
    val currentIndexValue: Int get() = currentIndex

    /** The current item, or null. */
    val currentItem: LocalMedia? get() = videos.getOrNull(currentIndex)

    private val _keepAwake = MutableStateFlow(false)

    /** True while the current item is a video that is actually playing: the screen should not dim then. */
    val keepAwake: StateFlow<Boolean> = _keepAwake.asStateFlow()

    /**
     * Plays [currentIndex] (`playWhenReady = true`), pre-prepares the previous and next videos paused at frame 0,
     * and stops any player whose video is outside that window.
     *
     * [startPositionMs] only applies when it is greater than zero (e.g. resuming after an app restart). With the
     * default 0 a video that is already playing keeps its position, so calling this again after a list change
     * (favorite toggled, item deleted) never restarts the current video.
     */
    fun prepareWindow(videos: List<LocalMedia>, currentIndex: Int, startPositionMs: Long = 0L) {
        checkMainThread()
        this.videos = videos

        if (currentIndex !in videos.indices) {
            this.currentIndex = -1
            currentSlot = null
            slots.forEach { clear(it) }
            updateKeepAwake()
            bumpRevision()
            return
        }
        this.currentIndex = currentIndex
        currentSlot = null

        // Photos never get a player. Audio shares the same capped pool but is never attached to a surface. When
        // the current item is a photo, only the neighbouring videos/audio stay prepared (paused); nothing plays.
        val wantedIndices = (currentIndex - 1..currentIndex + 1)
            .filter { it in videos.indices && videos[it].type != MediaType.PHOTO }
        val wantedUris = wantedIndices.map { videos[it].uri }

        // 1. Stop players whose video left the window.
        for (slot in slots) {
            val uri = slot.uri ?: continue
            if (uri !in wantedUris) clear(slot)
        }

        // 2. Reuse the player already holding each wanted video, otherwise prepare a free one.
        for (index in wantedIndices) {
            val uri = videos[index].uri
            val isCurrent = index == currentIndex
            var slot = slots.firstOrNull { it.uri == uri }
            val isFresh = slot == null

            if (slot == null) {
                slot = slots.firstOrNull { it.uri == null } ?: createSlot()
                slot.uri = uri
                slot.isVideo = videos[index].type == MediaType.VIDEO
                slot.player.setMediaItem(MediaItem.fromUri(uri), if (isCurrent) startPositionMs else 0L)
                slot.player.prepare()
            } else {
                if (slot.player.playbackState == Player.STATE_IDLE) slot.player.prepare() // retry after an error
                if (isCurrent && startPositionMs > 0L) slot.player.seekTo(startPositionMs)
            }

            if (isCurrent) {
                currentSlot = slot
                slot.player.playWhenReady = true
            } else {
                slot.player.playWhenReady = false
                // A video the user scrolled away from restarts from frame 0 next time.
                if (!isFresh && slot.player.currentPosition != 0L) slot.player.seekTo(0L)
            }
        }
        updateKeepAwake()
        bumpRevision()
    }

    /** The player holding the video at [index], or null if it is outside the current window. */
    fun getPlayerForIndex(index: Int): ExoPlayer? {
        if (index !in (currentIndex - 1)..(currentIndex + 1)) return null
        val item = videos.getOrNull(index) ?: return null
        if (item.type == MediaType.PHOTO) return null
        val uri = item.uri
        return slots.firstOrNull { it.uri == uri }?.player
    }

    /**
     * The player currently holding [uri], regardless of list indices. After an optimistic delete or move the
     * indices shift before [prepareWindow] runs again, but the neighbour's player is already prepared for its
     * URI, so looking it up by URI never returns the wrong player.
     */
    fun getPlayerForUri(uri: Uri): ExoPlayer? = slots.firstOrNull { it.uri == uri }?.player

    fun setMuted(muted: Boolean) {
        this.muted = muted
        slots.forEach { it.player.volume = if (muted) 0f else 1f }
    }

    fun setLooping(loop: Boolean) {
        looping = loop
        slots.forEach { it.player.repeatMode = repeatMode() }
    }

    fun setPlaybackSpeed(speed: Float) {
        require(speed > 0f) { "speed must be positive" }
        this.speed = speed
        slots.forEach { it.player.playbackParameters = PlaybackParameters(speed) }
    }

    /** Pauses everything, e.g. when the app goes to the background. */
    fun pauseAll() {
        slots.forEach { it.player.playWhenReady = false }
        updateKeepAwake()
    }

    /** Resumes the current video, e.g. when the app returns to the foreground. */
    fun resumeCurrent() {
        currentSlot?.player?.playWhenReady = true
        updateKeepAwake()
    }

    /** Releases every player. The pool can be reused afterwards; [prepareWindow] creates new ones on demand. */
    fun releaseAll() {
        checkMainThread()
        slots.forEach { it.player.release() }
        slots.clear()
        currentSlot = null
        _keepAwake.value = false
        _playing.value = false
        currentIndex = -1
        videos = emptyList()
        bumpRevision()
    }

    // ---- internals ----

    private fun createSlot(): Slot {
        check(slots.size < MAX_PLAYERS) { "Pool exhausted" }
        val player = ExoPlayer.Builder(appContext)
            .setLoadControl(
                // Local files read instantly, so small buffers keep memory low with three 4K-capable players.
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(1_500, 5_000, 200, 500)
                    // Hard cap per player: three high-bitrate 4K files could otherwise buffer tens of MB each.
                    .setTargetBufferBytes(TARGET_BUFFER_BYTES)
                    .build()
            )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()

        player.setSeekParameters(SeekParameters.CLOSEST_SYNC) // snap to keyframes: faster seeks and rewinds
        player.repeatMode = repeatMode()
        player.volume = if (muted) 0f else 1f
        player.playbackParameters = PlaybackParameters(speed)

        val slot = Slot(player)
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && slot === currentSlot) onVideoEnded?.invoke()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (slot === currentSlot) updateKeepAwake()
            }
        })
        slots += slot
        return slot
    }

    /** Stops playback (which frees the codecs) and unbinds the video, keeping the instance for reuse. */
    private fun clear(slot: Slot) {
        slot.player.playWhenReady = false
        slot.player.stop()
        slot.player.clearMediaItems()
        slot.uri = null
        if (currentSlot === slot) currentSlot = null
    }

    private fun updateKeepAwake() {
        val slot = currentSlot
        _keepAwake.value = slot != null && slot.isVideo && slot.player.isPlaying
        _playing.value = slot != null && slot.player.isPlaying
    }

    private fun repeatMode() = if (looping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF

    private fun bumpRevision() {
        _revision.value = _revision.value + 1
    }

    private fun checkMainThread() {
        check(Looper.myLooper() == Looper.getMainLooper()) { "ExoPlayerPool must be used on the main thread" }
    }

    private companion object {
        const val MAX_PLAYERS = 3
        const val TARGET_BUFFER_BYTES = 16 * 1024 * 1024
    }
}
