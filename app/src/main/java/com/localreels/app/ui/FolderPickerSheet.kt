package com.localreels.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.localreels.app.data.FileOperationManager
import com.localreels.app.model.FolderItem
import com.localreels.app.model.MediaItem
import com.localreels.app.model.MediaType

private val SheetBg = Color.Black
private val RowBg = Color(0xFF1C1C1E)
private val Accent = Color(0xFFFF2D55)
private val Muted = Color.White.copy(alpha = 0.55f)

/** Top-level folders MediaStore accepts for each media type (Download and Documents take anything). */
private fun rootsFor(type: MediaType): List<String> = when (type) {
    MediaType.VIDEO -> listOf("Movies", "Download")
    MediaType.PHOTO -> listOf("Pictures", "DCIM", "Download")
    MediaType.AUDIO -> listOf("Music", "Download")
}

private fun allowedFolder(type: MediaType, relativePath: String): Boolean {
    if (type == MediaType.VIDEO) return true // unchanged: every folder that already holds videos
    val top = relativePath.substringBefore('/')
    return top == "Download" || top == "Documents" || top in rootsFor(type) ||
        (type == MediaType.AUDIO && top in setOf("Podcasts", "Audiobooks", "Recordings"))
}

/**
 * Move [video] into an existing folder, or create a new one under Movies/ or Download/ and move it there.
 * The ViewModel's `moveVideo` does the work (optimistic, pins the destination); this sheet only picks a path.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderPickerSheet(
    video: MediaItem,
    folders: List<FolderItem>,
    onMove: (MediaItem, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val currentPath = FileOperationManager.normalizeRelativePath(video.relativePath)
    val roots = remember(video.type) { rootsFor(video.type) }
    var root by remember(video.type) { mutableStateOf(roots.first()) }
    var newName by remember { mutableStateOf("") }

    val cleanName = newName.replace(Regex("[\\\\/:*?\"<>|]"), "").trim().trim('.')
    val newPath = if (cleanName.isBlank()) "" else FileOperationManager.normalizeRelativePath("$root/$cleanName")
    val alreadyThere = newPath.isNotEmpty() && newPath.equals(currentPath, ignoreCase = true)
    val canCreate = newPath.isNotEmpty() && !alreadyThere

    val visibleFolders = remember(folders, video.type) { folders.filter { allowedFolder(video.type, it.relativePath) } }

    fun move(path: String) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        onMove(video, path)
        onDismiss()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetBg,
        contentColor = Color.White,
        scrimColor = Color.Black.copy(alpha = 0.6f),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        ) {
            item {
                Text(when (video.type) { MediaType.VIDEO -> "Move video to folder"; MediaType.PHOTO -> "Move photo to folder"; MediaType.AUDIO -> "Move audio to folder" }, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.size(2.dp))
            }
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.CreateNewFolder, contentDescription = null, tint = Accent)
                    Spacer(Modifier.width(8.dp))
                    Text("New folder", fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    roots.forEach { r ->
                        FilterChip(
                            selected = root == r,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                root = r
                            },
                            label = { Text("$r/") },
                            modifier = Modifier.padding(start = 6.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = RowBg,
                                labelColor = Color.White,
                                selectedContainerColor = Accent,
                                selectedLabelColor = Color.White,
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = root == r,
                                borderColor = Color.White.copy(alpha = 0.14f),
                                selectedBorderColor = Accent,
                            ),
                        )
                    }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it.take(60) },
                        singleLine = true,
                        placeholder = { Text("Folder name", color = Muted) },
                        supportingText = {
                            Text(
                                when {
                                    alreadyThere -> "Already in this folder"
                                    canCreate -> "Creates $newPath"
                                    else -> " "
                                },
                                color = Muted,
                            )
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (canCreate) move(newPath) }),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedContainerColor = RowBg,
                            unfocusedContainerColor = RowBg,
                            focusedBorderColor = Accent,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.14f),
                            cursorColor = Accent,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { move(newPath) }, enabled = canCreate) {
                        Text("Create & move", color = if (canCreate) Accent else Muted)
                    }
                }
            }
            item {
                Text("Existing folders", color = Muted, modifier = Modifier.padding(top = 4.dp))
            }
            items(visibleFolders, key = { it.relativePath }) { folder ->
                val isCurrent = FileOperationManager.normalizeRelativePath(folder.relativePath) == currentPath
                FolderRow(folder = folder, isCurrent = isCurrent, onClick = { move(folder.relativePath) })
            }
            item { Spacer(Modifier.size(12.dp)) }
        }
    }
}

@Composable
private fun FolderRow(folder: FolderItem, isCurrent: Boolean, onClick: () -> Unit) {
    val label = folder.bucketName.ifBlank { folder.relativePath.trimEnd('/').substringAfterLast('/') }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(RowBg, RoundedCornerShape(14.dp))
            .clickable(enabled = !isCurrent, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Icon(
            if (isCurrent) Icons.Filled.CheckCircle else Icons.Filled.Folder,
            contentDescription = null,
            tint = if (isCurrent) Accent else Color.White.copy(alpha = 0.8f),
        )
        Spacer(Modifier.width(12.dp))
        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            Text(
                label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (isCurrent) Muted else Color.White,
                fontWeight = FontWeight.Medium,
            )
            Text(
                if (isCurrent) "Current folder · ${folder.relativePath}" else folder.relativePath,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = Muted,
                fontSize = 12.sp,
            )
        }
        Text("${folder.videoCount}", color = Muted)
    }
}
