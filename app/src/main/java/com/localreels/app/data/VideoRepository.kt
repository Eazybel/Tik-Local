package com.localreels.app.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.database.Cursor
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import com.localreels.app.model.FolderItem
import com.localreels.app.model.LocalVideo
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.withContext

class VideoRepository(
    context: Context,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val resolver: ContentResolver = context.applicationContext.contentResolver
    private val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI

    // RELATIVE_PATH exists only on API 29+. On API 26-28 derive it from DATA instead.
    private val hasRelativePath = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    private val pathColumn =
        if (hasRelativePath) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA

    @Suppress("DEPRECATION")
    private val storageRoot: String = Environment.getExternalStorageDirectory().absolutePath

    // Only cheap indexed columns: no thumbnails, resolution, codec or metadata retriever.
    private val folderProjection = arrayOf(
        MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
        pathColumn,
    )
    private val videoProjection = arrayOf(
        MediaStore.Video.Media._ID,
        MediaStore.Video.Media.DISPLAY_NAME,
        MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
        pathColumn,
        MediaStore.Video.Media.DURATION,
        MediaStore.Video.Media.DATE_ADDED,
        MediaStore.Video.Media.SIZE,
        MediaStore.Video.Media.WIDTH,
        MediaStore.Video.Media.HEIGHT,
    )

    /** Every folder that contains at least one video, sorted by name. */
    suspend fun getFolders(): List<FolderItem> = withContext(dispatcher) {
        val folders = LinkedHashMap<String, Pair<String, Int>>() // relativePath -> (bucketName, count)
        resolver.query(collection, folderProjection, null, null, null)?.use { c ->
            val bucketIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
            val pathIdx = c.getColumnIndexOrThrow(pathColumn)
            while (c.moveToNext()) {
                val path = c.relativePath(pathIdx)
                val prev = folders[path]
                val name = prev?.first ?: c.stringOrNull(bucketIdx) ?: path.folderLabel()
                folders[path] = name to ((prev?.second ?: 0) + 1)
            }
        }
        folders
            .map { (path, v) -> FolderItem(bucketName = v.first, relativePath = path, videoCount = v.second) }
            .sortedBy { it.bucketName.lowercase() }
    }

    /** Videos newest-first. [relativePath] = null returns videos from all folders. */
    suspend fun getVideos(relativePath: String?): List<LocalVideo> = withContext(dispatcher) {
        val selection: String?
        val selectionArgs: Array<String>?
        when {
            relativePath == null -> {
                selection = null
                selectionArgs = null
            }
            hasRelativePath -> {
                selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
                selectionArgs = arrayOf(relativePath)
            }
            else -> {
                selection = "${MediaStore.MediaColumns.DATA} LIKE ?"
                selectionArgs = arrayOf("$storageRoot/$relativePath%")
            }
        }
        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC, ${MediaStore.Video.Media._ID} DESC"

        val videos = ArrayList<LocalVideo>()
        resolver.query(collection, videoProjection, selection, selectionArgs, sortOrder)?.use { c ->
            val idIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val bucketIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
            val pathIdx = c.getColumnIndexOrThrow(pathColumn)
            val durationIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
            val addedIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
            val sizeIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
            val widthIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
            val heightIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)

            while (c.moveToNext()) {
                val path = c.relativePath(pathIdx)
                // The legacy LIKE query also matches sub-folders; keep the exact folder only.
                if (relativePath != null && path != relativePath) continue

                val id = c.getLong(idIdx)
                videos += LocalVideo(
                    id = id,
                    uri = ContentUris.withAppendedId(collection, id),
                    displayName = c.stringOrNull(nameIdx).orEmpty(),
                    folderName = c.stringOrNull(bucketIdx) ?: path.folderLabel(),
                    relativePath = path,
                    durationMs = c.getLong(durationIdx),
                    dateAdded = c.getLong(addedIdx),
                    sizeBytes = c.getLong(sizeIdx),
                    width = c.getInt(widthIdx),
                    height = c.getInt(heightIdx),
                )
            }
        }
        videos
    }

    /** Emits (debounced) whenever the video collection changes; re-query on each emission. */
    @OptIn(FlowPreview::class)
    fun changes(): Flow<Unit> = callbackFlow<Unit> {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        resolver.registerContentObserver(collection, true, observer)
        awaitClose { resolver.unregisterContentObserver(observer) }
    }.conflate().debounce(500)

    // ---- helpers ----

    private fun Cursor.stringOrNull(index: Int): String? = if (isNull(index)) null else getString(index)

    /** Normalizes to MediaStore style: "Download/", "Movies/Telegram/". */
    private fun Cursor.relativePath(index: Int): String {
        val raw = stringOrNull(index) ?: return ""
        if (hasRelativePath) return raw
        val parentDir = raw.substringBeforeLast('/', "")
        val relative = parentDir.removePrefix(storageRoot).trim('/')
        return if (relative.isEmpty()) "" else "$relative/"
    }

    private fun String.folderLabel(): String = trimEnd('/').substringAfterLast('/')
}
