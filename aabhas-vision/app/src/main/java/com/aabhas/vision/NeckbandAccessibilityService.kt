package com.aabhas.vision

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class NeckbandAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var audioManager: AudioManager
    private var mediaSession: MediaSession? = null
    private var receiverRegistered = false
    private val pendingSingles = mutableMapOf<KeyKind, Runnable>()
    private val longPressTasks = mutableMapOf<KeyKind, Runnable>()
    private val longTriggered = mutableSetOf<KeyKind>()
    private enum class KeyKind { VOLUME_PLUS, PLAY_PAUSE, VOLUME_MINUS }

    private val shortcutReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = refreshMediaSessionState()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val filter = IntentFilter(ACTION_UPDATE_SHORTCUTS)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(shortcutReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else {
            @Suppress("DEPRECATION")
            registerReceiver(shortcutReceiver, filter)
        }
        receiverRegistered = true
        createMediaSession()
        refreshMediaSessionState()
        diagnostics().edit().putString("service_state", "connected").commit()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = cancelAllPending()

    override fun onDestroy() {
        cancelAllPending()
        if (receiverRegistered) {
            try { unregisterReceiver(shortcutReceiver) } catch (_: IllegalArgumentException) { }
        }
        mediaSession?.run { isActive = false; release() }
        mediaSession = null
        diagnostics().edit().putString("service_state", "disconnected").commit()
        super.onDestroy()
    }

    private fun createMediaSession() {
        if (mediaSession != null) return
        val session = MediaSession(this, "AabhasVisionNeckband")
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
        session.setCallback(object : MediaSession.Callback() {
            override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                @Suppress("DEPRECATION")
                val event = mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT) as? KeyEvent ?: return false
                return handlePlayPauseKeyEvent(event) || super.onMediaButtonEvent(mediaButtonIntent)
            }
        }, handler)
        session.setPlaybackToRemote(object : VolumeProvider(VOLUME_CONTROL_RELATIVE, 100, 50) {
            override fun onAdjustVolume(direction: Int) {
                val label = if (direction > 0) "VOLUME_PLUS" else if (direction < 0) "VOLUME_MINUS" else "VOLUME_SAME"
                diagnostics().edit()
                    .putString("last_key_event", "MediaSession VolumeProvider received " + label)
                    .putLong("last_key_event_time", System.currentTimeMillis())
                    .putInt("key_event_count", diagnostics().getInt("key_event_count", 0) + 1)
                    .commit()
                if (!isShortcutsEnabled()) return
                if (direction > 0) performSingleAction(KeyKind.VOLUME_PLUS)
                if (direction < 0) performSingleAction(KeyKind.VOLUME_MINUS)
            }
        })
        mediaSession = session
    }

    private fun refreshMediaSessionState() {
        val enabled = isShortcutsEnabled()
        mediaSession?.isActive = enabled
        diagnostics().edit().putString("media_session_state", if (enabled) "active_remote_volume" else "released").commit()
    }

    private fun handlePlayPauseKeyEvent(event: KeyEvent): Boolean {
        val kind = when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> KeyKind.PLAY_PAUSE
            else -> return false
        }
        recordKeyEvent(kind, event)
        if (!isShortcutsEnabled()) return false
        return handleGestureKeyEvent(kind, event)
    }

    private fun recordKeyEvent(kind: KeyKind, event: KeyEvent) {
        val actionName = if (event.action == KeyEvent.ACTION_DOWN) "DOWN" else if (event.action == KeyEvent.ACTION_UP) "UP" else "ACTION_" + event.action
        diagnostics().edit()
            .putString("last_key_event", kind.name + ": " + KeyEvent.keyCodeToString(event.keyCode) + ", " + actionName + ", repeat " + event.repeatCount + ", device " + event.deviceId)
            .putLong("last_key_event_time", System.currentTimeMillis())
            .putInt("key_event_count", diagnostics().getInt("key_event_count", 0) + 1)
            .commit()
    }

    private fun handleGestureKeyEvent(kind: KeyKind, event: KeyEvent): Boolean {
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
                val previous = pendingSingles.remove(kind)
                if (previous != null) {
                    handler.removeCallbacks(previous)
                    performDoubleAction(kind)
                } else {
                    val single = Runnable { pendingSingles.remove(kind); performSingleAction(kind) }
                    pendingSingles[kind] = single
                    handler.postDelayed(single, DOUBLE_PRESS_WINDOW_MS)
                }
                return true
            }
        }
        return false
    }

    private fun diagnostics() = getSharedPreferences(DIAGNOSTICS, Context.MODE_PRIVATE)
    private fun isShortcutsEnabled() = diagnostics().getBoolean("shortcuts_enabled", true)

    private fun performSingleAction(kind: KeyKind) {
        when (kind) {
            KeyKind.VOLUME_PLUS -> moveAccessibilityFocus(true)
            KeyKind.VOLUME_MINUS -> moveAccessibilityFocus(false)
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
            KeyKind.VOLUME_PLUS -> audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
            KeyKind.VOLUME_MINUS -> audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
            KeyKind.PLAY_PAUSE -> selectFocusedNode()
        }
    }

    private fun moveAccessibilityFocus(forward: Boolean) {
        val root = rootInActiveWindow ?: return
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        collectFocusableNodes(root, nodes)
        if (nodes.isEmpty()) { root.recycle(); return }
        val current = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
        val index = nodes.indexOfFirst { it == current }
        val next = when {
            index < 0 && forward -> 0
            index < 0 -> nodes.lastIndex
            forward -> (index + 1).coerceAtMost(nodes.lastIndex)
            else -> (index - 1).coerceAtLeast(0)
        }
        nodes[next].performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        current?.recycle()
        nodes.forEach { it.recycle() }
        root.recycle()
    }

    private fun collectFocusableNodes(node: AccessibilityNodeInfo, output: MutableList<AccessibilityNodeInfo>) {
        if (node.isVisibleToUser && (node.isFocusable || node.isClickable || !node.text.isNullOrBlank() || !node.contentDescription.isNullOrBlank())) {
            output.add(AccessibilityNodeInfo.obtain(node))
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectFocusableNodes(child, output)
            child.recycle()
        }
    }

    private fun focusedNode(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY) ?: root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val result = focused?.let { AccessibilityNodeInfo.obtain(it) }
        focused?.recycle()
        root.recycle()
        return result
    }

    private fun activateFocusedNode() {
        val node = focusedNode() ?: return
        if (!node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) node.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        node.recycle()
    }

    private fun selectFocusedNode() {
        val node = focusedNode() ?: return
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SELECT)) node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        node.recycle()
    }

    private fun dispatchMediaPlayPause() {
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
    }

    private fun cancelPendingSingle(kind: KeyKind) { pendingSingles.remove(kind)?.let(handler::removeCallbacks) }
    private fun cancelAllPending() {
        pendingSingles.values.forEach(handler::removeCallbacks)
        longPressTasks.values.forEach(handler::removeCallbacks)
        pendingSingles.clear()
        longPressTasks.clear()
        longTriggered.clear()
    }

    companion object {
        private const val DIAGNOSTICS = "aabhas_vision_diagnostics"
        private const val ACTION_UPDATE_SHORTCUTS = "com.aabhas.vision.UPDATE_SHORTCUTS"
        private const val LONG_PRESS_MS = 550L
        private const val DOUBLE_PRESS_WINDOW_MS = 280L
    }
}
