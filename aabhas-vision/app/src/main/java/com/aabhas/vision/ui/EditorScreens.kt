package com.aabhas.vision.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aabhas.vision.input.EditorCommand
import com.aabhas.vision.input.blindGesturePad
import com.aabhas.vision.input.readerFocusable
import com.aabhas.vision.input.readerSwipeNavigation
import com.aabhas.vision.audio.VoiceAnnouncer
import com.aabhas.vision.model.*
import com.aabhas.vision.timeline.TimelineEngine
import java.io.File

@Composable
fun HomeScreen(
    projects: List<EditorProject>,
    onNewProject: () -> Unit,
    onOpenProject: (EditorProject) -> Unit,
    onOpenGestures: () -> Unit,
    onOpenKeyboard: () -> Unit,
    onExitApp: () -> Unit,
    announcer: VoiceAnnouncer
) {
    val focusManager = LocalFocusManager.current
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstFocus.requestFocus() }
    Column(
        Modifier.fillMaxSize().readerSwipeNavigation(
            onNext = { focusManager.moveFocus(FocusDirection.Next) },
            onPrevious = { focusManager.moveFocus(FocusDirection.Previous) }
        ).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Sadre Video Editor", Modifier.readerFocusable("Sadre Video Editor", announcer).focusable(), style = MaterialTheme.typography.headlineMedium)
        Button(onClick = onNewProject, modifier = Modifier.fillMaxWidth().focusRequester(firstFocus).readerFocusable("New Project", announcer, onNewProject)) { Text("New Project") }
        OutlinedButton(onClick = onOpenGestures, modifier = Modifier.fillMaxWidth().readerFocusable("Gesture List", announcer, onOpenGestures)) { Text("Gesture List") }
        OutlinedButton(onClick = onOpenKeyboard, modifier = Modifier.fillMaxWidth().readerFocusable("Keyboard List", announcer, onOpenKeyboard)) { Text("Keyboard List") }
        Text("Saved Projects (Re-edit)", Modifier.readerFocusable("Saved Projects", announcer).focusable(), style = MaterialTheme.typography.titleMedium)
        LazyColumn(Modifier.weight(1f)) {
            itemsIndexed(projects, key = { _, p -> p.id }) { _, proj ->
                Card(
                    onClick = { onOpenProject(proj) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).readerFocusable("${proj.name}, ${proj.clips.size} clips", announcer, { onOpenProject(proj) })
                ) {
                    Text("${proj.name} (${proj.aspect.label}) • ${proj.clips.size} clips", Modifier.padding(14.dp))
                }
            }
        }
        Button(onClick = onExitApp, modifier = Modifier.fillMaxWidth().readerFocusable("Back or Exit", announcer, onExitApp)) { Text("Back / Exit") }
    }
}

@Composable
fun FrameSetupScreen(onBack: () -> Unit, onNext: (String, FrameAspect) -> Unit, announcer: VoiceAnnouncer) {
    val focusManager = LocalFocusManager.current
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstFocus.requestFocus() }
    var name by remember { mutableStateOf("My Edit") }
    var aspect by remember { mutableStateOf(FrameAspect.LANDSCAPE) }
    Column(Modifier.fillMaxSize().readerSwipeNavigation({ focusManager.moveFocus(FocusDirection.Next) }, { focusManager.moveFocus(FocusDirection.Previous) }).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("New Project Setup", Modifier.readerFocusable("New Project Setup", announcer).focusable(), style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Project Name") }, modifier = Modifier.fillMaxWidth().focusRequester(firstFocus).readerFocusable("Project Name", announcer))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = aspect == FrameAspect.LANDSCAPE, onClick = { aspect = FrameAspect.LANDSCAPE }, label = { Text("16:9") }, modifier = Modifier.readerFocusable("Landscape 16 by 9", announcer, { aspect = FrameAspect.LANDSCAPE }))
            FilterChip(selected = aspect == FrameAspect.PORTRAIT, onClick = { aspect = FrameAspect.PORTRAIT }, label = { Text("9:16") }, modifier = Modifier.readerFocusable("Portrait 9 by 16", announcer, { aspect = FrameAspect.PORTRAIT }))
        }
        Button(onClick = { onNext(name.ifBlank { "Untitled" }, aspect) }, modifier = Modifier.fillMaxWidth().readerFocusable("Next", announcer, { onNext(name.ifBlank { "Untitled" }, aspect) })) { Text("Next") }
        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().readerFocusable("Back", announcer, onBack)) { Text("Back") }
    }
}

@Composable
fun StartGestureEditingScreen(
    project: EditorProject,
    onStartEditing: () -> Unit,
    onOpenGestures: () -> Unit,
    onOpenKeyboard: () -> Unit,
    onExitApp: () -> Unit,
    announcer: VoiceAnnouncer
) {
    val focusManager = LocalFocusManager.current
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstFocus.requestFocus() }
    Column(Modifier.fillMaxSize().readerSwipeNavigation({ focusManager.moveFocus(FocusDirection.Next) }, { focusManager.moveFocus(FocusDirection.Previous) }).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(project.name, Modifier.readerFocusable(project.name, announcer).focusable(), style = MaterialTheme.typography.headlineSmall)
        Button(onClick = onStartEditing, modifier = Modifier.fillMaxWidth().focusRequester(firstFocus).readerFocusable("Start Gesture Editing", announcer, onStartEditing)) { Text("Start Gesture Editing") }
        OutlinedButton(onClick = onOpenGestures, modifier = Modifier.fillMaxWidth().readerFocusable("Gesture List", announcer, onOpenGestures)) { Text("Gesture List") }
        OutlinedButton(onClick = onOpenKeyboard, modifier = Modifier.fillMaxWidth().readerFocusable("Keyboard List", announcer, onOpenKeyboard)) { Text("Keyboard List") }
        Button(onClick = onExitApp, modifier = Modifier.fillMaxWidth().readerFocusable("Back or Exit", announcer, onExitApp)) { Text("Back / Exit") }
    }
}

@Composable
fun InfoListScreen(title: String, lines: List<String>, onBack: () -> Unit, announcer: VoiceAnnouncer) {
    val focusManager = LocalFocusManager.current
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstFocus.requestFocus() }
    Column(Modifier.fillMaxSize().readerSwipeNavigation({ focusManager.moveFocus(FocusDirection.Next) }, { focusManager.moveFocus(FocusDirection.Previous) }).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, Modifier.readerFocusable(title, announcer).focusable(), style = MaterialTheme.typography.headlineSmall)
        LazyColumn(Modifier.weight(1f)) {
            itemsIndexed(lines) { index, line ->
                val firstItemModifier = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier
                Text("• $line", firstItemModifier.padding(vertical = 6.dp).readerFocusable(line, announcer).focusable())
            }
        }
        Button(onClick = onBack, modifier = Modifier.fillMaxWidth().readerFocusable("Back", announcer, onBack)) { Text("Back") }
    }
}

@Composable
fun EditorScreen(
    project: EditorProject,
    gesturesActive: Boolean,
    selectedSideIndex: Int,
    statusAnnouncement: String,
    previewFile: File?,
    activeClip: TimelineClip?,
    finalPreviewFile: File? = null,
    finalPreviewActive: Boolean = false,
    onSelectClip: (TimelineClip) -> Unit,
    onSetCursor: (Long) -> Unit,
    onPlaybackPositionChanged: (Long) -> Unit,
    onCommand: (EditorCommand) -> Unit,
    onDoubleTap: () -> Unit,
    onTwoFingerTap: () -> Unit,
    onSideAction: (SideAction, Int) -> Unit,
    onPickMedia: () -> Unit,
    onExitApp: () -> Unit,
    announcer: VoiceAnnouncer
) {
    val focusManager = LocalFocusManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstFocus.requestFocus() }

    // The Android document picker temporarily takes the foreground. When it
    // closes (including cancel), restore the app reader cursor to Choose Media.
    DisposableEffect(lifecycleOwner, firstFocus) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                firstFocus.requestFocus()
                announcer.speak("Editor ready. Choose Media selected.")
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val actions = SideAction.entries
    val cursorClipId = TimelineEngine.clipAtCursor(project)?.id ?: project.activeClipId
    Column(Modifier.fillMaxSize()) {
        Button(
            onClick = onPickMedia,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).readerSwipeNavigation({ focusManager.moveFocus(FocusDirection.Next) }, { focusManager.moveFocus(FocusDirection.Previous) }).focusRequester(firstFocus).readerFocusable("Choose Media", announcer, onPickMedia)
        ) {
            Text("Choose Media")
        }
        val finalDurationMs = project.clips.maxOfOrNull { it.offsetMs + it.durationMs } ?: 0L
        val finalPreviewClip = remember(finalPreviewFile, finalDurationMs, project.clips.hashCode()) {
            finalPreviewFile?.let {
                TimelineClip(
                    id = "final-preview",
                    rowIndex = 0,
                    kind = if (project.clips.any { c -> c.kind == MediaKind.VIDEO || c.kind == MediaKind.CAMERA || c.kind == MediaKind.PHOTO }) MediaKind.VIDEO else MediaKind.AUDIO,
                    localFileName = it.name,
                    offsetMs = 0L,
                    startMs = 0L,
                    endMs = finalDurationMs.coerceAtLeast(1000L)
                )
            }
        }
        ClipPreview(
            file = if (finalPreviewActive) finalPreviewFile else previewFile,
            clip = if (finalPreviewActive) finalPreviewClip else activeClip,
            cursorMs = if (finalPreviewActive) 0L else project.cursorMs,
            playing = project.isPlayingFinal,
            volume = if (finalPreviewActive) 1f else activeClip?.volume ?: 1f,
            muted = if (finalPreviewActive) false else activeClip?.muted ?: false,
            onPlaybackPositionChanged = onPlaybackPositionChanged,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
        )
        Text(
            "Frame ${project.aspect.label}. Cursor ${project.cursorMs} milliseconds. Track ${project.activeRow + 1}. ${project.clips.size} clips. ${activeClip?.kind ?: "No clip"}. $statusAnnouncement",
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                .semantics { contentDescription = "Editor status. $statusAnnouncement" },
            style = MaterialTheme.typography.titleSmall
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .semantics { contentDescription = "Gesture editing area. $statusAnnouncement" }
                .readerFocusable("Gesture editing area. ${actions.getOrNull(selectedSideIndex)?.label ?: "No action selected"}", announcer)
                .focusable()
                .blindGesturePad(
                    enabled = gesturesActive,
                    onCommand = onCommand,
                    onDoubleTap = onDoubleTap,
                    onTwoFingerTap = onTwoFingerTap
                )
                .padding(16.dp)
        ) {
            Text(
                "Gesture area. Swipe left or right to choose an action. Double tap to activate it.\nSelected action: ${actions.getOrNull(selectedSideIndex)?.label ?: "None"}",
                style = MaterialTheme.typography.titleMedium
            )
        }
        Text(
            "Timeline. Select a clip to edit. Left and right controls move the cursor by one second.",
            Modifier.padding(start = 8.dp, top = 4.dp).readerFocusable("Timeline. Select a clip to edit.", announcer).focusable()
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { onCommand(EditorCommand.StepBack1s) },
                modifier = Modifier.weight(1f).readerFocusable("Move timeline cursor back one second", announcer, { onCommand(EditorCommand.StepBack1s) })
            ) { Text("−1 sec") }
            Text(
                "Cursor ${project.cursorMs / 1000}s",
                modifier = Modifier.weight(1f).padding(top = 14.dp)
                    .readerFocusable("Timeline cursor at ${project.cursorMs / 1000} seconds", announcer).focusable()
            )
            OutlinedButton(
                onClick = { onCommand(EditorCommand.StepForward1sPause) },
                modifier = Modifier.weight(1f).readerFocusable("Move timeline cursor forward one second", announcer, { onCommand(EditorCommand.StepForward1sPause) })
            ) { Text("+1 sec") }
        }
        var jumpSeconds by remember(project.id) { mutableStateOf((project.cursorMs / 1000.0).toString()) }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = jumpSeconds,
                onValueChange = { jumpSeconds = it },
                label = { Text("Go to time (seconds)") },
                singleLine = true,
                modifier = Modifier.weight(1f).readerFocusable("Enter any timeline position in seconds, decimals allowed", announcer)
            )
            OutlinedButton(
                onClick = {
                    val seconds = jumpSeconds.trim().replace(',', '.').toDoubleOrNull()
                    if (seconds != null && seconds >= 0.0 && seconds.isFinite()) {
                        onSetCursor((seconds * 1000.0).toLong())
                    } else {
                        announcer.speak("Enter a valid time in seconds")
                    }
                },
                modifier = Modifier.readerFocusable("Move cursor to entered time", announcer)
            ) { Text("Go") }
        }
        val orderedClips = project.clips.sortedWith(compareBy<TimelineClip> { it.offsetMs }.thenBy { it.rowIndex })
        val timelineEndSeconds = (project.clips.maxOfOrNull { it.offsetMs + it.durationMs } ?: 0L)
            .let { (it / 1000L + 10L).coerceAtLeast(10L) }
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = 190.dp)
                .horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)
        ) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                repeat((timelineEndSeconds / 5L).toInt().coerceAtMost(60) + 1) { tick ->
                    Text(
                        "${tick * 5}s",
                        modifier = Modifier.width(40.dp).readerFocusable("Timeline ruler at ${tick * 5} seconds", announcer).focusable(),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
            project.clips.map { it.rowIndex }.distinct().sorted().forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    Text("Track ${row + 1}", modifier = Modifier.width(64.dp).readerFocusable("Track ${row + 1}", announcer).focusable())
                    val rowClips = orderedClips.filter { it.rowIndex == row }
                    val sortedRowClips = rowClips.sortedBy { it.offsetMs }
                    var previousEnd = 0L
                    sortedRowClips.forEach { clip ->
                        val gap = (clip.offsetMs - previousEnd).coerceAtLeast(0L)
                        if (gap > 0L) Spacer(Modifier.width((gap / 1000f * 8f).coerceIn(0f, 480f).dp))
                        val selected = clip.id == cursorClipId
                        val startSeconds = clip.offsetMs / 1000L
                        val endSeconds = (clip.offsetMs + clip.durationMs) / 1000L
                        val clipWidth = (clip.durationMs / 1000f * 8f).coerceIn(76f, 300f).dp
                        OutlinedButton(
                            onClick = { onSelectClip(clip) },
                            modifier = Modifier.width(clipWidth).readerFocusable(
                                "${if (selected) "Selected. " else ""}${clip.localFileName}, ${clip.kind}, Track ${clip.rowIndex + 1}, starts at ${startSeconds} seconds, duration ${clip.durationMs / 1000L} seconds, ends at ${endSeconds} seconds",
                                announcer,
                                { onSelectClip(clip) }
                            )
                        ) {
                            Text("${if (selected) "Selected " else ""}${clip.kind}\n${startSeconds}s–${endSeconds}s")
                        }
                        previousEnd = clip.offsetMs + clip.durationMs
                    }
                }
            }
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(8.dp).readerSwipeNavigation({ focusManager.moveFocus(FocusDirection.Next) }, { focusManager.moveFocus(FocusDirection.Previous) }),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(actions) { index, action ->
                val isSelected = index == selectedSideIndex
                Button(onClick = { onSideAction(action, index) }, modifier = Modifier.readerFocusable(action.label, announcer, { onSideAction(action, index) })) {
                    val prefix = if (isSelected) "[Selected] " else ""
                    Text("$prefix${action.label}")
                }
            }
        }
        Button(
            onClick = onExitApp,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)
                .readerFocusable("Back and Exit App. Stops gesture editing and closes Sadre Video Editor.", announcer, onExitApp)
        ) {
            Text("Back / Exit App")
        }
    }
}
