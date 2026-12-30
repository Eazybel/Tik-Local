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
import android.net.Uri
import android.provider.MediaStore
import com.localreels.app.model.MediaItem
import com.localreels.app.model.MediaType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.withContext

/** Queries MediaStore for videos, photos and audio. Only cheap indexed columns; no file is ever opened. */
class VideoRepository(
    context: Context,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val resolver: ContentResolver = context.applicationContext.contentResolver

    // RELATIVE_PATH exists only on API 29+. On API 26-28 derive it from DATA instead.
    private val hasRelativePath = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    private val pathColumn =
        if (hasRelativePath) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA

    @Suppress("DEPRECATION")
    private val storageRoot: String = Environment.getExternalStorageDirectory().absolutePath

    /**
     * Every item of the requested [types], newest-first by DATE_MODIFIED (ties by id) across all types.
     * A type whose permission is missing just returns nothing.
     */
    suspend fun getMedia(types: Set<MediaType>): List<MediaItem> = withContext(dispatcher) {
        val all = ArrayList<MediaItem>()
        for (type in types) {
            try {
                query(type, all)
            } catch (e: SecurityException) {
                // READ_MEDIA_IMAGES / READ_MEDIA_AUDIO not granted (yet): that type is empty.
            }
        }
        if (types.size > 1) {
            all.sortWith(compareByDescending<MediaItem> { it.dateModified }.thenByDescending { it.id })
        }
        all
    }

    private fun query(type: MediaType, out: MutableList<MediaItem>) {
        val collection = collectionUri(type)
        val isVideo = type == MediaType.VIDEO
        val isPhoto = type == MediaType.PHOTO
        val isAudio = type == MediaType.AUDIO
        // Audio only gained BUCKET_DISPLAY_NAME with RELATIVE_PATH (API 29); older versions use the folder name.
        val hasBucket = !isAudio || hasRelativePath

        val columns = ArrayList<String>(16)
        columns += MediaStore.MediaColumns._ID
        columns += MediaStore.MediaColumns.DISPLAY_NAME
        if (hasBucket) columns += MediaStore.MediaColumns.BUCKET_DISPLAY_NAME
        columns += pathColumn
        columns += MediaStore.MediaColumns.DATE_ADDED
        columns += MediaStore.MediaColumns.DATE_MODIFIED
        columns += MediaStore.MediaColumns.SIZE
        columns += MediaStore.MediaColumns.MIME_TYPE
        if (isVideo || isAudio) columns += MediaStore.Video.Media.DURATION
        if (isVideo || isPhoto) {
            columns += MediaStore.MediaColumns.WIDTH
            columns += MediaStore.MediaColumns.HEIGHT
        }
        if (isAudio) {
            columns += MediaStore.Audio.Media.ARTIST
            columns += MediaStore.Audio.Media.ALBUM
            columns += MediaStore.Audio.Media.ALBUM_ID
        }

        // Skip ringtones, notification sounds and alarms.
        val selection = if (isAudio) {
            "${MediaStore.Audio.Media.IS_RINGTONE} = 0 AND ${MediaStore.Audio.Media.IS_NOTIFICATION} = 0 " +
                "AND ${MediaStore.Audio.Media.IS_ALARM} = 0"
        } else {
            null
        }
        val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC, ${MediaStore.MediaColumns._ID} DESC"

        resolver.query(collection, columns.toTypedArray(), selection, null, sortOrder)?.use { c ->
            val idIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val bucketIdx = if (hasBucket) c.getColumnIndexOrThrow(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME) else -1
            val pathIdx = c.getColumnIndexOrThrow(pathColumn)
            val addedIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
            val modifiedIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            val sizeIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val mimeIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val durationIdx = if (isVideo || isAudio) c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION) else -1
            val widthIdx = if (isVideo || isPhoto) c.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH) else -1
            val heightIdx = if (isVideo || isPhoto) c.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT) else -1
            val artistIdx = if (isAudio) c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST) else -1
            val albumIdx = if (isAudio) c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM) else -1
            val albumIdIdx = if (isAudio) c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID) else -1

            while (c.moveToNext()) {
                val path = c.relativePath(pathIdx)
                val id = c.getLong(idIdx)
                out += MediaItem(
                    id = id,
                    uri = ContentUris.withAppendedId(collection, id),
                    displayName = c.stringOrNull(nameIdx).orEmpty(),
                    folderName = (if (bucketIdx >= 0) c.stringOrNull(bucketIdx) else null) ?: path.folderLabel(),
                    relativePath = path,
                    durationMs = if (durationIdx >= 0) c.getLong(durationIdx) else 0L,
                    dateAdded = c.getLong(addedIdx),
                    sizeBytes = c.getLong(sizeIdx),
                    width = if (widthIdx >= 0) c.getInt(widthIdx) else 0,
                    height = if (heightIdx >= 0) c.getInt(heightIdx) else 0,
                    type = type,
                    mimeType = c.stringOrNull(mimeIdx).orEmpty(),
                    dateModified = c.getLong(modifiedIdx),
                    artist = if (artistIdx >= 0) c.stringOrNull(artistIdx)?.takeUnless { it == UNKNOWN_ARTIST } else null,
                    album = if (albumIdx >= 0) c.stringOrNull(albumIdx) else null,
                    albumId = if (albumIdIdx >= 0) c.getLong(albumIdIdx) else 0L,
                )
            }
        }
    }

    /** Emits (debounced) whenever any media collection changes; re-query on each emission. */
    @OptIn(FlowPreview::class)
    fun changes(): Flow<Unit> = callbackFlow<Unit> {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        MediaType.entries.forEach { resolver.registerContentObserver(collectionUri(it), true, observer) }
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

    companion object {
        private const val UNKNOWN_ARTIST = "<unknown>"

        fun collectionUri(type: MediaType): Uri = when (type) {
            MediaType.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            MediaType.PHOTO -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            MediaType.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
    }
}
