package com.localreels.app.model

import android.content.ContentUris
import android.net.Uri
import androidx.compose.runtime.Immutable

enum class MediaType { VIDEO, PHOTO, AUDIO }

/** Which kinds of media the feed shows. */
enum class MediaFilter(val label: String, val types: Set<MediaType>) {
    ALL("All", setOf(MediaType.VIDEO, MediaType.PHOTO, MediaType.AUDIO)),
    VIDEO("Video", setOf(MediaType.VIDEO)),
    PHOTO("Photo", setOf(MediaType.PHOTO)),
    AUDIO("Audio", setOf(MediaType.AUDIO));

    fun matches(type: MediaType): Boolean = type in types
}

/**
 * One video, photo or audio file. Every field comes straight from MediaStore projection columns; nothing here
 * needs file access. Fields that don't apply to a type keep their defaults (a photo has no duration, a video
 * has no artist).
 */
@Immutable
data class MediaItem(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val folderName: String,
    /** MediaStore-style relative path with trailing slash, e.g. "Download/" or "Movies/Telegram/". */
    val relativePath: String,
    /** Video and audio only; 0 otherwise. */
    val durationMs: Long,
    /** Seconds since epoch (MediaStore DATE_ADDED). */
    val dateAdded: Long,
    val isFavorite: Boolean = false,
    /** From the MediaStore index (no file access); 0 when unknown. */
    val sizeBytes: Long = 0L,
    /** Video and photo only. */
    val width: Int = 0,
    val height: Int = 0,
    val type: MediaType = MediaType.VIDEO,
    val mimeType: String = "",
    /** Seconds since epoch (MediaStore DATE_MODIFIED). The feed is sorted newest-first by this. */
    val dateModified: Long = 0L,
    /** Audio only. */
    val artist: String? = null,
    val album: String? = null,
    val albumId: Long = 0L,
) {
    /**
     * Unique across types. MediaStore ids are only unique within one collection, so a photo and a video can
     * share an [id]; the content URI never collides.
     */
    val key: String = uri.toString()

    /** Embedded album art for audio, or null. Loaded by Coil only when shown. */
    val albumArtUri: Uri?
        get() = if (type == MediaType.AUDIO && albumId > 0L) ContentUris.withAppendedId(ALBUM_ART_URI, albumId) else null

    private companion object {
        val ALBUM_ART_URI: Uri = Uri.parse("content://media/external/audio/albumart")
    }
}

@Immutable
data class FolderItem(
    val bucketName: String,
    val relativePath: String,
    val videoCount: Int,
)

/** How the feed advances: newest-first, loop the current video, or a shuffled order. */
enum class PlaybackMode {
    ORDER,
    REPEAT_ONE,
    SHUFFLE;

    fun next(): PlaybackMode = entries[(ordinal + 1) % entries.size]
}

/** How video and photos are fitted to the screen. */
enum class DisplayMode {
    FIT,
    CROP,
    FILL;

    fun next(): DisplayMode = entries[(ordinal + 1) % entries.size]
}
