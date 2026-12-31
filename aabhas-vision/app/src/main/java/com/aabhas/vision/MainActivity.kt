package com.aabhas.vision

import android.Manifest
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import com.aabhas.vision.audio.VoiceAnnouncer
import com.aabhas.vision.export.MediaGalleryExporter
import com.aabhas.vision.export.TimelineExportManager
import androidx.media3.common.util.UnstableApi
import com.aabhas.vision.input.EditorCommand
import com.aabhas.vision.input.KeyboardMapper
import com.aabhas.vision.model.*
import com.aabhas.vision.state.UndoRedoManager
import com.aabhas.vision.storage.ProjectStorage
import com.aabhas.vision.timeline.TimelineEngine
import com.aabhas.vision.ui.*
import java.io.File
import java.util.UUID

private enum class Screen { HOME, SETUP, START_GESTURE, EDITOR, GESTURES, KEYBOARD }

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private lateinit var storage: ProjectStorage
    private lateinit var exporter: MediaGalleryExporter
    private lateinit var announcer: VoiceAnnouncer
    private val history = UndoRedoManager(maxSteps = 30)

    private var currentProjectState: EditorProject? = null
    private var externalProjectPending = false
    private var onExternalCommand: ((EditorCommand) -> Unit)? = null
    private var activeVoiceRecorder: MediaRecorder? = null
    private var activeVoiceFile: File? = null
    private var activeVoiceProject: EditorProject? = null
    private lateinit var audioPermissionLauncher: androidx.activity.result.ActivityResultLauncher<String>
    private lateinit var cameraCaptureLauncher: androidx.activity.result.ActivityResultLauncher<Uri>
    private var pendingCameraFile: File? = null
    private var pendingCameraProject: EditorProject? = null

    private val unifiedPicker = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        val project = currentProjectState ?: return@registerForActivityResult
        if (uris.isEmpty()) {
            announcer.speak("Media selection cancelled")
            return@registerForActivityResult
        }
        var updated = project
        var added = 0
        var failed = 0
        uris.forEach { uri ->
            runCatching {
                val kind = resolveMediaKind(uri)
                val ext = when (kind) {
                    MediaKind.AUDIO -> "m4a"
                    MediaKind.PHOTO -> "jpg"
                    else -> "mp4"
                }
                val copied = storage.copyMediaToProject(project.id, uri, ext)
                val durationMs = if (kind == MediaKind.PHOTO) 5000L else probeDurationMs(copied)
                TimelineEngine.addClipAtCursor(updated, kind, copied.name, durationMs)
            }.onSuccess { next ->
                updated = next
                added++
            }.onFailure {
                failed++
            }
        }
        if (added > 0) {
            history.record(project)
            storage.saveProject(updated)
            currentProjectState = updated
            externalProjectPending = true
            onExternalCommand?.invoke(EditorCommand.FocusTimeline)
        }
        val resultMessage = when {
            added > 0 && failed > 0 -> "$added media files added. $failed could not be opened"
            added > 0 -> "$added media files added to timeline"
            else -> "No media could be added. Please choose accessible video, music, or photo files"
        }
        announcer.speak(resultMessage)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        storage = ProjectStorage(this)
        exporter = MediaGalleryExporter(this)
        announcer = VoiceAnnouncer(this)
        audioPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val pending = activeVoiceProject
            if (granted && pending != null) startVoiceRecording(pending)
            else announcer.speak("Microphone permission was not granted")
        }
        cameraCaptureLauncher = registerForActivityResult(ActivityResultContracts.CaptureVideo()) { saved ->
            val file = pendingCameraFile
            val base = pendingCameraProject
            pendingCameraFile = null
            pendingCameraProject = null
            if (saved && file != null && base != null && file.exists() && file.length() > 0L) {
                history.record(base)
                val updated = TimelineEngine.addClipAtCursor(base, MediaKind.CAMERA, file.name, probeDurationMs(file))
                storage.saveProject(updated)
                currentProjectState = updated
                externalProjectPending = true
                onExternalCommand?.invoke(EditorCommand.FocusTimeline)
                announcer.speak("Camera video added to timeline")
            } else {
                file?.delete()
                announcer.speak("Camera recording cancelled")
            }
        }

        setContent {
            MaterialTheme {
                var screen by remember { mutableStateOf(Screen.HOME) }
                var projects by remember { mutableStateOf(storage.listProjects()) }
                var project by remember { mutableStateOf<EditorProject?>(null) }
                var gesturesActive by remember { mutableStateOf(false) }
                var sideIndex by remember { mutableStateOf(SideAction.entries.indexOf(SideAction.PICK_MEDIA).coerceAtLeast(0)) }
                var status by remember { mutableStateOf("Ready") }
                var infoReturnScreen by remember { mutableStateOf(Screen.HOME) }
                var finalPreviewFile by remember { mutableStateOf<File?>(null) }
                var finalPreviewKey by remember { mutableStateOf<Int?>(null) }
                var finalPreviewActive by remember { mutableStateOf(false) }

                fun exitApp() {
                    gesturesActive = false
                    announcer.speak("Exiting Sadre Editor")
                    finishAndRemoveTask()
                }

                BackHandler {
                    when (screen) {
                        Screen.HOME -> exitApp()
                        Screen.SETUP -> screen = Screen.HOME
                        Screen.START_GESTURE -> {
                            projects = storage.listProjects()
                            screen = Screen.HOME
                        }
                        Screen.EDITOR -> {
                            gesturesActive = false
                            screen = Screen.START_GESTURE
                            announcer.speak("Back to project options")
                        }
                        Screen.GESTURES, Screen.KEYBOARD -> {
                            screen = infoReturnScreen
                        }
                    }
                }

                fun handleSideAction(action: SideAction, idx: Int) {
                    sideIndex = idx
                    var cur = project ?: return
                    fun targetClip(): TimelineClip? {
                        val clip = TimelineEngine.clipAtCursor(cur)
                        if (clip == null) {
                            status = "No clip at the timeline cursor. Move the cursor onto a clip first."
                            announcer.speak(status)
                        }
                        return clip
                    }
                    if (action != SideAction.PLAY_FINAL && finalPreviewActive) {
                        finalPreviewActive = false
                        cur = cur.copy(isPlayingFinal = false)
                        project = cur
                    }
                    when (action) {
                        SideAction.GO_TO_TIMELINE -> {
                            gesturesActive = true
                            val clip = TimelineEngine.activeClip(cur)
                            status = "Timeline focus: row ${cur.activeRow + 1}, cursor ${cur.cursorMs} ms, clip ${clip?.kind ?: "none"}"
                            announcer.speak(status)
                        }
                        SideAction.PICK_MEDIA -> {
                            currentProjectState = cur
                            unifiedPicker.launch(arrayOf("video/*", "audio/*", "image/*"))
                        }
                        SideAction.EXTRACT_AUDIO_TOGGLE -> {
                            val clip = targetClip()
                            if (clip?.kind == MediaKind.PHOTO) {
                                status = "A photo has no audio to extract"
                                announcer.speak(status)
                            } else if (clip != null && (clip.kind == MediaKind.VIDEO || clip.kind == MediaKind.CAMERA)) {
                                history.record(cur)
                                val next = TimelineEngine.updateClip(cur, clip.id) {
                                    it.copy(kind = MediaKind.AUDIO, rowIndex = 1)
                                }.copy(activeRow = 1, activeClipId = clip.id, extractAudioOnly = true)
                                project = next
                                storage.saveProject(next)
                                status = "Audio extracted from selected video clip. It is now on the audio track."
                                announcer.speak(status)
                            } else {
                                history.record(cur)
                                val next = cur.copy(extractAudioOnly = !cur.extractAudioOnly)
                                project = next
                                storage.saveProject(next)
                                status = if (next.extractAudioOnly) {
                                    "Extract Audio Only is on for newly added videos"
                                } else {
                                    "Extract Audio Only is off"
                                }
                                announcer.speak(status)
                            }
                        }
                        SideAction.RECORD_VOICE -> {
                            if (activeVoiceRecorder != null) {
                                stopVoiceRecording()
                                status = "Voice recording saved"
                            } else if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                startVoiceRecording(cur)
                                status = "Voice recording started. Activate Voice Record again to stop"
                            } else {
                                activeVoiceProject = cur
                                audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                status = "Requesting microphone permission"
                            }
                            announcer.speak(status)
                        }
                        SideAction.RECORD_CAMERA -> {
                            val mediaDir = File(storage.projectDir(cur.id), "media").apply { mkdirs() }
                            val output = File(mediaDir, "camera_${System.currentTimeMillis()}.mp4")
                            pendingCameraFile = output
                            pendingCameraProject = cur
                            val outputUri = FileProvider.getUriForFile(this@MainActivity, "${packageName}.fileprovider", output)
                            cameraCaptureLauncher.launch(outputUri)
                            announcer.playTick()
                            status = "Opening camera recorder"
                            announcer.speak(status)
                        }
                        SideAction.ECHO_TOGGLE -> {
                            val clip = targetClip() ?: return
                            if (clip.kind == MediaKind.PHOTO) {
                                status = "This photo clip has no audio for this option"
                                announcer.speak(status)
                                return
                            }
                            history.record(cur)
                            val next = TimelineEngine.updateClip(cur, clip.id) {
                                it.copy(echoEnabled = !it.echoEnabled, echoLevel = if (!it.echoEnabled && it.echoLevel == 0) 10 else it.echoLevel)
                            }
                            project = next
                            if (next != cur) announcer.playTick()
                            storage.saveProject(next)
                            val changed = next.clips.firstOrNull { it.id == clip.id }
                            status = if (changed?.echoEnabled == true) "Echo on" else "Echo off"
                            announcer.speak(status)
                        }
                        SideAction.ECHO_PLUS -> {
                            val clip = targetClip() ?: return
                            if (clip.kind == MediaKind.PHOTO) {
                                status = "This photo clip has no audio for this option"
                                announcer.speak(status)
                                return
                            }
                            history.record(cur)
                            val next = TimelineEngine.updateClip(cur, clip.id) {
                                it.copy(echoEnabled = true, echoLevel = (it.echoLevel + 2).coerceAtMost(100))
                            }
                            project = next
                            if (next != cur) announcer.playTick()
                            storage.saveProject(next)
                            val lvl = next.clips.firstOrNull { it.id == clip.id }?.echoLevel ?: 0
                            status = "Echo $lvl"
                            announcer.speak(status)
                        }
                        SideAction.ECHO_MINUS -> {
                            val clip = targetClip() ?: return
                            if (clip.kind == MediaKind.PHOTO) {
                                status = "This photo clip has no audio for this option"
                                announcer.speak(status)
                                return
                            }
                            history.record(cur)
                            val next = TimelineEngine.updateClip(cur, clip.id) {
                                it.copy(echoLevel = (it.echoLevel - 2).coerceAtLeast(0))
                            }
                            project = next
                            if (next != cur) announcer.playTick()
                            storage.saveProject(next)
                            val lvl = next.clips.firstOrNull { it.id == clip.id }?.echoLevel ?: 0
                            status = "Echo $lvl"
                            announcer.speak(status)
                        }
                        SideAction.VOLUME_PLUS -> {
                            val clip = targetClip() ?: return
                            if (clip.kind == MediaKind.PHOTO) {
                                status = "This photo clip has no audio for this option"
                                announcer.speak(status)
                                return
                            }
                            history.record(cur)
                            val next = TimelineEngine.updateClip(cur, clip.id) {
                                it.copy(volume = (it.volume + 0.1f).coerceAtMost(2.0f))
                            }
                            project = next
                            if (next != cur) announcer.playTick()
                            storage.saveProject(next)
                            val level = next.clips.firstOrNull { it.id == clip.id }?.volume ?: 1f
                            status = "Volume ${(level * 100).toInt()} percent"
                            announcer.speak(status)
                        }
                        SideAction.VOLUME_MINUS -> {
                            val clip = targetClip() ?: return
                            if (clip.kind == MediaKind.PHOTO) {
                                status = "This photo clip has no audio for this option"
                                announcer.speak(status)
                                return
                            }
                            history.record(cur)
                            val next = TimelineEngine.updateClip(cur, clip.id) {
                                it.copy(volume = (it.volume - 0.1f).coerceAtLeast(0.0f))
                            }
                            project = next
                            if (next != cur) announcer.playTick()
                            storage.saveProject(next)
                            val level = next.clips.firstOrNull { it.id == clip.id }?.volume ?: 1f
                            status = "Volume ${(level * 100).toInt()} percent"
                            announcer.speak(status)
                        }
                        SideAction.MUTE_TOGGLE -> {
                            val clip = targetClip() ?: return
                            if (clip.kind == MediaKind.PHOTO) {
                                status = "This photo clip has no audio for this option"
                                announcer.speak(status)
                                return
                            }
                            history.record(cur)
                            val next = TimelineEngine.updateClip(cur, clip.id) { it.copy(muted = !it.muted) }
                            project = next
                            if (next != cur) announcer.playTick()
                            storage.saveProject(next)
                            val muted = next.clips.firstOrNull { it.id == clip.id }?.muted == true
                            status = if (muted) "Clip muted" else "Clip unmuted"
                            announcer.speak(status)
                        }
                        SideAction.SPEED_PLUS -> {
                            val clip = targetClip() ?: return
                            history.record(cur)
                            val next = TimelineEngine.updateClip(cur, clip.id) {
                                it.copy(speed = (it.speed + 0.25f).coerceAtMost(3.0f))
                            }
                            project = next
                            if (next != cur) announcer.playTick()
                            storage.saveProject(next)
                            val speed = next.clips.firstOrNull { it.id == clip.id }?.speed ?: 1f
                            status = "Speed ${speed} times"
                            announcer.speak(status)
                        }
                        SideAction.SPEED_MINUS -> {
                            val clip = targetClip() ?: return
                            history.record(cur)
                            val next = TimelineEngine.updateClip(cur, clip.id) {
                                it.copy(speed = (it.speed - 0.25f).coerceAtLeast(0.25f))
                            }
                            project = next
                            if (next != cur) announcer.playTick()
                            storage.saveProject(next)
                            val speed = next.clips.firstOrNull { it.id == clip.id }?.speed ?: 1f
                            status = "Speed ${speed} times"
                            announcer.speak(status)
                        }
                        SideAction.DELETE_CLIP -> {
                            val clip = TimelineEngine.clipAtCursor(cur)
                            if (clip == null) {
                                status = "No clip at the timeline cursor. Move the cursor onto a clip first."
                                announcer.speak(status)
                            } else {
                                history.record(cur)
                                val next = TimelineEngine.deleteActiveClip(cur)
                                project = next
                                storage.saveProject(next)
                                announcer.playTick()
                                status = "Deleted " + clip.kind + " clip. Timeline cursor moved to the next available clip."
                                announcer.speak(status)
                            }
                        }
                        SideAction.UNDO -> {
                            val prev = history.undo(cur)
                            if (prev != null) {
                                project = prev
                                storage.saveProject(prev)
                                status = "Undo: restored"
                                announcer.speak(status)
                            }
                        }
                        SideAction.REDO -> {
                            val next = history.redo(cur)
                            if (next != null) {
                                project = next
                                storage.saveProject(next)
                                status = "Redo: applied"
                                announcer.speak(status)
                            }
                        }
                        SideAction.PLAY_FINAL -> {
                            val currentKey = cur.clips.hashCode()
                            if (finalPreviewActive && cur.isPlayingFinal && finalPreviewKey == currentKey) {
                                val paused = cur.copy(isPlayingFinal = false)
                                project = paused
                                finalPreviewActive = false
                                status = "Final preview paused. You can continue editing."
                                announcer.speak(status)
                            } else if (finalPreviewFile != null && finalPreviewFile!!.exists() &&
                                finalPreviewKey == currentKey) {
                                val playing = cur.copy(cursorMs = 0L, isPlayingFinal = true)
                                project = playing
                                finalPreviewActive = true
                                status = "Playing complete edited timeline preview"
                                announcer.speak(status)
                            } else {
                                val hasVisual = cur.clips.any { it.kind == MediaKind.VIDEO || it.kind == MediaKind.CAMERA || it.kind == MediaKind.PHOTO }
                                val output = File(cacheDir, "${cur.id}_final_preview.${if (hasVisual) "mp4" else "m4a"}")
                                finalPreviewActive = false
                                project = cur.copy(isPlayingFinal = false)
                                val callback = object : TimelineExportManager.Callback {
                                    override fun onStarted() {
                                        status = "Preparing complete timeline preview. Editing remains unlocked."
                                        announcer.speak(status)
                                    }
                                    override fun onCompleted(output: File) {
                                        finalPreviewFile = output
                                        finalPreviewKey = currentKey
                                        finalPreviewActive = true
                                        val latest = project ?: cur
                                        project = latest.copy(cursorMs = 0L, isPlayingFinal = true)
                                        status = "Final timeline preview ready. You can pause and edit again."
                                        announcer.speak(status)
                                    }
                                    override fun onFailed(message: String) {
                                        finalPreviewActive = false
                                        status = "Final preview failed: $message"
                                        announcer.speak(status)
                                    }
                                }
                                if (hasVisual) {
                                    TimelineExportManager.exportMp4(this@MainActivity, cur, storage, output, callback)
                                } else {
                                    TimelineExportManager.exportM4a(this@MainActivity, cur, storage, output, callback)
                                }
                            }
                        }
                        SideAction.EXPORT_MP4 -> {
                            val output = File(cacheDir, "${cur.id}_export.mp4")
                            TimelineExportManager.exportMp4(this@MainActivity, cur, storage, output,
                                object : TimelineExportManager.Callback {
                                    override fun onStarted() {
                                        status = "Exporting edited video. Please wait"
                                        announcer.speak(status)
                                    }
                                    override fun onCompleted(output: File) {
                                        runCatching { exporter.saveMp4ToGallery(output, cur.name) }
                                            .onSuccess { uri ->
                                                if (uri != null) {
                                                    status = "Finished video saved to Movies/SadreEditor"
                                                    announcer.speak(status)
                                                    exporter.shareUri(uri, "video/mp4")
                                                } else {
                                                    status = "Video rendered but could not be saved to Gallery"
                                                    announcer.speak(status)
                                                }
                                            }
                                            .onFailure { error ->
                                                status = "Gallery save failed: ${error.message ?: "unknown error"}"
                                                announcer.speak(status)
                                            }
                                    }
                                    override fun onFailed(message: String) {
                                        status = "Video export failed: $message"
                                        announcer.speak(status)
                                    }
                                })
                        }
                        SideAction.EXPORT_M4A -> {
                            val output = File(cacheDir, "${cur.id}_audio.m4a")
                            TimelineExportManager.exportM4a(this@MainActivity, cur, storage, output,
                                object : TimelineExportManager.Callback {
                                    override fun onStarted() {
                                        status = "Exporting edited audio. Please wait"
                                        announcer.speak(status)
                                    }
                                    override fun onCompleted(output: File) {
                                        runCatching { exporter.saveM4aToMusic(output, cur.name) }
                                            .onSuccess { uri ->
                                                if (uri != null) {
                                                    status = "Finished audio saved to Music/SadreEditor"
                                                    announcer.speak(status)
                                                    exporter.shareUri(uri, "audio/mp4")
                                                } else {
                                                    status = "Audio rendered but could not be saved to Music"
                                                    announcer.speak(status)
                                                }
                                            }
                                            .onFailure { error ->
                                                status = "Audio save failed: ${error.message ?: "unknown error"}"
                                                announcer.speak(status)
                                            }
                                    }
                                    override fun onFailed(message: String) {
                                        status = "Audio export failed: $message"
                                        announcer.speak(status)
                                    }
                                })
                        }
                    }
                }

                fun handleCommand(cmd: EditorCommand) {
                    var cur = project ?: return
                    val actions = SideAction.entries
                    if (finalPreviewActive) {
                        finalPreviewActive = false
                        cur = cur.copy(isPlayingFinal = false)
                        project = cur
                    }
                    when (cmd) {
                        EditorCommand.StepForward1sPause -> {
                            val position = cur.cursorMs + 1000L
                            val target = TimelineEngine.clipAtCursor(cur.copy(cursorMs = position))
                            val next = cur.copy(
                                cursorMs = position,
                                activeRow = target?.rowIndex ?: cur.activeRow,
                                activeClipId = target?.id ?: cur.activeClipId,
                                isPlayingFinal = false
                            )
                            project = next
                            storage.saveProject(next)
                            status = "Cursor ${next.cursorMs} ms"
                            announcer.speak(status)
                        }
                        EditorCommand.StepBack1s -> {
                            val position = (cur.cursorMs - 1000L).coerceAtLeast(0L)
                            val target = TimelineEngine.clipAtCursor(cur.copy(cursorMs = position))
                            val next = cur.copy(
                                cursorMs = position,
                                activeRow = target?.rowIndex ?: cur.activeRow,
                                activeClipId = target?.id ?: cur.activeClipId
                            )
                            project = next
                            storage.saveProject(next)
                            status = "Cursor ${next.cursorMs} ms"
                            announcer.speak(status)
                        }
                        EditorCommand.RowUpSync -> {
                            val next = TimelineEngine.moveRowSync(cur, -1)
                            project = next
                            storage.saveProject(next)
                            status = "Row ${next.activeRow + 1} synced at ${next.cursorMs} ms"
                            announcer.speak(status)
                        }
                        EditorCommand.RowDownSync -> {
                            val next = TimelineEngine.moveRowSync(cur, 1)
                            project = next
                            storage.saveProject(next)
                            status = "Row ${next.activeRow + 1} synced at ${next.cursorMs} ms"
                            announcer.speak(status)
                        }
                        EditorCommand.NextClipPart -> {
                            val next = TimelineEngine.movePartInRow(cur, 1)
                            project = next
                            storage.saveProject(next)
                            status = "Next part at ${next.cursorMs} ms"
                            announcer.speak(status)
                        }
                        EditorCommand.PrevClipPart -> {
                            val next = TimelineEngine.movePartInRow(cur, -1)
                            project = next
                            storage.saveProject(next)
                            status = "Previous part at ${next.cursorMs} ms"
                            announcer.speak(status)
                        }
                        EditorCommand.TrimRight -> {
                            history.record(cur)
                            val next = TimelineEngine.trimRight(cur)
                            project = next
                            if (next != cur) {
                                announcer.playTick()
                                status = "Trimmed right"
                            } else {
                                status = "Nothing to trim at the cursor"
                            }
                            storage.saveProject(next)
                            announcer.speak(status)
                        }
                        EditorCommand.TrimLeft -> {
                            history.record(cur)
                            val next = TimelineEngine.trimLeft(cur)
                            project = next
                            if (next != cur) {
                                announcer.playTick()
                                status = "Trimmed left"
                            } else {
                                status = "Nothing to trim at the cursor"
                            }
                            storage.saveProject(next)
                            announcer.speak(status)
                        }
                        EditorCommand.SplitAtCursor -> {
                            history.record(cur)
                            val next = TimelineEngine.splitAtCursor(cur)
                            project = next
                            if (next != cur) {
                                announcer.playTick()
                                status = "Split at ${cur.cursorMs} ms"
                            } else {
                                status = "Cannot split at this cursor position"
                            }
                            storage.saveProject(next)
                            announcer.speak(status)
                        }
                        EditorCommand.JumpForward5sPlay -> {
                            val position = cur.cursorMs + 5000L
                            val clip = cur.clips.firstOrNull { position >= it.offsetMs && position < it.offsetMs + it.durationMs }
                            finalPreviewActive = false
                            val next = cur.copy(cursorMs = position, activeRow = clip?.rowIndex ?: cur.activeRow, activeClipId = clip?.id ?: cur.activeClipId, isPlayingFinal = clip != null)
                            project = next
                            storage.saveProject(next)
                            status = if (clip != null) "Moved forward five seconds and playing clip under cursor" else "Moved forward five seconds. No clip at cursor"
                            announcer.speak(status)
                        }
                        EditorCommand.JumpBack5sPlay -> {
                            val position = (cur.cursorMs - 5000L).coerceAtLeast(0L)
                            val clip = cur.clips.firstOrNull { position >= it.offsetMs && position < it.offsetMs + it.durationMs }
                            finalPreviewActive = false
                            val next = cur.copy(cursorMs = position, activeRow = clip?.rowIndex ?: cur.activeRow, activeClipId = clip?.id ?: cur.activeClipId, isPlayingFinal = clip != null)
                            project = next
                            storage.saveProject(next)
                            status = if (clip != null) "Moved back five seconds and playing clip under cursor" else "Moved back five seconds. No clip at cursor"
                            announcer.speak(status)
                        }
                        EditorCommand.SoloTogglePlay -> {
                            val clip = TimelineEngine.clipAtCursor(cur)
                            if (clip == null) {
                                project = cur.copy(isPlayingFinal = false)
                                status = "No clip under the timeline cursor"
                            } else {
                                val isSameClipPlaying = cur.isPlayingFinal && cur.activeClipId == clip.id && !finalPreviewActive
                                finalPreviewActive = false
                                val next = cur.copy(
                                    activeRow = clip.rowIndex,
                                    activeClipId = clip.id,
                                    soloClipId = clip.id,
                                    isPlayingFinal = !isSameClipPlaying
                                )
                                project = next
                                status = if (next.isPlayingFinal) "Playing only the clip under cursor from cursor position" else "Selected clip paused at cursor"
                            }
                            announcer.speak(status)
                        }
                        EditorCommand.FocusTimeline -> {
                            val external = currentProjectState
                            val next = if (externalProjectPending && external?.id == cur.id) external else cur
                            project = next
                            currentProjectState = next
                            externalProjectPending = false
                            status = "Timeline updated"
                            announcer.speak(status)
                        }
                        EditorCommand.NextSideOption -> {
                            sideIndex = (sideIndex + 1) % actions.size
                            status = actions[sideIndex].label
                            announcer.speak(status)
                        }
                        EditorCommand.PrevSideOption -> {
                            sideIndex = if (sideIndex - 1 < 0) actions.lastIndex else sideIndex - 1
                            status = actions[sideIndex].label
                            announcer.speak(status)
                        }
                        EditorCommand.ActivateSideOption -> handleSideAction(actions[sideIndex], sideIndex)
                        EditorCommand.Undo -> handleSideAction(SideAction.UNDO, sideIndex)
                        EditorCommand.Redo -> handleSideAction(SideAction.REDO, sideIndex)
                    }
                }

                onExternalCommand = { handleCommand(it) }

                when (screen) {
                    Screen.HOME -> HomeScreen(
                        projects = projects,
                        onNewProject = {
                            history.clear()
                            currentProjectState = null
                            externalProjectPending = false
                            screen = Screen.SETUP
                        },
                        onOpenProject = {
                            history.clear()
                            val loaded = storage.loadProject(it.id) ?: it
                            project = loaded
                            currentProjectState = loaded
                            externalProjectPending = false
                            gesturesActive = true
                            sideIndex = SideAction.entries.indexOf(SideAction.PICK_MEDIA).coerceAtLeast(0)
                            screen = Screen.EDITOR
                            announcer.speak("Editor opened. Choose Media is selected. The system media picker will open for video, music, or photo selection.")
                        },
                        onOpenGestures = { infoReturnScreen = Screen.HOME; screen = Screen.GESTURES },
                        onOpenKeyboard = { infoReturnScreen = Screen.HOME; screen = Screen.KEYBOARD },
                        onExitApp = { exitApp() },
                        announcer = announcer
                    )
                    Screen.SETUP -> FrameSetupScreen(
                        onBack = { screen = Screen.HOME },
                        announcer = announcer,
                        onNext = { name, aspect ->
                            val newProj = EditorProject(
                                id = UUID.randomUUID().toString(),
                                name = name,
                                aspect = aspect
                            )
                            storage.saveProject(newProj)
                            projects = storage.listProjects()
                            project = newProj
                            currentProjectState = newProj
                            externalProjectPending = false
                            gesturesActive = true
                            sideIndex = SideAction.entries.indexOf(SideAction.PICK_MEDIA).coerceAtLeast(0)
                            screen = Screen.EDITOR
                            announcer.speak("Editor opened. Choose Media is selected. The system media picker will open for video, music, or photo selection.")
                        }
                    )
                    Screen.START_GESTURE -> project?.let { cur ->
                        StartGestureEditingScreen(
                            project = cur,
                            onStartEditing = {
                                gesturesActive = true
                                sideIndex = SideAction.entries.indexOf(SideAction.PICK_MEDIA).coerceAtLeast(0)
                                screen = Screen.EDITOR
                                announcer.speak("Gesture editing started. Built in voice reader is ready. Selected option: Choose Video, Music, or Photo. Swipe left to right for next option, swipe right to left for previous option, double tap to activate.")
                            },
                            onOpenGestures = { infoReturnScreen = Screen.START_GESTURE; screen = Screen.GESTURES },
                            onOpenKeyboard = { infoReturnScreen = Screen.START_GESTURE; screen = Screen.KEYBOARD },
                            onExitApp = { exitApp() },
                            announcer = announcer
                        )
                    }
                    Screen.EDITOR -> project?.let { cur ->
                        EditorScreen(
                            project = cur,
                            gesturesActive = gesturesActive,
                            selectedSideIndex = sideIndex,
                            statusAnnouncement = status,
                            previewFile = TimelineEngine.activeClip(cur)?.let { storage.mediaFile(cur.id, it.localFileName) },
                            activeClip = TimelineEngine.activeClip(cur),
                            finalPreviewFile = finalPreviewFile,
                            finalPreviewActive = finalPreviewActive,
                            onSelectClip = { selected ->
                                finalPreviewActive = false
                                val next = cur.copy(activeRow = selected.rowIndex, activeClipId = selected.id, cursorMs = selected.offsetMs, isPlayingFinal = false)
                                project = next
                                storage.saveProject(next)
                                status = "Selected ${selected.kind} clip on track ${selected.rowIndex + 1}"
                                announcer.speak(status)
                            },
                            onSetCursor = { positionMs ->
                                finalPreviewActive = false
                                val position = positionMs.coerceAtLeast(0L)
                                val target = TimelineEngine.clipAtCursor(cur.copy(cursorMs = position))
                                val next = cur.copy(
                                    cursorMs = position,
                                    activeRow = target?.rowIndex ?: cur.activeRow,
                                    activeClipId = target?.id ?: cur.activeClipId,
                                    isPlayingFinal = false
                                )
                                project = next
                                currentProjectState = next
                                storage.saveProject(next)
                                status = target?.let { "Cursor on ${it.kind} clip at ${next.cursorMs} milliseconds" }
                                    ?: "Cursor moved to empty timeline at ${next.cursorMs} milliseconds"
                                announcer.speak(status)
                            },
                            onPlaybackPositionChanged = { positionMs ->
                                val latest = project ?: cur
                                if (latest.id == cur.id && latest.cursorMs != positionMs) {
                                    val next = latest.copy(cursorMs = positionMs.coerceAtLeast(0L))
                                    project = next
                                    currentProjectState = next
                                }
                            },
                            onCommand = { handleCommand(it) },
                            onDoubleTap = { handleSideAction(SideAction.entries[sideIndex], sideIndex) },
                            onTwoFingerTap = { handleCommand(EditorCommand.StepBack1s) },
                            onSideAction = { action, idx -> handleSideAction(action, idx) },
                            onPickMedia = { handleSideAction(SideAction.PICK_MEDIA, SideAction.entries.indexOf(SideAction.PICK_MEDIA)) },
                            onExitApp = { exitApp() },
                            announcer = announcer
                        )
                    }
                    Screen.GESTURES -> InfoListScreen(
                        title = "Gesture List",
                        lines = listOf(
                            "Single Tap: 1s forward + pause",
                            "Two-Finger Tap: 1s back",
                            "Swipe Left / Right: Side options",
                            "Double Tap: Activate selected side option",
                            "Up-to-Down / Down-to-Up: Row sync",
                            "Two-Finger Swipe L/R: Next / Prev split part",
                            "L-Shape: Trim Right | Down+Left: Trim Left | Right+Down: Split",
                            "Left+Up (L): +5s play | Right+Up (J): -5s play | Left+Down (K): Solo play"
                        ),
                        onBack = { screen = infoReturnScreen },
                        announcer = announcer
                    )
                    Screen.KEYBOARD -> InfoListScreen(
                        title = "Keyboard List",
                        lines = listOf(
                            "Arrows: 1s step & row sync",
                            "L / J / K: +5s play / -5s play / Solo play",
                            "T: Go to Timeline",
                            "S: Split | A: Trim Left | F: Trim Right",
                            "U: Undo | R: Redo"
                        ),
                        onBack = { screen = infoReturnScreen },
                        announcer = announcer
                    )
                }
            }
        }
        announcer.speak("Sadre Video Editor. Home screen. New Project. Saved Projects. Gesture List. Keyboard List. Use the app voice reader to hear editor options.")
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val cmd = KeyboardMapper.fromKeyEvent(event)
        return if (cmd != null) {
            onExternalCommand?.invoke(cmd)
            true
        } else {
            super.dispatchKeyEvent(event)
        }
    }

    private fun startVoiceRecording(project: EditorProject) {
        if (activeVoiceRecorder != null) return
        val mediaDir = File(storage.projectDir(project.id), "media").apply { mkdirs() }
        val output = File(mediaDir, "voice_${System.currentTimeMillis()}.m4a")
        var recorder: MediaRecorder? = null
        try {
            val created = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                MediaRecorder(this)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            recorder = created
            created.setAudioSource(MediaRecorder.AudioSource.MIC)
            created.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            created.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            created.setAudioEncodingBitRate(128000)
            created.setAudioSamplingRate(44100)
            created.setOutputFile(output.absolutePath)
            created.prepare()
            created.start()
            announcer.playTick()
            activeVoiceRecorder = created
            activeVoiceFile = output
            activeVoiceProject = project
            announcer.speak("Voice recording started. Activate Voice Record again to stop")
        } catch (error: Exception) {
            runCatching { recorder?.reset() }
            runCatching { recorder?.release() }
            activeVoiceRecorder = null
            output.delete()
            announcer.speak("Could not start voice recording: ${error.message ?: "unknown error"}")
        }
    }

    private fun stopVoiceRecording() {
        val recorder = activeVoiceRecorder ?: return
        val output = activeVoiceFile
        val base = activeVoiceProject
        activeVoiceRecorder = null
        activeVoiceFile = null
        activeVoiceProject = null
        val stopped = runCatching { recorder.stop() }.isSuccess
        runCatching { recorder.reset() }
        runCatching { recorder.release() }
        if (stopped && output != null && base != null && output.exists() && output.length() > 0L) {
            history.record(base)
            val updated = TimelineEngine.addClipAtCursor(base, MediaKind.VOICE, output.name, probeDurationMs(output))
            storage.saveProject(updated)
            currentProjectState = updated
            externalProjectPending = true
            onExternalCommand?.invoke(EditorCommand.FocusTimeline)
            announcer.speak("Voice recording saved to timeline")
        } else {
            output?.delete()
            announcer.speak("Voice recording was too short or could not be saved")
        }
    }

    private fun resolveMediaKind(uri: Uri): MediaKind {
        val mime = contentResolver.getType(uri).orEmpty().lowercase()
        if (mime.startsWith("audio/")) return MediaKind.AUDIO
        if (mime.startsWith("image/")) return MediaKind.PHOTO
        if (mime.startsWith("video/")) return MediaKind.VIDEO

        val displayName = runCatching {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else "" }
                .orEmpty()
        }.getOrDefault("")
        val extension = displayName.substringAfterLast('.', "").lowercase()
        return when (extension) {
            "mp3", "m4a", "aac", "wav", "ogg", "opus", "flac", "amr", "3gp" -> MediaKind.AUDIO
            "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif" -> MediaKind.PHOTO
            "mp4", "m4v", "mov", "webm", "mkv", "avi", "3gpp", "ts" -> MediaKind.VIDEO
            else -> throw IllegalArgumentException("Unsupported or unrecognized media type")
        }
    }

    private fun probeDurationMs(file: File): Long {
        return try {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                val ms = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 5000L
                ms.coerceAtLeast(1000L)
            } finally {
                retriever.release()
            }
        } catch (_: Exception) {
            5000L
        }
    }

    override fun onDestroy() {
        runCatching { activeVoiceRecorder?.stop() }
        runCatching { activeVoiceRecorder?.release() }
        activeVoiceRecorder = null
        gesturesActiveCheck()
        announcer.shutdown()
        super.onDestroy()
    }

    private fun gesturesActiveCheck() {
        onExternalCommand = null
    }
}
