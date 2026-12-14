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
)

@Immutable
data class FolderItem(
    val bucketName: String,
    val relativePath: String,
    val videoCount: Int,
)
