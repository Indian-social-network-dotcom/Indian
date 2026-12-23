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

    private enum class KeyKind { VOLUME_UP, VOLUME_DOWN, PLAY_PAUSE }

    override fun onServiceConnected() {
        super.onServiceConnected()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Accessibility focus is read from the active window when a shortcut is used.
    }

    override fun onInterrupt() {
        cancelAllPending()
    }

    override fun onDestroy() {
        cancelAllPending()
        super.onDestroy()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, false)
        ) return false

        val kind = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> KeyKind.VOLUME_UP
            KeyEvent.KEYCODE_VOLUME_DOWN -> KeyKind.VOLUME_DOWN
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_HEADSETHOOK -> KeyKind.PLAY_PAUSE
            else -> return false
        }

        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    longTriggered.remove(kind)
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

    private fun performSingleAction(kind: KeyKind) {
        when (kind) {
            KeyKind.VOLUME_UP -> moveAccessibilityFocus(forward = true)
            KeyKind.VOLUME_DOWN -> moveAccessibilityFocus(forward = false)
            KeyKind.PLAY_PAUSE -> activateFocusedNode()
        }
    }

    private fun performDoubleAction(kind: KeyKind) {
        when (kind) {
            KeyKind.VOLUME_UP -> performGlobalAction(GLOBAL_ACTION_BACK)
            KeyKind.VOLUME_DOWN -> performGlobalAction(GLOBAL_ACTION_HOME)
            KeyKind.PLAY_PAUSE -> dispatchMediaPlayPause()
        }
    }

    private fun performLongAction(kind: KeyKind) {
        when (kind) {
            KeyKind.VOLUME_UP -> audioManager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                AudioManager.ADJUST_RAISE,
                AudioManager.FLAG_SHOW_UI
            )
            KeyKind.VOLUME_DOWN -> audioManager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                AudioManager.ADJUST_LOWER,
                AudioManager.FLAG_SHOW_UI
            )
            KeyKind.PLAY_PAUSE -> selectFocusedNode()
        }
    }

    private fun moveAccessibilityFocus(forward: Boolean) {
        val root = rootInActiveWindow ?: return
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        collectFocusableNodes(root, nodes)
        if (nodes.isEmpty()) return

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
        if (node.isVisibleToUser && (node.isFocusable || node.isClickable)) {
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
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        node.recycle()
    }

    private fun selectFocusedNode() {
        val node = focusedNode() ?: return
        val selected = node.performAction(AccessibilityNodeInfo.ACTION_SELECT)
        if (!selected) node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        node.recycle()
    }

    private fun dispatchMediaPlayPause() {
        val down = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        val up = KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        audioManager.dispatchMediaKeyEvent(down)
        audioManager.dispatchMediaKeyEvent(up)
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
        private const val PREFS = "aabhas_vision_settings"
        private const val KEY_ENABLED = "shortcuts_enabled"
        private const val LONG_PRESS_MS = 550L
        private const val DOUBLE_PRESS_WINDOW_MS = 280L
    }
}
