package com.example.service

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.view.accessibility.AccessibilityEvent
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
        // Passive listener; global actions are triggered explicitly on user command.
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
    }
}
