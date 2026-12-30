package com.aabhas.vision.input

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import com.aabhas.vision.audio.VoiceAnnouncer
import kotlin.math.abs

/**
 * Adds an app-owned focus cursor to a control. A focus change gives a short
 * tick and announces the control without requiring Android TalkBack.
 */
fun Modifier.readerFocusable(
    label: String,
    announcer: VoiceAnnouncer,
    onActivate: (() -> Unit)? = null
): Modifier {
    val tapModifier = if (onActivate == null) this else this.pointerInput(onActivate) {
        detectTapGestures(onDoubleTap = { onActivate() })
    }
    return tapModifier
        .onFocusChanged { state ->
            if (state.isFocused) announcer.onFocus(label)
        }
        .focusable()
}

/**
 * Horizontal swipes navigate Compose focus across the current screen:
 * left-to-right = next, right-to-left = previous.
 * Events are consumed only after a clear horizontal swipe is recognized.
 */
fun Modifier.readerSwipeNavigation(
    onNext: () -> Unit,
    onPrevious: () -> Unit
): Modifier = pointerInput(onNext, onPrevious) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val start = down.position
        var last = start
        var total = Offset.Zero
        var triggered = false

        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Final)
            val change = event.changes.firstOrNull()
            if (change != null && !change.isConsumed) {
                val delta = change.position - last
                total += delta
                last = change.position
                if (!triggered && abs(total.x) > 90f && abs(total.x) > abs(total.y) * 1.25f) {
                    triggered = true
                    change.consume()
                    if (total.x > 0f) onNext() else onPrevious()
                }
            }
            if (event.changes.none { it.pressed }) break
        }
    }
}
