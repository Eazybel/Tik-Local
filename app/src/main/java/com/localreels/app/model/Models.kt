package com.localreels.app.model

import android.net.Uri
import androidx.compose.runtime.Immutable

@Immutable
data class LocalVideo(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val folderName: String,
    /** MediaStore-style relative path with trailing slash, e.g. "Download/" or "Movies/Telegram/". */
    val relativePath: String,
    val durationMs: Long,
    /** Seconds since epoch (MediaStore DATE_ADDED). */
    val dateAdded: Long,
    val isFavorite: Boolean = false,
    /** From the MediaStore index (no file access); 0 when unknown. */
    val sizeBytes: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
)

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
