package com.localreels.app.data

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.localreels.app.model.LocalVideo
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume

/** The OS refused the operation because "All files access" is not granted. */
class StorageAccessException(message: String) : IOException(message)

/**
 * All storage I/O runs on [dispatcher]. Moves are metadata/rename operations on the same volume, so the video
 * is never copied or re-encoded. Deletes are soft (an app-level trash list) until [purgeTrash] runs, so
 * Delete + Undo is instant and never triggers a scoped-storage confirmation dialog.
 */
class FileOperationManager(
    private val prefs: PreferencesManager,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {

    @Suppress("DEPRECATION")
    private val storageRoot: File = Environment.getExternalStorageDirectory()

    // ---------------------------------------------------------------- move

    /**
     * Moves [video] into [targetRelativePath] (e.g. "Movies/Favorites/") and records the folder as the most
     * recent destination. On API 29+ it updates the MediaStore row, which renames the file and keeps the
     * same content URI (so favorites and playback state survive). Below API 29 it renames the file and fixes
     * up MediaStore. Returns the video's URI after the move.
     */
    suspend fun moveVideoToFolder(
        context: Context,
        video: LocalVideo,
        targetRelativePath: String,
    ): Result<Uri> = withContext(dispatcher) {
        try {
            val resolver = context.applicationContext.contentResolver
            val target = normalizeRelativePath(targetRelativePath)
            require(target.isNotEmpty()) { "Invalid destination folder" }
            if (target == video.relativePath) return@withContext Result.success(video.uri)

            val targetDir = File(storageRoot, target)
            val finalName = uniqueName(targetDir, video.displayName)

            val newUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                moveViaMediaStore(context, resolver, video, target, finalName)
            } else {
                moveViaFile(context, resolver, video, targetDir, finalName)
            }
            prefs.recordDestination(target)
            Result.success(newUri)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun moveViaMediaStore(
        context: Context,
        resolver: ContentResolver,
        video: LocalVideo,
        target: String,
        finalName: String,
    ): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.RELATIVE_PATH, target)
            if (finalName != video.displayName) put(MediaStore.MediaColumns.DISPLAY_NAME, finalName)
        }
        return try {
            if (resolver.update(video.uri, values, null, null) > 0) video.uri
            else throw IOException("MediaStore refused the move")
        } catch (e: SecurityException) {
            // Not our file and no write grant: only direct file access can still do it.
            if (!hasAllFilesAccess()) {
                throw StorageAccessException("Allow \"All files access\" in settings to move videos")
            }
            moveViaFile(context, resolver, video, File(storageRoot, target), finalName)
        }
    }

    private suspend fun moveViaFile(
        context: Context,
        resolver: ContentResolver,
        video: LocalVideo,
        targetDir: File,
        finalName: String,
    ): Uri {
        val source = File(queryPath(resolver, video.uri) ?: throw FileNotFoundException("Video no longer exists"))
        if (!targetDir.isDirectory && !targetDir.mkdirs()) throw IOException("Could not create destination folder")
        val destination = File(targetDir, finalName)
        if (!source.renameTo(destination)) throw IOException("Could not move the file")

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DATA, destination.absolutePath)
                put(MediaStore.MediaColumns.DISPLAY_NAME, destination.name)
            }
            val updated = try {
                resolver.update(video.uri, values, null, null)
            } catch (e: Exception) {
                0
            }
            if (updated > 0) return video.uri
        }
        // Let the media scanner index the new file and drop the stale row (the URI may change).
        val newUri = scan(context, destination.absolutePath)
        scan(context, source.absolutePath)
        return newUri ?: video.uri
    }

    // ---------------------------------------------------------------- trash

    /** Hides [video] by adding it to the in-app trash. Instant; the file is untouched. */
    suspend fun softDeleteVideo(video: LocalVideo) = withContext(dispatcher) {
        prefs.moveToTrash(video.uri.toString())
    }

    /** Undoes [softDeleteVideo], and re-applies the favorite flag that trashing cleared. */
    suspend fun restoreVideo(video: LocalVideo) = withContext(dispatcher) {
        val key = video.uri.toString()
        prefs.restoreFromTrash(key)
        if (video.isFavorite && key !in prefs.favoriteUris.first()) prefs.toggleFavorite(key)
    }

    /**
     * Permanently deletes [videos] from storage and clears them from the trash list.
     * @return the videos that were really deleted (or were already gone); the rest stay in the trash.
     */
    suspend fun purgeTrash(context: Context, videos: List<LocalVideo>): List<LocalVideo> = withContext(dispatcher) {
        val resolver = context.applicationContext.contentResolver
        val purged = ArrayList<LocalVideo>(videos.size)
        for (video in videos) {
            currentCoroutineContext().ensureActive()
            if (deletePermanently(context, resolver, video.uri)) purged += video
        }
        prefs.removeFromTrash(purged.map { it.uri.toString() })
        purged
    }

    private suspend fun deletePermanently(context: Context, resolver: ContentResolver, uri: Uri): Boolean =
        try {
            val deleted = resolver.delete(uri, null, null)
            // 0 rows means the entry is already gone, unless it is merely invisible to us.
            deleted > 0 || !exists(resolver, uri)
        } catch (e: SecurityException) {
            // Another app's file: only direct file access can remove it, and only with All files access.
            val path = queryPath(resolver, uri)
            if (hasAllFilesAccess() && path != null && File(path).delete()) {
                scan(context, path)
                true
            } else {
                false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }

    // ---------------------------------------------------------------- helpers

    private fun hasAllFilesAccess(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()

    private fun queryPath(resolver: ContentResolver, uri: Uri): String? =
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        }

    private fun exists(resolver: ContentResolver, uri: Uri): Boolean =
        resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.count > 0 } ?: false

    private suspend fun scan(context: Context, path: String): Uri? = suspendCancellableCoroutine { cont ->
        MediaScannerConnection.scanFile(context.applicationContext, arrayOf(path), null) { _, uri ->
            if (cont.isActive) cont.resume(uri)
        }
    }

    /** "name.mp4" -> "name (1).mp4" if the destination already holds a file with that name. */
    private fun uniqueName(dir: File, name: String): String {
        if (!File(dir, name).exists()) return name
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var n = 1
        while (true) {
            val candidate = if (ext.isEmpty()) "$base ($n)" else "$base ($n).$ext"
            if (!File(dir, candidate).exists()) return candidate
            n++
        }
    }

    companion object {
        /** "/Movies//Telegram" -> "Movies/Telegram/". Returns "" for blank paths or ones containing "..". */
        fun normalizeRelativePath(path: String): String {
            val parts = path.replace('\\', '/').split('/').filter { it.isNotBlank() }
            if (parts.isEmpty() || parts.any { it == ".." }) return ""
            return parts.joinToString(separator = "/", postfix = "/")
        }
    }
}
