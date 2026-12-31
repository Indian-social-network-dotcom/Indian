package com.aabhas.vision.export

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.common.util.UnstableApi
import com.aabhas.vision.model.EditorProject
import com.aabhas.vision.model.MediaKind
import com.aabhas.vision.model.TimelineClip
import com.aabhas.vision.storage.ProjectStorage
import java.io.File

@UnstableApi
object TimelineExportManager {
    interface Callback {
        fun onStarted()
        fun onCompleted(output: File)
        fun onFailed(message: String)
    }

    fun exportMp4(context: Context, project: EditorProject, storage: ProjectStorage, output: File, callback: Callback) {
        val visualClips = project.clips
            .filter { it.kind == MediaKind.VIDEO || it.kind == MediaKind.CAMERA || it.kind == MediaKind.PHOTO }
            .sortedWith(compareBy<TimelineClip> { it.offsetMs }.thenBy { it.rowIndex })
        if (visualClips.isEmpty()) {
            callback.onFailed("Add at least one video or photo before exporting MP4")
            return
        }
        val hasReadableVisual = visualClips.any { clip ->
            val source = storage.mediaFile(project.id, clip.localFileName)
            source.exists() && source.length() > 0L
        }
        if (!hasReadableVisual) {
            callback.onFailed("The selected video or photo files could not be opened")
            return
        }

        val sequences = mutableListOf<EditedMediaItemSequence>()
        val visualRows = visualClips.groupBy { it.rowIndex }.toSortedMap()
        visualRows.values.forEach { rowClips ->
            val sequenceBuilder = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO))
            var sequenceEndMs = 0L
            rowClips.sortedBy { it.offsetMs }.forEach clipLoop@ { clip ->
                if (clip.offsetMs > sequenceEndMs) {
                    sequenceBuilder.addGap((clip.offsetMs - sequenceEndMs) * 1000L)
                    sequenceEndMs = clip.offsetMs
                }
                val source = storage.mediaFile(project.id, clip.localFileName)
                if (!source.exists() || source.length() == 0L) return@clipLoop
                val itemBuilder = MediaItem.Builder().setUri(Uri.fromFile(source))
                if (clip.kind == MediaKind.PHOTO) {
                    itemBuilder.setImageDurationMs((clip.endMs - clip.startMs).coerceAtLeast(1000L))
                } else {
                    itemBuilder.setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(clip.startMs)
                            .setEndPositionMs(clip.endMs)
                            .build()
                    )
                }
                val editedBuilder = EditedMediaItem.Builder(itemBuilder.build())
                    .setSpeed(constantSpeed(clip.speed))
                    .setRemoveAudio(clip.muted)
                if (clip.kind != MediaKind.PHOTO && !clip.muted) {
                    editedBuilder.setEffects(audioEffects(clip))
                }
                val edited = editedBuilder.build()
                sequenceBuilder.addItem(edited)
                sequenceEndMs = maxOf(sequenceEndMs, clip.offsetMs + clip.durationMs)
            }
            runCatching { sequenceBuilder.build() }.getOrNull()?.let { sequences += it }
        }

        val audioRows = project.clips
            .filter { it.kind == MediaKind.AUDIO || it.kind == MediaKind.VOICE }
            .groupBy { it.rowIndex }
            .toSortedMap()
        audioRows.values.forEach { rowClips ->
            val sequenceBuilder = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
            var sequenceEndMs = 0L
            rowClips.sortedBy { it.offsetMs }.filterNot { it.muted }.forEach clipLoop@ { clip ->
                if (clip.offsetMs > sequenceEndMs) {
                    sequenceBuilder.addGap((clip.offsetMs - sequenceEndMs) * 1000L)
                    sequenceEndMs = clip.offsetMs
                }
                val source = storage.mediaFile(project.id, clip.localFileName)
                if (!source.exists() || source.length() == 0L) return@clipLoop
                val mediaItem = MediaItem.Builder()
                    .setUri(Uri.fromFile(source))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(clip.startMs)
                            .setEndPositionMs(clip.endMs)
                            .build()
                    ).build()
                val edited = EditedMediaItem.Builder(mediaItem)
                    .setSpeed(constantSpeed(clip.speed))
                    .setRemoveVideo(true)
                    .setEffects(audioEffects(clip))
                    .build()
                sequenceBuilder.addItem(edited)
                sequenceEndMs = maxOf(sequenceEndMs, clip.offsetMs + clip.durationMs)
            }
            runCatching { sequenceBuilder.build() }.getOrNull()?.let { sequences += it }
        }
        if (sequences.isEmpty()) {
            callback.onFailed("No readable media clips were found in this project")
            return
        }

        output.parentFile?.mkdirs()
        output.delete()
        val composition = Composition.Builder(sequences).build()
        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    if (output.exists() && output.length() > 0L) callback.onCompleted(output)
                    else callback.onFailed("Export finished but the output file is empty")
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    callback.onFailed(exportException.message ?: "Media export failed")
                }
            })
            .build()
        try {
            callback.onStarted()
            transformer.start(composition, output.absolutePath)
        } catch (error: Exception) {
            callback.onFailed(error.message ?: "Unable to start video export")
        }
    }

    fun exportM4a(context: Context, project: EditorProject, storage: ProjectStorage, output: File, callback: Callback) {
        val rows = project.clips
            .filter { it.kind == MediaKind.AUDIO || it.kind == MediaKind.VOICE }
            .groupBy { it.rowIndex }
            .toSortedMap()
        val sequences = rows.values.mapNotNull { rowClips ->
            val builder = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
            var sequenceEndMs = 0L
            rowClips.sortedBy { it.offsetMs }.filterNot { it.muted }.forEach clipLoop@ { clip ->
                if (clip.offsetMs > sequenceEndMs) {
                    builder.addGap((clip.offsetMs - sequenceEndMs) * 1000L)
                    sequenceEndMs = clip.offsetMs
                }
                val source = storage.mediaFile(project.id, clip.localFileName)
                if (!source.exists() || source.length() == 0L) return@clipLoop
                val mediaItem = MediaItem.Builder().setUri(Uri.fromFile(source))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(clip.startMs)
                            .setEndPositionMs(clip.endMs)
                            .build()
                    ).build()
                builder.addItem(EditedMediaItem.Builder(mediaItem)
                    .setSpeed(constantSpeed(clip.speed))
                    .setRemoveVideo(true)
                    .setEffects(audioEffects(clip))
                    .build())
                sequenceEndMs = maxOf(sequenceEndMs, clip.offsetMs + clip.durationMs)
            }
            runCatching { builder.build() }.getOrNull()
        }
        if (sequences.isEmpty()) {
            callback.onFailed("Add an audio or voice clip before exporting M4A")
            return
        }
        output.parentFile?.mkdirs()
        output.delete()
        val composition = Composition.Builder(sequences).build()
        val transformer = Transformer.Builder(context)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    if (output.exists() && output.length() > 0L) callback.onCompleted(output)
                    else callback.onFailed("Audio export finished but the output file is empty")
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    callback.onFailed(exportException.message ?: "Audio export failed")
                }
            }).build()
        try {
            callback.onStarted()
            transformer.start(composition, output.absolutePath)
        } catch (error: Exception) {
            callback.onFailed(error.message ?: "Unable to start audio export")
        }
    }


    private fun audioEffects(clip: TimelineClip): Effects {
        val processors = if (clip.volume != 1f || (clip.echoEnabled && clip.echoLevel > 0)) {
            listOf(ClipAudioProcessor(clip.volume, clip.echoEnabled, clip.echoLevel))
        } else {
            emptyList()
        }
        return Effects(processors, emptyList())
    }

    private fun constantSpeed(value: Float): SpeedProvider = object : SpeedProvider {
        private val speed = value.coerceIn(0.25f, 3f)
        override fun getSpeed(timeUs: Long): Float = speed
        override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
    }
}
