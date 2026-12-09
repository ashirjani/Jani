package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class GlobalNavAction(val label: String) {
    HOME("Home"),
    BACK("Back"),
    RECENTS("Recents"),
    NOTIFICATIONS("Notifications"),
    QUICK_SETTINGS("Quick Settings"),
    LOCK_SCREEN("Lock Screen"),
    ;

    companion object {
        fun fromRaw(raw: String): GlobalNavAction? =
            entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
    }
}

class JaniAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()?.takeIf { it.isNotBlank() }
        if (pkg != null) {
            _currentForegroundPackage.value = pkg
        }
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
    }

    companion object {
        private var instance: JaniAccessibilityService? = null
        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _currentForegroundPackage = MutableStateFlow("")
        val currentForegroundPackage: StateFlow<String> = _currentForegroundPackage.asStateFlow()

        fun triggerGlobalAction(action: GlobalNavAction): Boolean {
            val service = instance ?: return false
            val code = when (action) {
                GlobalNavAction.HOME -> GLOBAL_ACTION_HOME
                GlobalNavAction.BACK -> GLOBAL_ACTION_BACK
                GlobalNavAction.RECENTS -> GLOBAL_ACTION_RECENTS
                GlobalNavAction.NOTIFICATIONS -> GLOBAL_ACTION_NOTIFICATIONS
                GlobalNavAction.QUICK_SETTINGS -> GLOBAL_ACTION_QUICK_SETTINGS
                GlobalNavAction.LOCK_SCREEN -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        GLOBAL_ACTION_LOCK_SCREEN
                    } else {
                        return false
                    }
                }
            }
            return service.performGlobalAction(code)
        }

        fun captureScreenContext(maxItems: Int = 55): String {
            val service = instance ?: return "Accessibility screen reader is OFF."
            val root = service.rootInActiveWindow ?: return "No active window visible right now."
            val pkg = root.packageName?.toString().orEmpty().ifBlank { _currentForegroundPackage.value }
            val lines = LinkedHashSet<String>()

            fun traverse(node: AccessibilityNodeInfo?, depth: Int) {
                if (node == null || lines.size >= maxItems || depth > 18) return
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val editable = node.isEditable
                val clickable = node.isClickable

                val label = when {
                    text.isNotBlank() && desc.isNotBlank() && !text.equals(desc, ignoreCase = true) -> "$text ($desc)"
                    text.isNotBlank() -> text
                    desc.isNotBlank() -> desc
                    else -> ""
                }
                if (label.isNotBlank()) {
                    val tag = buildString {
                        if (editable) append("[INPUT] ")
                        else if (clickable) append("[BTN] ")
                    }
                    lines.add("$tag${label.take(90)}")
                } else if (editable) {
                    lines.add("[INPUT] (text field)")
                }

                for (i in 0 until node.childCount) {
                    traverse(node.getChild(i), depth + 1)
                }
            }

            traverse(root, 0)
            return buildString {
                appendLine("Active app package: ${pkg.ifBlank { "unknown" }}")
                if (lines.isEmpty()) {
                    append("No readable text elements found on screen.")
                } else {
                    appendLine("Visible screen elements:")
                    lines.forEach { appendLine("- $it") }
                }
            }
        }

        fun clickByText(query: String): Boolean {
            val service = instance ?: return false
            val root = service.rootInActiveWindow ?: return false
            val clean = query.trim().lowercase()
            if (clean.isEmpty()) return false

            val candidates = mutableListOf<AccessibilityNodeInfo>()
            fun collect(node: AccessibilityNodeInfo?, depth: Int) {
                if (node == null || depth > 20) return
                val text = node.text?.toString()?.lowercase().orEmpty()
                val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
                if (clean in text || clean in desc) {
                    candidates.add(node)
                }
                for (i in 0 until node.childCount) {
                    collect(node.getChild(i), depth + 1)
                }
            }
            collect(root, 0)

            // Prefer exact match first, then clickable ancestor, then tap bounds
            val sorted = candidates.sortedBy { node ->
                val t = node.text?.toString()?.lowercase().orEmpty()
                val d = node.contentDescription?.toString()?.lowercase().orEmpty()
                if (t == clean || d == clean) 0 else 1
            }

            for (node in sorted) {
                var target: AccessibilityNodeInfo? = node
                while (target != null && !target.isClickable) {
                    target = target.parent
                }
                if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                if (!bounds.isEmpty && tapAbsolute(bounds.exactCenterX(), bounds.exactCenterY())) {
                    return true
                }
            }
            return false
        }

        fun typeText(spec: String): Boolean {
            val service = instance ?: return false
            val root = service.rootInActiveWindow ?: return false

            val parts = spec.split("|", limit = 2)
            val fieldHint: String?
            val textToType: String
            if (parts.size == 2) {
                fieldHint = parts[0].trim().lowercase().takeIf { it.isNotEmpty() }
                textToType = parts[1]
            } else {
                fieldHint = null
                textToType = spec
            }

            val editables = mutableListOf<AccessibilityNodeInfo>()
            fun collectEditables(node: AccessibilityNodeInfo?, depth: Int) {
                if (node == null || depth > 20) return
                if (node.isEditable) editables.add(node)
                for (i in 0 until node.childCount) {
                    collectEditables(node.getChild(i), depth + 1)
                }
            }
            collectEditables(root, 0)
            if (editables.isEmpty()) return false

            val chosen = if (fieldHint != null) {
                editables.firstOrNull { n ->
                    val t = n.text?.toString()?.lowercase().orEmpty()
                    val h = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) n.hintText?.toString()?.lowercase().orEmpty() else ""
                    val d = n.contentDescription?.toString()?.lowercase().orEmpty()
                    fieldHint in t || fieldHint in h || fieldHint in d
                } ?: editables.firstOrNull { it.isFocused } ?: editables.first()
            } else {
                editables.firstOrNull { it.isFocused } ?: editables.first()
            }

            chosen.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, textToType)
            }
            return chosen.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }

        fun pressSendOrSubmit(): Boolean {
            val sendLabels = listOf("send", "search", "submit", "post", "next", "done", "go", "بھیجیں", "भेजें")
            for (lbl in sendLabels) {
                if (clickByText(lbl)) return true
            }
            val service = instance ?: return false
            val root = service.rootInActiveWindow ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                if (focused != null && focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
                    return true
                }
            }
            return false
        }

        fun scroll(direction: String): Boolean {
            val service = instance ?: return false
            val dm = service.resources.displayMetrics
            val w = dm.widthPixels.toFloat()
            val h = dm.heightPixels.toFloat()
            val cx = w * 0.5f
            val cy = h * 0.5f

            val path = Path()
            when (direction.trim().uppercase()) {
                "UP" -> {
                    // Swipe finger down to scroll content up
                    path.moveTo(cx, h * 0.30f)
                    path.lineTo(cx, h * 0.78f)
                }
                "LEFT" -> {
                    path.moveTo(w * 0.80f, cy)
                    path.lineTo(w * 0.20f, cy)
                }
                "RIGHT" -> {
                    path.moveTo(w * 0.20f, cy)
                    path.lineTo(w * 0.80f, cy)
                }
                else -> {
                    // DOWN: swipe finger up
                    path.moveTo(cx, h * 0.78f)
                    path.lineTo(cx, h * 0.26f)
                }
            }

            val stroke = GestureDescription.StrokeDescription(path, 0L, 340L)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            return service.dispatchGesture(gesture, null, null)
        }

        fun tapAtPercent(spec: String): Boolean {
            val service = instance ?: return false
            val parts = spec.split(",", "|", " ").mapNotNull { it.trim().toFloatOrNull() }
            if (parts.size < 2) return false
            val xPct = (parts[0].coerceIn(1f, 99f)) / 100f
            val yPct = (parts[1].coerceIn(1f, 99f)) / 100f
            val dm = service.resources.displayMetrics
            return tapAbsolute(dm.widthPixels * xPct, dm.heightPixels * yPct)
        }

        private fun tapAbsolute(x: Float, y: Float): Boolean {
            val service = instance ?: return false
            val path = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, 90L)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            return service.dispatchGesture(gesture, null, null)
        }
    }
}
