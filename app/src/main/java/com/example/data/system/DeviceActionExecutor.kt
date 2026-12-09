package com.example.data.system

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.Settings
import com.example.data.ai.DeviceActionType
import com.example.service.GlobalNavAction
import com.example.service.JaniAccessibilityService

data class DeviceActionOutcome(
    val executed: Boolean,
    val summary: String,
    val requiresAccessibilitySetup: Boolean = false,
)

class DeviceActionExecutor(private val context: Context) {

    fun execute(
        actionType: DeviceActionType,
        target: String?,
        installedApps: List<InstalledAppInfo>,
    ): DeviceActionOutcome {
        val cleanTarget = target?.trim().orEmpty()
        return when (actionType) {
            DeviceActionType.NONE -> DeviceActionOutcome(true, "")
            DeviceActionType.GENERATE_IMAGE -> DeviceActionOutcome(true, "Generating image: $cleanTarget")
            DeviceActionType.SET_VOICE_GENDER -> DeviceActionOutcome(true, "Voice switched to ${cleanTarget.uppercase()}")
            DeviceActionType.READ_SCREEN -> readScreenOutcome()
            DeviceActionType.CLICK_TEXT -> requireAccessibilityAction("Click '$cleanTarget'") {
                JaniAccessibilityService.clickByText(cleanTarget)
            }
            DeviceActionType.TYPE_TEXT -> requireAccessibilityAction("Type text") {
                JaniAccessibilityService.typeText(cleanTarget)
            }
            DeviceActionType.SCROLL_SCREEN -> requireAccessibilityAction("Scroll $cleanTarget") {
                JaniAccessibilityService.scroll(cleanTarget)
            }
            DeviceActionType.TAP_POINT -> requireAccessibilityAction("Tap screen ($cleanTarget)") {
                JaniAccessibilityService.tapAtPercent(cleanTarget)
            }
            DeviceActionType.PRESS_SEND -> requireAccessibilityAction("Press Send/Submit") {
                JaniAccessibilityService.pressSendOrSubmit()
            }
            DeviceActionType.OPEN_APP -> openApp(cleanTarget, installedApps)
            DeviceActionType.SET_ALARM -> setAlarm(cleanTarget)
            DeviceActionType.SEND_SMS -> sendSms(cleanTarget)
            DeviceActionType.DIAL_NUMBER -> dialNumber(cleanTarget)
            DeviceActionType.SEARCH_WEB -> searchWeb(cleanTarget)
            DeviceActionType.OPEN_SETTINGS -> openSettings(cleanTarget)
            DeviceActionType.GLOBAL_ACTION -> executeGlobalAction(cleanTarget)
        }
    }

    private fun readScreenOutcome(): DeviceActionOutcome {
        if (!JaniAccessibilityService.isConnected.value) {
            openSettings("accessibility")
            return DeviceActionOutcome(
                executed = false,
                summary = "Enable JANI AI Device Control in Accessibility Settings so JANI can see and control your screen.",
                requiresAccessibilitySetup = true,
            )
        }
        return DeviceActionOutcome(true, "Inspected active screen.")
    }

    private fun requireAccessibilityAction(label: String, block: () -> Boolean): DeviceActionOutcome {
        if (!JaniAccessibilityService.isConnected.value) {
            openSettings("accessibility")
            return DeviceActionOutcome(
                executed = false,
                summary = "Enable JANI AI Device Control in Accessibility Settings to run: $label",
                requiresAccessibilitySetup = true,
            )
        }
        val ok = block()
        return if (ok) {
            DeviceActionOutcome(true, label)
        } else {
            DeviceActionOutcome(false, "Could not find or perform '$label' on the current screen.")
        }
    }

    private fun openApp(query: String, installedApps: List<InstalledAppInfo>): DeviceActionOutcome {
        if (query.isBlank()) return DeviceActionOutcome(false, "No app name specified.")
        val normalized = query.lowercase().replace(Regex("[\\s'._-]+"), "")

        val directPackageAliases = mapOf(
            "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
            "whatsappbusiness" to listOf("com.whatsapp.w4b", "com.whatsapp"),
            "واٹسایپ" to listOf("com.whatsapp", "com.whatsapp.w4b"),
            "youtube" to listOf("com.google.android.youtube"),
            "یوٹیوب" to listOf("com.google.android.youtube"),
            "chrome" to listOf("com.android.chrome"),
            "instagram" to listOf("com.instagram.android"),
            "facebook" to listOf("com.facebook.katana", "com.facebook.lite"),
            "tiktok" to listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
            "telegram" to listOf("org.telegram.messenger"),
            "gmail" to listOf("com.google.android.gm"),
            "maps" to listOf("com.google.android.apps.maps"),
            "settings" to listOf("com.android.settings"),
        )

        directPackageAliases[normalized]?.forEach { pkg ->
            val launch = context.packageManager.getLaunchIntentForPackage(pkg)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (launch != null) {
                return try {
                    context.startActivity(launch)
                    DeviceActionOutcome(true, "Opened $query")
                } catch (_: Exception) {
                    DeviceActionOutcome(false, "Failed to open $query.")
                }
            }
        }

        val match = installedApps.firstOrNull { it.label.equals(query, ignoreCase = true) }
            ?: installedApps.firstOrNull { it.label.lowercase().replace(Regex("[\\s'._-]+"), "") == normalized }
            ?: installedApps.firstOrNull { it.label.lowercase().contains(query.lowercase()) }
            ?: installedApps.firstOrNull { query.lowercase().contains(it.label.lowercase()) }
            ?: installedApps.firstOrNull { it.packageName.lowercase().contains(normalized) }
        if (match == null) {
            return DeviceActionOutcome(false, "App '$query' was not found on this device.")
        }
        val launchIntent = context.packageManager.getLaunchIntentForPackage(match.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?: return DeviceActionOutcome(false, "Cannot launch ${match.label}.")
        return try {
            context.startActivity(launchIntent)
            DeviceActionOutcome(true, "Opened ${match.label}")
        } catch (e: Exception) {
            DeviceActionOutcome(false, "Failed to open ${match.label}: ${e.localizedMessage}")
        }
    }

    private fun setAlarm(spec: String): DeviceActionOutcome {
        val parts = spec.split("|", limit = 2)
        val timePart = parts.getOrNull(0)?.trim().orEmpty()
        val label = parts.getOrNull(1)?.trim().orEmpty().ifBlank { "JANI AI Alarm" }
        val hm = timePart.split(":")
        val hour = hm.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 7
        val minute = hm.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0

        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            DeviceActionOutcome(true, String.format("Alarm screen opened for %02d:%02d", hour, minute))
        } catch (e: Exception) {
            DeviceActionOutcome(false, "No Clock app available to set alarm: ${e.localizedMessage}")
        }
    }

    private fun sendSms(spec: String): DeviceActionOutcome {
        val parts = spec.split("|", limit = 2)
        val phone = parts.getOrNull(0)?.trim().orEmpty()
        val message = parts.getOrNull(1)?.trim().orEmpty()
        val uri = Uri.parse("smsto:${Uri.encode(phone)}")
        val intent = Intent(Intent.ACTION_SENDTO, uri).apply {
            if (message.isNotBlank()) putExtra("sms_body", message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            DeviceActionOutcome(true, "SMS composer opened${if (phone.isNotBlank()) " for $phone" else ""}")
        } catch (e: Exception) {
            DeviceActionOutcome(false, "No SMS app found: ${e.localizedMessage}")
        }
    }

    private fun dialNumber(phone: String): DeviceActionOutcome {
        val cleanPhone = phone.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$cleanPhone")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            DeviceActionOutcome(true, "Dialer opened for $cleanPhone")
        } catch (e: Exception) {
            DeviceActionOutcome(false, "Unable to open dialer: ${e.localizedMessage}")
        }
    }

    fun searchWeb(query: String): DeviceActionOutcome {
        val url = if (query.startsWith("http://") || query.startsWith("https://")) {
            query
        } else {
            "https://www.google.com/search?q=${Uri.encode(query)}"
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            DeviceActionOutcome(true, "Web search opened: $query")
        } catch (e: Exception) {
            DeviceActionOutcome(false, "No browser available: ${e.localizedMessage}")
        }
    }

    fun openSettings(panel: String): DeviceActionOutcome {
        val normalized = panel.lowercase()
        val intent = when {
            normalized.contains("internet") || normalized.contains("data") -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
                } else {
                    Intent(Settings.ACTION_WIRELESS_SETTINGS)
                }
            }
            normalized.contains("wifi") -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    Intent(Settings.Panel.ACTION_WIFI)
                } else {
                    Intent(Settings.ACTION_WIFI_SETTINGS)
                }
            }
            normalized.contains("bluetooth") -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            normalized.contains("access") -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            normalized.contains("volume") || normalized.contains("sound") -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    Intent(Settings.Panel.ACTION_VOLUME)
                } else {
                    Intent(Settings.ACTION_SOUND_SETTINGS)
                }
            }
            else -> Intent(Settings.ACTION_SETTINGS)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        return try {
            context.startActivity(intent)
            DeviceActionOutcome(true, "Opened Android $panel settings")
        } catch (e: Exception) {
            DeviceActionOutcome(false, "Could not open settings: ${e.localizedMessage}")
        }
    }

    fun executeGlobalAction(actionName: String): DeviceActionOutcome {
        val navAction = GlobalNavAction.fromRaw(actionName)
            ?: return DeviceActionOutcome(false, "Unknown navigation command: $actionName")
        if (!JaniAccessibilityService.isConnected.value) {
            openSettings("accessibility")
            return DeviceActionOutcome(
                executed = false,
                summary = "Enable JANI AI Device Control in Accessibility Settings to run ${navAction.label}.",
                requiresAccessibilitySetup = true,
            )
        }
        val ok = JaniAccessibilityService.triggerGlobalAction(navAction)
        return if (ok) {
            DeviceActionOutcome(true, "Executed global action: ${navAction.label}")
        } else {
            DeviceActionOutcome(false, "Accessibility action ${navAction.label} is unsupported on this Android version.")
        }
    }
}
