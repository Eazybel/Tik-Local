package com.localreels.app.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.localreels.app.model.DisplayMode
import com.localreels.app.model.MediaFilter
import com.localreels.app.model.PlaybackMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.playerDataStore by preferencesDataStore(name = "player_prefs")

class PreferencesManager(context: Context) {

    private val store = context.applicationContext.playerDataStore

    private object Keys {
        val SELECTED_FOLDER = stringPreferencesKey("selected_folder")
        val LAST_VIDEO_URI = stringPreferencesKey("last_video_uri")
        val LAST_POSITION_MS = longPreferencesKey("last_position_ms")
        val IS_MUTED = booleanPreferencesKey("is_muted")
        val IS_LOOPING = booleanPreferencesKey("is_looping") // legacy, only read to migrate to PLAYBACK_MODE
        val PLAYBACK_MODE = stringPreferencesKey("playback_mode")
        val SEEK_STEP_SECONDS = intPreferencesKey("seek_step_seconds")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val MEDIA_FILTER = stringPreferencesKey("media_filter")
        val DISPLAY_MODE = stringPreferencesKey("display_mode")
        val BACKGROUND_PLAY = booleanPreferencesKey("background_play")
        val PINNED_FOLDERS = stringPreferencesKey("pinned_folders") // ordered, '\n'-separated
        val FAVORITE_URIS = stringSetPreferencesKey("favorite_uris")
        val TRASHED_URIS = stringSetPreferencesKey("trashed_uris")
    }

    private val data: Flow<Preferences> = store.data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }

    // ---- Selected folder (null = all folders) ----
    val selectedFolder: Flow<String?> = data.map { it[Keys.SELECTED_FOLDER] }.distinctUntilChanged()

    suspend fun setSelectedFolder(relativePath: String?) {
        store.edit { prefs ->
            if (relativePath == null) {
                prefs.remove(Keys.SELECTED_FOLDER)
            } else {
                prefs[Keys.SELECTED_FOLDER] = relativePath
            }
        }
    }

    // ---- Last watched video and position ----
    val lastVideoUri: Flow<String?> = data.map { it[Keys.LAST_VIDEO_URI] }.distinctUntilChanged()
    val lastPositionMs: Flow<Long> = data.map { it[Keys.LAST_POSITION_MS] ?: 0L }.distinctUntilChanged()

    /** Saves URI and position in one atomic write. */
    suspend fun saveLastPlayback(videoUri: String, positionMs: Long) {
        store.edit { prefs ->
            prefs[Keys.LAST_VIDEO_URI] = videoUri
            prefs[Keys.LAST_POSITION_MS] = positionMs.coerceAtLeast(0L)
        }
    }

    // ---- Mute and loop (looping defaults to on, like a short-video feed) ----
    val isMuted: Flow<Boolean> = data.map { it[Keys.IS_MUTED] ?: false }.distinctUntilChanged()

    suspend fun setMuted(muted: Boolean) {
        store.edit { it[Keys.IS_MUTED] = muted }
    }

    /** Defaults to REPEAT_ONE; installs that only have the old loop flag migrate from it. */
    val playbackMode: Flow<PlaybackMode> = data.map { prefs ->
        prefs[Keys.PLAYBACK_MODE]?.let { name -> PlaybackMode.entries.firstOrNull { it.name == name } }
            ?: if (prefs[Keys.IS_LOOPING] == false) PlaybackMode.ORDER else PlaybackMode.REPEAT_ONE
    }.distinctUntilChanged()

    suspend fun setPlaybackMode(mode: PlaybackMode) {
        store.edit { it[Keys.PLAYBACK_MODE] = mode.name }
    }

    // ---- Fast-seek step (5, 10, 15 or 30 seconds) ----
    val seekStepSeconds: Flow<Int> = data.map { prefs ->
        prefs[Keys.SEEK_STEP_SECONDS]?.takeIf { it in SEEK_STEPS } ?: DEFAULT_SEEK_STEP
    }.distinctUntilChanged()

    suspend fun setSeekStepSeconds(seconds: Int) {
        if (seconds !in SEEK_STEPS) return
        store.edit { it[Keys.SEEK_STEP_SECONDS] = seconds }
    }

    // ---- Hands-free playback speed (1x, 1.5x, 2x, 3x) ----
    val playbackSpeed: Flow<Float> = data.map { prefs ->
        prefs[Keys.PLAYBACK_SPEED]?.takeIf { it in SPEEDS } ?: 1f
    }.distinctUntilChanged()

    suspend fun setPlaybackSpeed(speed: Float) {
        if (speed !in SPEEDS) return
        store.edit { it[Keys.PLAYBACK_SPEED] = speed }
    }

    // ---- Media filter. Defaults to VIDEO so an upgraded install keeps showing exactly what it showed before ----
    val mediaFilter: Flow<MediaFilter> = data.map { prefs ->
        prefs[Keys.MEDIA_FILTER]?.let { name -> MediaFilter.entries.firstOrNull { it.name == name } } ?: MediaFilter.VIDEO
    }.distinctUntilChanged()

    suspend fun setMediaFilter(filter: MediaFilter) {
        store.edit { it[Keys.MEDIA_FILTER] = filter.name }
    }

    // ---- Video aspect mode (Fit / Crop / Fill); photos use Fit and Crop ----
    val displayMode: Flow<DisplayMode> = data.map { prefs ->
        prefs[Keys.DISPLAY_MODE]?.let { name -> DisplayMode.entries.firstOrNull { it.name == name } } ?: DisplayMode.FIT
    }.distinctUntilChanged()

    suspend fun setDisplayMode(mode: DisplayMode) {
        store.edit { it[Keys.DISPLAY_MODE] = mode.name }
    }

    // ---- Keep playing a video's audio when the screen turns off. Audio files always continue. ----
    val backgroundPlay: Flow<Boolean> = data.map { it[Keys.BACKGROUND_PLAY] ?: false }.distinctUntilChanged()

    suspend fun setBackgroundPlay(enabled: Boolean) {
        store.edit { it[Keys.BACKGROUND_PLAY] = enabled }
    }

    // ---- Pinned destination folders (max 3, order preserved) ----
    val pinnedFolders: Flow<List<String>> = data.map { it.pinned() }.distinctUntilChanged()

    /** @return false if three folders are already pinned and [path] is not one of them. */
    suspend fun pinFolder(path: String): Boolean {
        var accepted = true
        store.edit { prefs ->
            val current = prefs.pinned()
            if (path !in current) {
                if (current.size < MAX_PINNED) {
                    prefs[Keys.PINNED_FOLDERS] = (current + path).joinToString(SEPARATOR)
                } else {
                    accepted = false
                }
            }
        }
        return accepted
    }

    suspend fun unpinFolder(path: String) {
        store.edit { prefs ->
            prefs[Keys.PINNED_FOLDERS] = prefs.pinned().filterNot { it == path }.joinToString(SEPARATOR)
        }
    }

    /** Records a move destination: [path] goes first and only the 3 most recent are kept. */
    suspend fun recordDestination(path: String) {
        store.edit { prefs ->
            prefs[Keys.PINNED_FOLDERS] = withRecent(prefs.pinned(), path).joinToString(SEPARATOR)
        }
    }

    // ---- Favorites ----
    val favoriteUris: Flow<Set<String>> = data.map { it[Keys.FAVORITE_URIS].orEmpty() }.distinctUntilChanged()

    /** @return the new favorite state of [videoUri]. */
    suspend fun toggleFavorite(videoUri: String): Boolean {
        var isFavoriteNow = false
        store.edit { prefs ->
            val current = prefs[Keys.FAVORITE_URIS].orEmpty()
            isFavoriteNow = videoUri !in current
            prefs[Keys.FAVORITE_URIS] = if (isFavoriteNow) current + videoUri else current - videoUri
        }
        return isFavoriteNow
    }

    // ---- In-app trash ----
    val trashedUris: Flow<Set<String>> = data.map { it[Keys.TRASHED_URIS].orEmpty() }.distinctUntilChanged()

    /** Marks a video as trashed and drops it from favorites. */
    suspend fun moveToTrash(videoUri: String) {
        store.edit { prefs ->
            prefs[Keys.TRASHED_URIS] = prefs[Keys.TRASHED_URIS].orEmpty() + videoUri
            prefs[Keys.FAVORITE_URIS] = prefs[Keys.FAVORITE_URIS].orEmpty() - videoUri
        }
    }

    suspend fun restoreFromTrash(videoUri: String) {
        store.edit { prefs ->
            prefs[Keys.TRASHED_URIS] = prefs[Keys.TRASHED_URIS].orEmpty() - videoUri
        }
    }

    /** Call after the files are really deleted. */
    suspend fun removeFromTrash(videoUris: Collection<String>) {
        store.edit { prefs ->
            prefs[Keys.TRASHED_URIS] = prefs[Keys.TRASHED_URIS].orEmpty() - videoUris.toSet()
        }
    }

    private fun Preferences.pinned(): List<String> =
        this[Keys.PINNED_FOLDERS]?.split(SEPARATOR)?.filter { it.isNotEmpty() }.orEmpty()

    companion object {
        val SEEK_STEPS = listOf(5, 10, 15, 30)
        val SPEEDS = listOf(1f, 1.5f, 2f, 3f)
        const val DEFAULT_SEEK_STEP = 10

        const val MAX_PINNED = 3
        private const val SEPARATOR = "\n"

        /** Pure MRU helper shared with the ViewModel's optimistic state. */
        fun withRecent(current: List<String>, path: String): List<String> =
            (listOf(path) + current.filterNot { it == path }).take(MAX_PINNED)
    }
}
