package com.localreels.app.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.localreels.app.model.MediaItem as LocalMedia
import com.localreels.app.model.MediaType

/**
 * Lock-screen / notification controls for background playback. It owns no player: the session wraps the
 * feed's existing pooled ExoPlayer (see [PlaybackBridge]), so background play costs no extra decoder or memory.
 */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val player = PlaybackBridge.sessionPlayer
        if (player == null) {
            stopSelf() // started after playback was already detached
            return
        }
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        session = MediaSession.Builder(this, player)
            .setId("loopa")
            .apply { open?.let { setSessionActivity(it) } }
            .build()
        PlaybackBridge.onServiceCreated(this)
    }

    /** The feed moved to another item: point the session at the new player and metadata. */
    internal fun swapPlayer(player: Player) {
        session?.player = player
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // The app was swiped away: stop making sound and remove the notification.
        pauseAllPlayersAndStopSelf()
    }

    override fun onDestroy() {
        PlaybackBridge.onServiceDestroyed()
        // Releases only the session; the pooled player belongs to the feed.
        session?.release()
        session = null
        super.onDestroy()
    }
}

/**
 * Connects the feed to [PlaybackService]. The service is started only while an eligible item is playing (audio,
 * or video with Background Play on) and stopped as soon as it isn't, so nothing idles.
 */
object PlaybackBridge {
    @Volatile
    internal var sessionPlayer: Player? = null
        private set

    private var service: PlaybackService? = null
    private var attachedPlayer: Player? = null
    private var attachedKey: String? = null

    /** Set by the feed: +1 = next item, -1 = previous (notification buttons). Main thread. */
    var onSkip: ((Int) -> Unit)? = null

    val isAttached: Boolean get() = sessionPlayer != null

    fun attach(context: Context, player: androidx.media3.exoplayer.ExoPlayer, item: LocalMedia) {
        if (attachedPlayer === player && attachedKey == item.key && sessionPlayer != null) return
        val wrapped = SessionPlayer(player, item) { onSkip?.invoke(it) }
        sessionPlayer = wrapped
        attachedPlayer = player
        attachedKey = item.key
        val running = service
        if (running != null) {
            running.swapPlayer(wrapped)
        } else {
            context.applicationContext.startService(Intent(context.applicationContext, PlaybackService::class.java))
        }
    }

    fun detach(context: Context) {
        if (sessionPlayer == null && service == null) return
        sessionPlayer = null
        attachedPlayer = null
        attachedKey = null
        service = null // a later attach must start a fresh service, not reuse one that is being stopped
        context.applicationContext.stopService(Intent(context.applicationContext, PlaybackService::class.java))
    }

    internal fun onServiceCreated(service: PlaybackService) {
        this.service = service
    }

    internal fun onServiceDestroyed() {
        service = null
    }
}

/**
 * The pooled player as the session sees it: it adds Next/Previous (routed to the feed) and describes the
 * current item for the notification. Everything else is forwarded to the real player.
 */
private class SessionPlayer(
    player: Player,
    private val item: LocalMedia,
    private val skip: (Int) -> Unit,
) : ForwardingPlayer(player) {

    private val metadata: MediaMetadata = MediaMetadata.Builder()
        .setTitle(item.displayName.substringBeforeLast('.'))
        .apply {
            if (item.type == MediaType.AUDIO) {
                setArtist(item.artist)
                setAlbumTitle(item.album)
                setArtworkUri(item.albumArtUri)
            }
        }
        .build()

    override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon()
        .addAll(
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_GET_METADATA,
        )
        .build()

    override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)

    override fun getMediaMetadata(): MediaMetadata = metadata
    override fun hasNextMediaItem(): Boolean = true
    override fun hasPreviousMediaItem(): Boolean = true
    override fun seekToNext() = skip(1)
    override fun seekToNextMediaItem() = skip(1)
    override fun seekToPrevious() = skip(-1)
    override fun seekToPreviousMediaItem() = skip(-1)
}
