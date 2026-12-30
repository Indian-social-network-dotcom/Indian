package com.aabhas.vision.ui

import android.net.Uri
import android.widget.ImageView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.aabhas.vision.model.MediaKind
import com.aabhas.vision.model.TimelineClip
import java.io.File

@OptIn(UnstableApi::class)
@Composable
fun ClipPreview(
    file: File?,
    clip: TimelineClip?,
    cursorMs: Long,
    playing: Boolean,
    volume: Float,
    muted: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val player = remember { ExoPlayer.Builder(context).build() }

    DisposableEffect(player) {
        onDispose { player.release() }
    }

    LaunchedEffect(file?.absolutePath, clip?.id, clip?.startMs, clip?.endMs, clip?.speed) {
        if (file != null && file.exists() && clip != null && clip.kind != MediaKind.PHOTO) {
            val item = MediaItem.Builder()
                .setUri(Uri.fromFile(file))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.startMs)
                        .setEndPositionMs(clip.endMs)
                        .build()
                )
                .build()
            player.setMediaItem(item)
            player.setPlaybackSpeed(clip.speed.coerceIn(0.25f, 3f))
            player.volume = if (muted) 0f else volume.coerceIn(0f, 2f)
            player.prepare()
            val relative = (cursorMs - clip.offsetMs).coerceAtLeast(0L)
            player.seekTo((relative * clip.speed).toLong())
            player.playWhenReady = playing
        } else {
            player.pause()
            player.clearMediaItems()
        }
    }

    LaunchedEffect(playing) {
        player.playWhenReady = playing
    }

    LaunchedEffect(volume, muted) {
        player.volume = if (muted) 0f else volume.coerceIn(0f, 2f)
    }

    LaunchedEffect(cursorMs, clip?.offsetMs, clip?.startMs, clip?.speed) {
        if (clip != null && player.mediaItemCount > 0 && !playing) {
            val relative = (cursorMs - clip.offsetMs).coerceAtLeast(0L)
            player.seekTo((relative * clip.speed).toLong())
        }
    }

    when {
        file == null || clip == null -> Box(
            modifier = modifier.fillMaxWidth().height(190.dp),
            contentAlignment = Alignment.Center
        ) { Text("No clip selected. Add a video, audio, or photo.") }

        clip.kind == MediaKind.PHOTO -> AndroidView(
            factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } },
            update = { it.setImageURI(Uri.fromFile(file)) },
            modifier = modifier.fillMaxWidth().height(190.dp)
                .semantics { contentDescription = "Photo preview: ${file.name}" }
        )

        else -> AndroidView(
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    this.player = player
                    useController = false
                    contentDescription = "Media preview player for ${file.name}"
                }
            },
            update = { it.player = player },
            modifier = modifier.fillMaxWidth().height(190.dp)
                .semantics { contentDescription = "Media preview: ${file.name}" }
        )
    }
}
