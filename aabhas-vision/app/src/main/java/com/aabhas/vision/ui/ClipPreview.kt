package com.aabhas.vision.ui

import android.net.Uri
import android.widget.ImageView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay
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
    onPlaybackPositionChanged: (Long) -> Unit,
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

    // Keep the editor playhead synchronized with the real ExoPlayer position.
    // The callback is also sent once after pause so insertion uses the exact
    // paused position rather than the last one-second keyboard step.
    LaunchedEffect(playing, clip?.id, clip?.offsetMs, clip?.speed) {
        if (playing && clip != null && clip.kind != MediaKind.PHOTO) {
            while (true) {
                val timelinePosition = clip.offsetMs +
                    (player.currentPosition / clip.speed.coerceAtLeast(0.01f)).toLong()
                onPlaybackPositionChanged(timelinePosition.coerceAtMost(clip.offsetMs + clip.durationMs))
                delay(100L)
                if (!playing || !player.playWhenReady || player.playbackState == androidx.media3.common.Player.STATE_ENDED) break
            }
        } else if (!playing && clip != null && clip.kind != MediaKind.PHOTO && player.mediaItemCount > 0) {
            val timelinePosition = clip.offsetMs +
                (player.currentPosition / clip.speed.coerceAtLeast(0.01f)).toLong()
            onPlaybackPositionChanged(timelinePosition.coerceAtMost(clip.offsetMs + clip.durationMs))
        }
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
        ) {
            Text(
                "No media selected. Choose a video, music file, or photo.",
                modifier = Modifier.semantics {
                    contentDescription = "No media selected. Choose a video, music file, or photo."
                }
            )
        }

        !file.exists() || file.length() == 0L -> Box(
            modifier = modifier.fillMaxWidth().height(190.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("Selected media file is missing or empty.")
        }

        clip.kind == MediaKind.PHOTO -> AndroidView(
            factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } },
            update = { it.setImageURI(Uri.fromFile(file)) },
            modifier = modifier.fillMaxWidth().height(190.dp)
                .semantics { contentDescription = "Photo preview: ${file.name}" }
        )

        clip.kind == MediaKind.AUDIO || clip.kind == MediaKind.VOICE -> Column(
            modifier = modifier.fillMaxWidth().height(190.dp)
                .padding(16.dp)
                .semantics {
                    contentDescription = "Music preview. File ${file.name}. Duration ${clip.durationMs / 1000} seconds. ${if (playing) "Playing" else "Paused"}."
                },
            verticalArrangement = Arrangement.Center
        ) {
            Text("Music / Audio Preview", style = MaterialTheme.typography.titleMedium)
            Text(file.name, style = MaterialTheme.typography.bodyLarge)
            Text("Duration: ${clip.durationMs / 1000} seconds")
            Text(if (playing) "Playing audio" else "Audio ready. Use Play/Pause Selected Clip.")
        }

        else -> AndroidView(
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    this.player = player
                    useController = false
                    contentDescription = "Video preview player for ${file.name}"
                }
            },
            update = { it.player = player },
            modifier = modifier.fillMaxWidth().height(190.dp)
                .semantics { contentDescription = "Video preview: ${file.name}" }
        )
    }
}
