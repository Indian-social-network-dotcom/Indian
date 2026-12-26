package com.aabhas.vision.input

import android.view.KeyEvent
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
    onDoubleTap: () -> Unit
): Modifier {
    if (!enabled) return this
    return this.pointerInput(enabled) {
        var lastTapTime = 0L
        awaitEachGesture {
            val firstDown = awaitFirstDown(requireUnconsumed = false)
            val startPos = firstDown.position
            var maxPointers = 1
            var currentPos = startPos
            var midTurnPos: Offset? = null

            while (true) {
                val event = awaitPointerEvent()
                val active = event.changes.filter { it.pressed }
                if (active.size > maxPointers) maxPointers = active.size
                if (active.isEmpty()) break
                val prev = currentPos
                currentPos = active.first().position
                val dx = currentPos.x - prev.x
                val dy = currentPos.y - prev.y
                if (hypot(dx, dy) > 40f && midTurnPos == null) {
                    midTurnPos = prev
                }
                event.changes.forEach { it.consume() }
            }

            val totalDx = currentPos.x - startPos.x
            val totalDy = currentPos.y - startPos.y
            val dist = hypot(totalDx, totalDy)
            val threshold = 90f

            if (dist < 30f) {
                if (maxPointers >= 2) {
                    onCommand(EditorCommand.StepBack1s)
                } else {
                    val now = System.currentTimeMillis()
                    if (now - lastTapTime < 320L) {
                        lastTapTime = 0L
                        onDoubleTap()
                    } else {
                        lastTapTime = now
                        onCommand(EditorCommand.StepForward1sPause)
                    }
                }
                return@awaitEachGesture
            }

            if (maxPointers >= 2) {
                if (abs(totalDx) > abs(totalDy)) {
                    if (totalDx > threshold) onCommand(EditorCommand.NextClipPart)
                    else if (totalDx < -threshold) onCommand(EditorCommand.PrevClipPart)
                }
                return@awaitEachGesture
            }

            val turn = midTurnPos
            if (turn != null) {
                val firstDx = turn.x - startPos.x
                val firstDy = turn.y - startPos.y
                val secondDx = currentPos.x - turn.x
                val secondDy = currentPos.y - turn.y

                if (firstDy > threshold && secondDx > threshold) {
                    onCommand(EditorCommand.TrimRight)
                    return@awaitEachGesture
                }
                if (firstDy > threshold && secondDx < -threshold) {
                    onCommand(EditorCommand.TrimLeft)
                    return@awaitEachGesture
                }
                if (firstDx > threshold && secondDy > threshold) {
                    onCommand(EditorCommand.SplitAtCursor)
                    return@awaitEachGesture
                }
                if (firstDx < -threshold && secondDy < -threshold) {
                    onCommand(EditorCommand.JumpForward5sPlay)
                    return@awaitEachGesture
                }
                if (firstDx > threshold && secondDy < -threshold) {
                    onCommand(EditorCommand.JumpBack5sPlay)
                    return@awaitEachGesture
                }
                if (firstDx < -threshold && secondDy > threshold) {
                    onCommand(EditorCommand.SoloTogglePlay)
                    return@awaitEachGesture
                }
            }

            if (abs(totalDy) > abs(totalDx)) {
                if (totalDy > threshold) onCommand(EditorCommand.RowUpSync)
                else if (totalDy < -threshold) onCommand(EditorCommand.RowDownSync)
            } else {
                if (totalDx > threshold) onCommand(EditorCommand.NextSideOption)
                else if (totalDx < -threshold) onCommand(EditorCommand.PrevSideOption)
            }
        }
    }
}
