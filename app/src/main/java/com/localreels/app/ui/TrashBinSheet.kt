package com.localreels.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.localreels.app.model.MediaItem
import com.localreels.app.model.MediaType

private val SheetBg = Color.Black
private val RowBg = Color(0xFF1C1C1E)
private val Accent = Color(0xFFFF2D55)
private val Muted = Color.White.copy(alpha = 0.55f)

/** Videos soft-deleted from the feed. "Restore" puts one back; "Empty Trash" deletes every file for good. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashBinSheet(
    trashedVideos: List<MediaItem>,
    thumbnailLoader: ImageLoader,
    onRestore: (MediaItem) -> Unit,
    onEmptyTrash: () -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    var confirmEmpty by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetBg,
        contentColor = Color.White,
        scrimColor = Color.Black.copy(alpha = 0.6f),
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Trash", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text("${trashedVideos.size} video(s)", color = Muted, fontSize = 13.sp)
                }
                TextButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        confirmEmpty = true
                    },
                    enabled = trashedVideos.isNotEmpty(),
                ) {
                    Text("Empty Trash", color = if (trashedVideos.isNotEmpty()) Accent else Muted)
                }
            }
            Spacer(Modifier.height(8.dp))

            if (trashedVideos.isEmpty()) {
                Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                    Text("Trash is empty", color = Muted)
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                ) {
                    items(trashedVideos, key = { it.uri.toString() }) { video ->
                        TrashRow(
                            video = video,
                            loader = thumbnailLoader,
                            onRestore = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onRestore(video)
                            },
                        )
                    }
                }
            }
        }
    }

    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            containerColor = Color(0xFF1C1C1E),
            titleContentColor = Color.White,
            textContentColor = Color.White.copy(alpha = 0.75f),
            title = { Text("Empty trash?") },
            text = { Text("${trashedVideos.size} video(s) will be permanently deleted from your device. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    confirmEmpty = false
                    onEmptyTrash()
                }) { Text("Delete forever", color = Accent) }
            },
            dismissButton = {
                TextButton(onClick = { confirmEmpty = false }) { Text("Cancel", color = Color.White) }
            },
        )
    }
}

@Composable
private fun TrashRow(video: MediaItem, loader: ImageLoader, onRestore: () -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val widthPx = with(density) { 56.dp.roundToPx() }
    val heightPx = with(density) { 80.dp.roundToPx() }
    val request = remember(video.key, widthPx, heightPx) { thumbnailRequest(context, video, widthPx, heightPx) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(RowBg, RoundedCornerShape(14.dp))
            .padding(8.dp),
    ) {
        AsyncImage(
            model = request,
            imageLoader = loader,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(width = 56.dp, height = 80.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                trashTitle(video.displayName),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = when (video.type) {
                    MediaType.PHOTO -> "Photo"
                    MediaType.AUDIO -> "Audio \u2022 ${formatDuration(video.durationMs)}"
                    MediaType.VIDEO -> formatDuration(video.durationMs)
                },
                color = Muted,
                fontSize = 12.sp,
            )
        }
        TextButton(onClick = onRestore) { Text("Restore", color = Accent) }
    }
}

private fun trashTitle(name: String): String {
    val dot = name.lastIndexOf('.')
    return if (dot > 0 && name.length - dot <= 5) name.substring(0, dot) else name
}
