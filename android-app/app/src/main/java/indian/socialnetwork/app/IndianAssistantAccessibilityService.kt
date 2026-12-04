package indian.socialnetwork.app

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityEvent
import android.speech.tts.TextToSpeech
import java.util.Locale

class IndianAssistantAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() { super.onServiceConnected(); instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }

    fun lockScreen(): Boolean =
        Build.VERSION.SDK_INT >= 28 && performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)

    fun takeScreenshot(): Boolean {
        if (Build.VERSION.SDK_INT < 28) return false
        Handler(Looper.getMainLooper()).postDelayed({
            performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
        }, 650)
        return true
    }

    private fun targetWindowRoot(): AccessibilityNodeInfo? {
        val candidates = windows.mapNotNull { it.root }
            .filter { it.packageName?.toString() != packageName }
        return candidates.firstOrNull() ?: rootInActiveWindow
    }

    fun readCurrentScreen(): String {
        val candidates = windows.mapNotNull { it.root }
            .filter { it.packageName?.toString() != packageName }
        val best = candidates.map { root ->
            val parts = mutableListOf<String>()
            collectText(root, parts)
            parts.distinct()
        }.maxByOrNull { it.size }
        val text = best ?: targetWindowRoot()?.let { root ->
            val parts = mutableListOf<String>()
            collectText(root, parts)
            parts.distinct()
        }.orEmpty()
        return text.joinToString(". ").take(3500)
    }

    private fun collectText(node: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (node == null || out.size >= 250) return
        val isPassword = node.isPassword
        val value = if (isPassword) "" else node.text?.toString()?.trim().orEmpty()
        val description = if (isPassword) "" else node.contentDescription?.toString()?.trim().orEmpty()
        if (value.isNotBlank()) out.add(value)
        else if (description.isNotBlank()) out.add(description)
        for (index in 0 until node.childCount) collectText(node.getChild(index), out)
    }

    fun copyFocusedText(): Boolean {
        val root = targetWindowRoot() ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        if (focused.isPassword) return false
        return focused.performAction(AccessibilityNodeInfo.ACTION_COPY)
    }

    fun pasteClipboardText(): Boolean {
        val root = rootInActiveWindow ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        if (focused.isPassword) return false
        return focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }

    companion object { @Volatile private var instance: IndianAssistantAccessibilityService? = null
        fun current() = instance
    }
}
