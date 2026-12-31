package com.aabhas.vision.timeline

import com.aabhas.vision.model.EditorProject
import com.aabhas.vision.model.MediaKind
import com.aabhas.vision.model.TimelineClip
import java.util.UUID

object TimelineEngine {

    fun addClipAtCursor(
        project: EditorProject,
        kind: MediaKind,
        localFileName: String,
        durationMs: Long
    ): EditorProject {
        val effectiveKind = if (project.extractAudioOnly && kind == MediaKind.VIDEO) {
            MediaKind.AUDIO
        } else {
            kind
        }
        val targetRow = when (effectiveKind) {
            MediaKind.AUDIO, MediaKind.VOICE -> 1
            MediaKind.VIDEO, MediaKind.CAMERA, MediaKind.PHOTO -> 0
        }
        val insertAtMs = project.cursorMs.coerceAtLeast(0L)
        val insertedDuration = durationMs.coerceAtLeast(1000L)

        // If the playhead is inside a clip on this lane, split it at the
        // playhead. The right-hand portion is moved after the inserted media.
        val splitTarget = project.clips.firstOrNull {
            it.rowIndex == targetRow &&
                insertAtMs > it.offsetMs &&
                insertAtMs < it.offsetMs + it.durationMs
        }
        val baseClips = if (splitTarget == null) {
            project.clips
        } else {
            val relativeMs = insertAtMs - splitTarget.offsetMs
            val sourceSplitMs = (splitTarget.startMs + (relativeMs * splitTarget.speed).toLong())
                .coerceIn(splitTarget.startMs + 1L, splitTarget.endMs - 1L)
            val left = splitTarget.copy(endMs = sourceSplitMs)
            val right = splitTarget.copy(
                id = UUID.randomUUID().toString(),
                offsetMs = insertAtMs,
                startMs = sourceSplitMs
            )
            project.clips.flatMap { clip ->
                if (clip.id == splitTarget.id) listOf(left, right) else listOf(clip)
            }
        }

        val shifted = baseClips.map { clip ->
            if (clip.rowIndex == targetRow && clip.offsetMs >= insertAtMs) {
                clip.copy(offsetMs = clip.offsetMs + insertedDuration)
            } else clip
        }
        val clip = TimelineClip(
            id = UUID.randomUUID().toString(),
            rowIndex = targetRow,
            kind = effectiveKind,
            localFileName = localFileName,
            offsetMs = insertAtMs,
            startMs = 0L,
            endMs = insertedDuration
        )
        return project.copy(
            activeRow = targetRow,
            activeClipId = clip.id,
            cursorMs = insertAtMs + insertedDuration,
            clips = shifted + clip
        )
    }

    fun clipAtCursor(project: EditorProject): TimelineClip? {
        val rowMatches = project.clips.filter { clip ->
            clip.rowIndex == project.activeRow &&
                project.cursorMs >= clip.offsetMs &&
                project.cursorMs < clip.offsetMs + clip.durationMs
        }
        return rowMatches.minByOrNull { it.offsetMs }
            ?: project.clips.filter { clip ->
                project.cursorMs >= clip.offsetMs &&
                    project.cursorMs < clip.offsetMs + clip.durationMs
            }.minByOrNull { it.offsetMs }
    }

    fun activeClip(project: EditorProject): TimelineClip? {
        // The playhead is the primary target. This keeps side-panel edits attached
        // to whichever video, camera, music, or voice clip is under the cursor.
        clipAtCursor(project)?.let { return it }
        project.activeClipId?.let { id ->
            project.clips.firstOrNull { it.id == id }?.let { return it }
        }
        return null
    }

    fun moveRowSync(project: EditorProject, deltaRow: Int): EditorProject {
        if (project.clips.isEmpty()) return project
        val rows = project.clips.map { it.rowIndex }.distinct().sorted()
        val currentIdx = rows.indexOf(project.activeRow).coerceAtLeast(0)
        val targetRow = rows[(currentIdx + deltaRow).coerceIn(0, rows.lastIndex)]
        val match = project.clips
            .filter { it.rowIndex == targetRow }
            .minByOrNull { kotlin.math.abs(it.offsetMs - project.cursorMs) }
        return project.copy(activeRow = targetRow, activeClipId = match?.id)
    }

    fun movePartInRow(project: EditorProject, delta: Int): EditorProject {
        val rowClips = project.clips
            .filter { it.rowIndex == project.activeRow }
            .sortedBy { it.offsetMs }
        if (rowClips.isEmpty()) return project
        val currentIndex = rowClips.indexOfFirst { it.id == project.activeClipId }.coerceAtLeast(0)
        val next = rowClips[(currentIndex + delta).coerceIn(0, rowClips.lastIndex)]
        return project.copy(activeClipId = next.id, cursorMs = next.offsetMs)
    }

    fun splitAtCursor(project: EditorProject): EditorProject {
        val clip = activeClip(project) ?: return project
        val relMs = project.cursorMs - clip.offsetMs
        if (relMs <= 100L || relMs >= clip.durationMs - 100L) return project
        val splitSourceMs = (clip.startMs + (relMs * clip.speed).toLong())
            .coerceIn(clip.startMs + 1L, clip.endMs - 1L)
        val left = clip.copy(endMs = splitSourceMs)
        val right = clip.copy(
            id = UUID.randomUUID().toString(),
            offsetMs = project.cursorMs,
            startMs = splitSourceMs
        )
        val updated = project.clips.flatMap {
            if (it.id == clip.id) listOf(left, right) else listOf(it)
        }
        return project.copy(activeClipId = right.id, clips = updated)
    }

    fun trimLeft(project: EditorProject): EditorProject {
        val clip = activeClip(project) ?: return project
        val newStart = (clip.startMs + 1000L).coerceAtMost(clip.endMs - 500L)
        val sourceDelta = newStart - clip.startMs
        val timelineDelta = (sourceDelta / clip.speed.coerceAtLeast(0.01f)).toLong()
        return updateClip(project, clip.id) {
            it.copy(startMs = newStart, offsetMs = it.offsetMs + timelineDelta)
        }
    }

    fun trimRight(project: EditorProject): EditorProject {
        val clip = activeClip(project) ?: return project
        val newEnd = (clip.endMs - 1000L).coerceAtLeast(clip.startMs + 500L)
        return updateClip(project, clip.id) { it.copy(endMs = newEnd) }
    }

    fun deleteActiveClip(project: EditorProject): EditorProject {
        val clip = activeClip(project) ?: return project
        val removedDuration = clip.durationMs
        val removedEnd = clip.offsetMs + removedDuration
        val remaining = project.clips
            .filterNot { it.id == clip.id }
            .map { other ->
                if (other.rowIndex == clip.rowIndex && other.offsetMs >= removedEnd) {
                    other.copy(offsetMs = (other.offsetMs - removedDuration).coerceAtLeast(0L))
                } else {
                    other
                }
            }
        // Keep the playhead on a real neighboring clip after deletion.
        // Prefer the next clip on the same track; otherwise use the previous one.
        val nextOnRow = remaining
            .filter { it.rowIndex == clip.rowIndex && it.offsetMs >= clip.offsetMs }
            .minByOrNull { it.offsetMs }
        val previousOnRow = remaining
            .filter { it.rowIndex == clip.rowIndex && it.offsetMs + it.durationMs <= clip.offsetMs }
            .maxByOrNull { it.offsetMs + it.durationMs }
        val nextClip = nextOnRow ?: previousOnRow ?: remaining.firstOrNull()
        val nextCursor = when {
            nextOnRow != null -> nextOnRow.offsetMs
            previousOnRow != null -> (previousOnRow.offsetMs + previousOnRow.durationMs - 1L).coerceAtLeast(0L)
            nextClip != null -> nextClip.offsetMs
            else -> clip.offsetMs
        }
        return project.copy(
            clips = remaining,
            cursorMs = nextCursor,
            activeRow = nextClip?.rowIndex ?: clip.rowIndex,
            activeClipId = nextClip?.id,
            soloClipId = if (project.soloClipId == clip.id) null else project.soloClipId
        )
    }

    fun updateClip(project: EditorProject, clipId: String, transform: (TimelineClip) -> TimelineClip): EditorProject {
        return project.copy(
            clips = project.clips.map { if (it.id == clipId) transform(it) else it }
        )
    }
}
