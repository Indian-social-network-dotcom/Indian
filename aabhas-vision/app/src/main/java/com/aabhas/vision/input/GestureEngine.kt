package com.aabhas.vision.input

import android.view.KeyEvent
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs
import kotlin.math.hypot

sealed interface EditorCommand {
    data object StepForward1sPause : EditorCommand
    data object StepBack1s : EditorCommand
    data object RowUpSync : EditorCommand
    data object RowDownSync : EditorCommand
    data object NextClipPart : EditorCommand
    data object PrevClipPart : EditorCommand
    data object TrimRight : EditorCommand
    data object TrimLeft : EditorCommand
    data object SplitAtCursor : EditorCommand
    data object JumpForward5sPlay : EditorCommand
    data object JumpBack5sPlay : EditorCommand
    data object SoloTogglePlay : EditorCommand
    data object FocusTimeline : EditorCommand
    data object NextSideOption : EditorCommand
    data object PrevSideOption : EditorCommand
    data object ActivateSideOption : EditorCommand
    data object Undo : EditorCommand
    data object Redo : EditorCommand
}

object KeyboardMapper {
    fun fromKeyEvent(event: KeyEvent): EditorCommand? {
        if (event.action != KeyEvent.ACTION_DOWN) return null
        return when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> EditorCommand.StepForward1sPause
            KeyEvent.KEYCODE_DPAD_LEFT -> EditorCommand.StepBack1s
            KeyEvent.KEYCODE_DPAD_UP -> EditorCommand.RowUpSync
            KeyEvent.KEYCODE_DPAD_DOWN -> EditorCommand.RowDownSync
            KeyEvent.KEYCODE_L -> EditorCommand.JumpForward5sPlay
            KeyEvent.KEYCODE_J -> EditorCommand.JumpBack5sPlay
            KeyEvent.KEYCODE_K -> EditorCommand.SoloTogglePlay
            KeyEvent.KEYCODE_T -> EditorCommand.FocusTimeline
            KeyEvent.KEYCODE_S -> EditorCommand.SplitAtCursor
            KeyEvent.KEYCODE_A -> EditorCommand.TrimLeft
            KeyEvent.KEYCODE_F -> EditorCommand.TrimRight
            KeyEvent.KEYCODE_U -> EditorCommand.Undo
            KeyEvent.KEYCODE_R -> EditorCommand.Redo
            else -> null
        }
    }
}

fun Modifier.blindGesturePad(
    enabled: Boolean,
    onCommand: (EditorCommand) -> Unit,
    onDoubleTap: () -> Unit,
    onTwoFingerTap: () -> Unit = {}
): Modifier {
    if (!enabled) return this
    return this
        // Tap recognition is separate so a double tap does not also execute
        // the single-tap command before activating the selected option.
        .pointerInput(enabled) {
            detectTapGestures(
                onTap = { onCommand(EditorCommand.StepForward1sPause) },
                onDoubleTap = { onDoubleTap() }
            )
        }
        .pointerInput(enabled) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val start = down.position
                var current = start
                var maxPointers = 1
                var moved = false
                var turn: Offset? = null

                while (true) {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    maxPointers = maxOf(maxPointers, pressed.size)
                    val change = event.changes.firstOrNull()
                    if (change != null) {
                        val next = change.position
                        val dx = next.x - current.x
                        val dy = next.y - current.y
                        if (!moved && hypot(next.x - start.x, next.y - start.y) > 40f) {
                            moved = true
                        }
                        if (moved && turn == null && hypot(dx, dy) > 40f) turn = current
                        current = next
                        if (moved) event.changes.forEach { it.consume() }
                    }
                    if (pressed.isEmpty()) break
                }

                val totalDx = current.x - start.x
                val totalDy = current.y - start.y
                val threshold = 90f
                if (maxPointers >= 2 && !moved) {
                    onTwoFingerTap()
                    return@awaitEachGesture
                }
                if (!moved || hypot(totalDx, totalDy) < threshold) return@awaitEachGesture

                if (maxPointers >= 2) {
                    if (abs(totalDx) > abs(totalDy)) {
                        if (totalDx > threshold) onCommand(EditorCommand.NextClipPart)
                        else if (totalDx < -threshold) onCommand(EditorCommand.PrevClipPart)
                    }
                    return@awaitEachGesture
                }

                val bend = turn
                if (bend != null) {
                    val firstDx = bend.x - start.x
                    val firstDy = bend.y - start.y
                    val secondDx = current.x - bend.x
                    val secondDy = current.y - bend.y
                    if (firstDy > threshold && secondDx > threshold) {
                        onCommand(EditorCommand.TrimRight); return@awaitEachGesture
                    }
                    if (firstDy > threshold && secondDx < -threshold) {
                        onCommand(EditorCommand.TrimLeft); return@awaitEachGesture
                    }
                    if (firstDx > threshold && secondDy > threshold) {
                        onCommand(EditorCommand.SplitAtCursor); return@awaitEachGesture
                    }
                    if (firstDx < -threshold && secondDy < -threshold) {
                        onCommand(EditorCommand.JumpForward5sPlay); return@awaitEachGesture
                    }
                    if (firstDx > threshold && secondDy < -threshold) {
                        onCommand(EditorCommand.JumpBack5sPlay); return@awaitEachGesture
                    }
                    if (firstDx < -threshold && secondDy > threshold) {
                        onCommand(EditorCommand.SoloTogglePlay); return@awaitEachGesture
                    }
                }

                if (abs(totalDy) > abs(totalDx)) {
                    if (totalDy > threshold) onCommand(EditorCommand.RowUpSync)
                    else onCommand(EditorCommand.RowDownSync)
                } else {
                    if (totalDx > threshold) onCommand(EditorCommand.NextSideOption)
                    else onCommand(EditorCommand.PrevSideOption)
                }
            }
        }
}
