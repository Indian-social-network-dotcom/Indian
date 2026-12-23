package com.aabhas.vision

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class NeckbandAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var audioManager: AudioManager
    private val pendingSingles = mutableMapOf<KeyKind, Runnable>()
    private val longPressTasks = mutableMapOf<KeyKind, Runnable>()
    private val longTriggered = mutableSetOf<KeyKind>()

    private enum class KeyKind { VOLUME_PLUS, PLAY_PAUSE, VOLUME_MINUS }

    override fun onServiceConnected() {
        super.onServiceConnected()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        diagnostics().edit().putString("service_state", "connected").commit()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() {
        cancelAllPending()
    }

    override fun onDestroy() {
        cancelAllPending()
        diagnostics().edit().putString("service_state", "disconnected").commit()
        super.onDestroy()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val kind = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> KeyKind.VOLUME_PLUS
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_HEADSETHOOK -> KeyKind.PLAY_PAUSE
            KeyEvent.KEYCODE_VOLUME_DOWN -> KeyKind.VOLUME_MINUS
            else -> null
        }

        val keyName = KeyEvent.keyCodeToString(event.keyCode)
        val actionName = when (event.action) {
            KeyEvent.ACTION_DOWN -> "DOWN"
            KeyEvent.ACTION_UP -> "UP"
            else -> "ACTION_${event.action}"
        }
        val mappedName = kind?.name ?: "UNMAPPED"
        diagnostics().edit()
            .putString(
                "last_key_event",
                "$mappedName: $keyName, $actionName, repeat ${event.repeatCount}, device ${event.deviceId}"
            )
            .putLong("last_key_event_time", System.currentTimeMillis())
            .putInt("key_event_count", diagnostics().getInt("key_event_count", 0) + 1)
            .commit()

        if (kind == null) return false
        if (!isShortcutsEnabled()) return false

        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    longTriggered.remove(kind)
                    longPressTasks.remove(kind)?.let(handler::removeCallbacks)
                    val task = Runnable {
                        longTriggered.add(kind)
                        cancelPendingSingle(kind)
                        performLongAction(kind)
                    }
                    longPressTasks[kind] = task
                    handler.postDelayed(task, LONG_PRESS_MS)
                }
                return true
            }

            KeyEvent.ACTION_UP -> {
                longPressTasks.remove(kind)?.let(handler::removeCallbacks)
                if (longTriggered.remove(kind)) return true

                val previousSingle = pendingSingles.remove(kind)
                if (previousSingle != null) {
                    handler.removeCallbacks(previousSingle)
                    performDoubleAction(kind)
                } else {
                    val single = Runnable {
                        pendingSingles.remove(kind)
                        performSingleAction(kind)
                    }
                    pendingSingles[kind] = single
                    handler.postDelayed(single, DOUBLE_PRESS_WINDOW_MS)
                }
                return true
            }
        }
        return false
    }

    private fun diagnostics() =
        getSharedPreferences(DIAGNOSTICS, Context.MODE_PRIVATE)

    private fun isShortcutsEnabled(): Boolean =
        getSharedPreferences(DIAGNOSTICS, Context.MODE_PRIVATE)
            .getBoolean("shortcuts_enabled", true)

    private fun performSingleAction(kind: KeyKind) {
        when (kind) {
            KeyKind.VOLUME_PLUS -> moveAccessibilityFocus(forward = true)
            KeyKind.VOLUME_MINUS -> moveAccessibilityFocus(forward = false)
            KeyKind.PLAY_PAUSE -> activateFocusedNode()
        }
    }

    private fun performDoubleAction(kind: KeyKind) {
        when (kind) {
            KeyKind.VOLUME_PLUS -> performGlobalAction(GLOBAL_ACTION_BACK)
            KeyKind.VOLUME_MINUS -> performGlobalAction(GLOBAL_ACTION_HOME)
            KeyKind.PLAY_PAUSE -> dispatchMediaPlayPause()
        }
    }

    private fun performLongAction(kind: KeyKind) {
        when (kind) {
            KeyKind.VOLUME_PLUS -> audioManager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0
            )
            KeyKind.VOLUME_MINUS -> audioManager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0
            )
            KeyKind.PLAY_PAUSE -> selectFocusedNode()
        }
    }

    private fun moveAccessibilityFocus(forward: Boolean) {
        val root = rootInActiveWindow ?: return
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        collectFocusableNodes(root, nodes)

        if (nodes.isEmpty()) {
            root.recycle()
            return
        }

        val current = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
        val currentIndex = nodes.indexOfFirst { it == current }
        val nextIndex = when {
            currentIndex < 0 && forward -> 0
            currentIndex < 0 -> nodes.lastIndex
            forward -> (currentIndex + 1).coerceAtMost(nodes.lastIndex)
            else -> (currentIndex - 1).coerceAtLeast(0)
        }

        nodes[nextIndex].performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        current?.recycle()
        nodes.forEach { it.recycle() }
        root.recycle()
    }

    private fun collectFocusableNodes(
        node: AccessibilityNodeInfo,
        output: MutableList<AccessibilityNodeInfo>
    ) {
        if (node.isVisibleToUser &&
            (node.isFocusable || node.isClickable ||
                !node.text.isNullOrBlank() || !node.contentDescription.isNullOrBlank())
        ) {
            output.add(AccessibilityNodeInfo.obtain(node))
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            collectFocusableNodes(child, output)
            child.recycle()
        }
    }

    private fun focusedNode(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
            ?: root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val result = focused?.let { AccessibilityNodeInfo.obtain(it) }
        focused?.recycle()
        root.recycle()
        return result
    }

    private fun activateFocusedNode() {
        val node = focusedNode() ?: return
        if (!node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            node.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        }
        node.recycle()
    }

    private fun selectFocusedNode() {
        val node = focusedNode() ?: return
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SELECT)) {
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        node.recycle()
    }

    private fun dispatchMediaPlayPause() {
        audioManager.dispatchMediaKeyEvent(
            KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        )
        audioManager.dispatchMediaKeyEvent(
            KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        )
    }

    private fun cancelPendingSingle(kind: KeyKind) {
        pendingSingles.remove(kind)?.let(handler::removeCallbacks)
    }

    private fun cancelAllPending() {
        pendingSingles.values.forEach(handler::removeCallbacks)
        longPressTasks.values.forEach(handler::removeCallbacks)
        pendingSingles.clear()
        longPressTasks.clear()
        longTriggered.clear()
    }

    companion object {
        private const val DIAGNOSTICS = "aabhas_vision_diagnostics"
        private const val LONG_PRESS_MS = 550L
        private const val DOUBLE_PRESS_WINDOW_MS = 280L
    }
}
