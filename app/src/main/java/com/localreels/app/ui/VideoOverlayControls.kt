
package com.localreels.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.RepeatOne
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.exoplayer.ExoPlayer
import com.localreels.app.model.FolderItem
import com.localreels.app.model.DisplayMode
import com.localreels.app.model.MediaFilter
import com.localreels.app.model.MediaItem
import com.localreels.app.model.MediaType
import com.localreels.app.model.PlaybackMode

/** Fixed heights the overlay and the snackbar slot are laid out against. */
object OverlayMetrics {
    val ChipRowHeight = 40.dp
    val SeekBarHeight = 80.dp
    /** Gap reserved between the action rail and the chip row, where the snackbar appears. */
    val SnackbarSlot = 52.dp
}

private val ButtonSize = 44.dp
private val Accent = Color(0xFFFF2D55)
private val ShuffleTint = Color(0xFF32D6C8)
private val ControlBg = Color.Black.copy(alpha = 0.42f)
private val ControlBorder = Color.White.copy(alpha = 0.14f)
private val MenuBg = Color(0xFF1C1C1E)

/**
 * Edge-to-edge controls over the feed. Everything except the snackbar fades as one group with a render-thread
 * `graphicsLayer` alpha, so Hide-UI never triggers layout. While hidden the controls are disabled (not just
 * invisible), so taps fall through to the video, which restores the UI.
 */
@Composable
fun VideoOverlayControls(
    video: MediaItem?,
    player: ExoPlayer?,
    folders: List<FolderItem>,
    selectedFolder: String?,
    mediaFilter: MediaFilter,
    pinnedFolders: List<String>,
    trashedCount: Int,
    isMuted: Boolean,
    playbackMode: PlaybackMode,
    isUiHidden: Boolean,
    onSelectFolder: (String?) -> Unit,
    onSelectMediaFilter: (MediaFilter) -> Unit,
    onToggleFavorite: (MediaItem) -> Unit,
    onOpenFolderPicker: () -> Unit,
    onDelete: (MediaItem) -> Unit,
    onToggleMute: () -> Unit,
    onCyclePlaybackMode: () -> Unit,
    onToggleHideUi: () -> Unit,
    onMoveToFolder: (MediaItem, String) -> Unit,
    onOpenTrash: () -> Unit,
    playbackSpeed: PlaybackSpeedController,
    displayMode: DisplayModeController,
    slideshow: SlideshowController,
    backgroundPlay: BackgroundPlayController,
    modifier: Modifier = Modifier,
) {
    val uiAlpha = animateFloatAsState(if (isUiHidden) 0f else 1f, tween(220), label = "uiAlpha")
    val restoreAlpha = animateFloatAsState(if (isUiHidden) 1f else 0f, tween(220), label = "restoreAlpha")
    val interactive = !isUiHidden
    val haptics = LocalHapticFeedback.current

    Box(modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = uiAlpha.value
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
        ) {
            Scrims()
            TopBar(
                video = video,
                folders = folders,
                selectedFolder = selectedFolder,
                mediaFilter = mediaFilter,
                onSelectMediaFilter = onSelectMediaFilter,
                trashedCount = trashedCount,
                enabled = interactive,
                onSelectFolder = onSelectFolder,
                onOpenTrash = onOpenTrash,
                displayMode = displayMode,
                slideshow = slideshow,
                backgroundPlay = backgroundPlay,
            )
            BottomStack(
                video = video,
                player = player,
                pinnedFolders = pinnedFolders,
                isMuted = isMuted,
                playbackMode = playbackMode,
                enabled = interactive,
                onToggleFavorite = onToggleFavorite,
                onOpenFolderPicker = onOpenFolderPicker,
                onDelete = onDelete,
                onToggleMute = onToggleMute,
                onCyclePlaybackMode = onCyclePlaybackMode,
                onToggleHideUi = onToggleHideUi,
                onMoveToFolder = onMoveToFolder,
                playbackSpeed = playbackSpeed,
            )
        }

        // Tiny, low-opacity restore button; the whole video surface also restores the UI on tap.
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 14.dp, bottom = 14.dp)
                .graphicsLayer { alpha = restoreAlpha.value * 0.45f }
                .size(36.dp)
                .clip(CircleShape)
                .background(ControlBg)
                .clickable(enabled = isUiHidden, role = Role.Button) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggleHideUi()
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Visibility, contentDescription = "Show controls", tint = Color.White, modifier = Modifier.size(20.dp))
        }
    }
}

// ---------------------------------------------------------------------------------------------- scrims

@Composable
private fun BoxScope.Scrims() {
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 150.dp
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 280.dp
    Box(
        Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .height(top)
            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent)))
    )
    Box(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .height(bottom)
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f))))
    )
}

// ---------------------------------------------------------------------------------------------- top bar

@Composable
private fun BoxScope.TopBar(
    video: MediaItem?,
    folders: List<FolderItem>,
    selectedFolder: String?,
    mediaFilter: MediaFilter,
    onSelectMediaFilter: (MediaFilter) -> Unit,
    trashedCount: Int,
    enabled: Boolean,
    onSelectFolder: (String?) -> Unit,
    onOpenTrash: () -> Unit,
    displayMode: DisplayModeController,
    slideshow: SlideshowController,
    backgroundPlay: BackgroundPlayController,
) {
    val haptics = LocalHapticFeedback.current
    Column(
        Modifier
            .align(Alignment.TopStart)
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            FolderFilterPill(
                folders = folders,
                selectedFolder = selectedFolder,
                enabled = enabled,
                onSelect = onSelectFolder,
            )
            Spacer(Modifier.size(8.dp))
            MediaFilterPill(filter = mediaFilter, enabled = enabled, onSelect = onSelectMediaFilter)
            Spacer(Modifier.weight(1f))
            OverlayIconButton(
                icon = Icons.Outlined.RestoreFromTrash,
                contentDescription = "Trash bin",
                onClick = onOpenTrash,
                enabled = enabled,
                badgeCount = trashedCount,
            )
        }
        if (video != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = cleanTitle(video.displayName),
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(start = 4.dp),
                )
                Spacer(Modifier.size(8.dp))
                if (video.durationMs > 0L || video.type == MediaType.VIDEO) GlassPill(Modifier.height(24.dp)) {
                    Text(
                        text = formatDuration(video.durationMs),
                        style = TextStyle(
                            color = Color.White,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            fontFeatureSettings = "tnum",
                        ),
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
                val info = remember(video.key) { fileInfo(video) }
                if (info.isNotEmpty()) {
                    Spacer(Modifier.size(6.dp))
                    GlassPill(Modifier.height(24.dp)) {
                        Text(
                            text = info,
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 12.sp,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }
                if (video.type != MediaType.AUDIO) {
                    // Video: Fit / Crop / Fill. Photo: Fit / Fill (crop). Hidden for audio.
                    val isPhoto = video.type == MediaType.PHOTO
                    Spacer(Modifier.size(6.dp))
                    GlassPill(
                        modifier = Modifier.height(24.dp),
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            displayMode.cycle(isPhoto)
                        },
                        enabled = enabled,
                    ) {
                        Text(
                            text = when (displayMode.mode) {
                                DisplayMode.FIT -> "Fit"
                                DisplayMode.CROP -> if (isPhoto) "Fill" else "Crop"
                                DisplayMode.FILL -> "Fill"
                            },
                            color = if (displayMode.mode == DisplayMode.FIT) Color.White else Accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                    if (video.type == MediaType.VIDEO) {
                        // Background play: keep this video's audio going when the screen turns off.
                        Spacer(Modifier.size(6.dp))
                        GlassPill(
                            modifier = Modifier.height(24.dp),
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                backgroundPlay.toggle()
                            },
                            enabled = enabled,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Headset,
                                contentDescription = if (backgroundPlay.enabled) "Background play on" else "Background play off",
                                tint = if (backgroundPlay.enabled) Accent else Color.White.copy(alpha = 0.7f),
                                modifier = Modifier.padding(horizontal = 6.dp).size(16.dp),
                            )
                        }
                    }
                    if (isPhoto) {
                        Spacer(Modifier.size(6.dp))
                        GlassPill(
                            modifier = Modifier.height(24.dp),
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                slideshow.toggle()
                            },
                            enabled = enabled,
                        ) {
                            Icon(
                                imageVector = if (slideshow.running) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (slideshow.running) "Pause slideshow" else "Start slideshow",
                                tint = if (slideshow.running) Accent else Color.White,
                                modifier = Modifier.padding(horizontal = 6.dp).size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderFilterPill(
    folders: List<FolderItem>,
    selectedFolder: String?,
    enabled: Boolean,
    onSelect: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val label = if (selectedFolder == null) {
        "All Videos"
    } else {
        folders.firstOrNull { it.relativePath == selectedFolder }
            ?.let { "${it.bucketName} (${it.videoCount})" }
            ?: folderLabel(selectedFolder)
    }

    Box {
        GlassPill(
            modifier = Modifier.height(36.dp),
            onClick = { expanded = true },
            enabled = enabled,
        ) {
            Text(
                text = label,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = 140.dp)
                    .padding(start = 14.dp),
            )
            Icon(
                imageVector = Icons.Filled.ArrowDropDown,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier
                    .padding(end = 6.dp)
                    .size(22.dp),
            )
        }
        DropdownMenu(
            expanded = expanded && enabled,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 420.dp),
            shape = RoundedCornerShape(16.dp),
            containerColor = MenuBg,
            border = BorderStroke(0.5.dp, ControlBorder),
        ) {
            FolderMenuItem(
                name = "All Videos",
                count = folders.sumOf { it.videoCount },
                selected = selectedFolder == null,
            ) {
                expanded = false
                onSelect(null)
            }
            folders.forEach { folder ->
                FolderMenuItem(
                    name = folder.bucketName,
                    count = folder.videoCount,
                    selected = folder.relativePath == selectedFolder,
                ) {
                    expanded = false
                    onSelect(folder.relativePath)
                }
            }
        }
    }
}

/** Compact "Video v" pill; opens All / Video / Photo / Audio. */
@Composable
private fun MediaFilterPill(filter: MediaFilter, enabled: Boolean, onSelect: (MediaFilter) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        GlassPill(
            modifier = Modifier.height(36.dp),
            onClick = { expanded = true },
            enabled = enabled,
        ) {
            Text(
                text = filter.label,
                color = if (filter == MediaFilter.VIDEO) Color.White else Accent,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier.padding(start = 12.dp),
            )
            Icon(
                imageVector = Icons.Filled.ArrowDropDown,
                contentDescription = "Media type",
                tint = Color.White,
                modifier = Modifier
                    .padding(end = 4.dp)
                    .size(22.dp),
            )
        }
        DropdownMenu(
            expanded = expanded && enabled,
            onDismissRequest = { expanded = false },
            shape = RoundedCornerShape(16.dp),
            containerColor = MenuBg,
            border = BorderStroke(0.5.dp, ControlBorder),
        ) {
            MediaFilter.entries.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = option.label,
                            color = if (option == filter) Accent else Color.White,
                            fontWeight = if (option == filter) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.widthIn(min = 96.dp),
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun FolderMenuItem(name: String, count: Int, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Row(Modifier.widthIn(min = 160.dp, max = 260.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = name,
                    color = if (selected) Accent else Color.White,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.size(16.dp))
                Text(text = "$count", color = Color.White.copy(alpha = 0.55f), fontSize = 13.sp)
            }
        },
        onClick = onClick,
    )
}

// ---------------------------------------------------------------------------------------------- bottom

@Composable
private fun BoxScope.BottomStack(
    video: MediaItem?,
    player: ExoPlayer?,
    pinnedFolders: List<String>,
    isMuted: Boolean,
    playbackMode: PlaybackMode,
    enabled: Boolean,
    onToggleFavorite: (MediaItem) -> Unit,
    onOpenFolderPicker: () -> Unit,
    onDelete: (MediaItem) -> Unit,
    onToggleMute: () -> Unit,
    onCyclePlaybackMode: () -> Unit,
    onToggleHideUi: () -> Unit,
    onMoveToFolder: (MediaItem, String) -> Unit,
    playbackSpeed: PlaybackSpeedController,
) {
    val haptics = LocalHapticFeedback.current
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
        // Action rail: lower thumb zone, right edge.
        Row(Modifier.fillMaxWidth().padding(end = 12.dp), horizontalArrangement = Arrangement.End) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                FavoriteButton(
                    videoKey = video?.key.orEmpty(),
                    isFavorite = video?.isFavorite == true,
                    enabled = enabled && video != null,
                    onClick = { video?.let(onToggleFavorite) },
                )
                OverlayIconButton(
                    icon = Icons.AutoMirrored.Outlined.DriveFileMove,
                    contentDescription = "Move to folder",
                    onClick = onOpenFolderPicker,
                    enabled = enabled,
                )
                OverlayIconButton(
                    icon = Icons.Outlined.Delete,
                    contentDescription = "Delete",
                    onClick = { video?.let(onDelete) },
                    enabled = enabled && video != null,
                    haptic = HapticFeedbackType.LongPress,
                )
                OverlayIconButton(
                    icon = if (isMuted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
                    contentDescription = if (isMuted) "Unmute" else "Mute",
                    onClick = onToggleMute,
                    enabled = enabled,
                )
                OverlayIconButton(
                    icon = when (playbackMode) {
                        PlaybackMode.ORDER -> Icons.Outlined.SkipNext
                        PlaybackMode.REPEAT_ONE -> Icons.Outlined.RepeatOne
                        PlaybackMode.SHUFFLE -> Icons.Outlined.Shuffle
                    },
                    contentDescription = when (playbackMode) {
                        PlaybackMode.ORDER -> "Play in order. Tap for repeat one"
                        PlaybackMode.REPEAT_ONE -> "Repeat current video. Tap for shuffle"
                        PlaybackMode.SHUFFLE -> "Shuffle. Tap for play in order"
                    },
                    tint = when (playbackMode) {
                        PlaybackMode.ORDER -> Color.White
                        PlaybackMode.REPEAT_ONE -> Accent
                        PlaybackMode.SHUFFLE -> ShuffleTint
                    },
                    onClick = onCyclePlaybackMode,
                    enabled = enabled,
                )
                OverlayIconButton(
                    icon = Icons.Outlined.VisibilityOff,
                    contentDescription = "Hide controls",
                    onClick = onToggleHideUi,
                    enabled = enabled,
                )
            }
        }

        Spacer(Modifier.height(OverlayMetrics.SnackbarSlot))

        QuickSortRow(
            pinnedFolders = pinnedFolders,
            currentFolder = video?.relativePath,
            enabled = enabled && video != null,
            onClick = { path ->
                if (video != null) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onMoveToFolder(video, path)
                }
            },
        )

        if (video == null || video.type == MediaType.VIDEO) {
            IsolatedSeekBar(
                player = player,
                videoKey = video?.key.orEmpty(),
                fallbackDurationMs = video?.durationMs ?: 0L,
                active = enabled,
                playbackSpeed = playbackSpeed,
            )
        } else {
            // Photos and audio have no scrubber yet (Day 9); keep the layout height identical.
            Spacer(Modifier.navigationBarsPadding().height(OverlayMetrics.SeekBarHeight))
        }
    }
}

@Composable
private fun QuickSortRow(
    pinnedFolders: List<String>,
    currentFolder: String?,
    enabled: Boolean,
    onClick: (String) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(OverlayMetrics.ChipRowHeight)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (pinnedFolders.isEmpty()) {
            Text(
                text = "Folders you move videos to appear here",
                color = Color.White.copy(alpha = 0.5f),
                fontSize = 12.sp,
            )
        }
        pinnedFolders.take(3).forEach { path ->
            // A chip for the folder the video is already in stays visible (stable layout) but is inert.
            val isHere = path == currentFolder
            GlassPill(
                modifier = Modifier
                    .height(34.dp)
                    .graphicsLayer { alpha = if (isHere) 0.45f else 1f },
                onClick = { onClick(path) },
                enabled = enabled && !isHere,
            ) {
                Text(
                    text = "\uD83D\uDCC1 ${folderLabel(path)}",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .widthIn(max = 120.dp)
                        .padding(horizontal = 12.dp),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------- building blocks

@Composable
private fun FavoriteButton(videoKey: String, isFavorite: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val pop = remember { Animatable(1f) }
    var last by remember { mutableStateOf(videoKey to isFavorite) }
    LaunchedEffect(videoKey, isFavorite) {
        // Pop only when this same video just became a favorite, not when paging to one that already is.
        val becameFavorite = last.first == videoKey && !last.second && isFavorite
        last = videoKey to isFavorite
        if (becameFavorite) {
            pop.animateTo(1.35f, tween(90))
            pop.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy))
        }
    }
    val tint by animateColorAsState(if (isFavorite) Accent else Color.White, tween(160), label = "heartTint")
    OverlayIconButton(
        icon = if (isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
        contentDescription = if (isFavorite) "Remove from favorites" else "Add to favorites",
        onClick = onClick,
        enabled = enabled,
        tint = tint,
        iconScale = { pop.value },
    )
}

/** Translucent dark circle with a hairline border, a press-scale animation and a haptic tick. */
@Composable
private fun OverlayIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
    enabled: Boolean = true,
    haptic: HapticFeedbackType = HapticFeedbackType.TextHandleMove,
    badgeCount: Int = 0,
    iconScale: () -> Float = { 1f },
) {
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.86f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "buttonPress",
    )

    Box(
        modifier
            .size(ButtonSize)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
    ) {
        Box(
            Modifier
                .matchParentSize()
                .clip(CircleShape)
                .background(ControlBg)
                .border(0.5.dp, ControlBorder, CircleShape)
                .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button) {
                    haptics.performHapticFeedback(haptic)
                    onClick()
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier
                    .size(24.dp)
                    .graphicsLayer {
                        val s = iconScale()
                        scaleX = s
                        scaleY = s
                    },
            )
        }
        if (badgeCount > 0) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 4.dp, y = (-4).dp)
                    .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
                    .background(Accent, CircleShape)
                    .padding(horizontal = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (badgeCount > 99) "99+" else "$badgeCount",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/** Dark translucent pill. Clickable when [onClick] is given, with the same press-scale and haptic as the buttons. */
@Composable
private fun GlassPill(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    haptic: HapticFeedbackType = HapticFeedbackType.TextHandleMove,
    content: @Composable RowScope.() -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "pillPress",
    )
    val shape = RoundedCornerShape(50)
    val clickable = if (onClick != null) {
        Modifier.clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button) {
            haptics.performHapticFeedback(haptic)
            onClick()
        }
    } else {
        Modifier
    }
    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(ControlBg)
            .border(0.5.dp, ControlBorder, shape)
            .then(clickable),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

private fun cleanTitle(name: String): String {
    val dot = name.lastIndexOf('.')
    return if (dot > 0 && name.length - dot <= 5) name.substring(0, dot) else name
}

private fun folderLabel(relativePath: String): String = relativePath.trimEnd('/').substringAfterLast('/')

/** "1080p \u2022 14 MB" from the MediaStore index; either part is dropped when unknown. */
private fun fileInfo(video: MediaItem): String {
    val short = minOf(video.width, video.height)
    val resolution = when {
        video.type == MediaType.AUDIO || short <= 0 -> null
        video.type == MediaType.PHOTO -> "${video.width}\u00D7${video.height}"
        short >= 2160 -> "4K"
        short >= 1440 -> "1440p"
        short >= 1080 -> "1080p"
        short >= 720 -> "720p"
        short >= 480 -> "480p"
        else -> "${short}p"
    }
    val mb = video.sizeBytes / (1024.0 * 1024.0)
    val size = when {
        video.sizeBytes <= 0L -> null
        mb < 1.0 -> "<1 MB"
        mb < 1024.0 -> "${mb.toInt()} MB"
        else -> String.format(java.util.Locale.US, "%.1f GB", mb / 1024.0)
    }
    return listOfNotNull(resolution, size).joinToString(" \u2022 ")
}
