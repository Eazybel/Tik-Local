package com.localreels.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.localreels.app.model.MediaItem
import com.localreels.app.model.MediaType

/**
 * Temporary page for photos and audio (Day 9 replaces it with the zoomable photo viewer and the audio player).
 * No ExoPlayer is involved: just the Coil thumbnail or album art, the file name and a type badge.
 */
@Composable
fun MediaPlaceholderPage(
    item: MediaItem,
    isUiHidden: Boolean,
    thumbnailLoader: ImageLoader,
    onRestoreUi: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val uiHidden by rememberUpdatedState(isUiHidden)
    val restoreUi by rememberUpdatedState(onRestoreUi)
    val request = remember(item.key) { thumbnailRequest(context, item) }
    val isAudio = item.type == MediaType.AUDIO
    val icon = if (isAudio) Icons.Outlined.MusicNote else Icons.Outlined.Image

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(onTap = { if (uiHidden) restoreUi() })
            },
        contentAlignment = Alignment.Center,
    ) {
        if (isAudio) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 32.dp)) {
                Box(
                    Modifier.size(240.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFF1C1C1E)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = Color.White.copy(alpha = 0.35f), modifier = Modifier.size(72.dp))
                    if (item.albumArtUri != null) {
                        AsyncImage(
                            model = request,
                            imageLoader = thumbnailLoader,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Text(
                    text = item.displayName.substringBeforeLast('.'),
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 20.dp),
                )
                val subtitle = listOfNotNull(item.artist, item.album).joinToString(" \u2022 ")
                if (subtitle.isNotEmpty()) {
                    Text(
                        text = subtitle,
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        } else {
            AsyncImage(
                model = request,
                imageLoader = thumbnailLoader,
                contentDescription = item.displayName,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Type badge, tucked under the top bar.
        Text(
            text = if (isAudio) "AUDIO" else "PHOTO",
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = 16.dp, top = 108.dp)
                .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}
