package com.example.data.system

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import com.example.data.ai.DeviceActionType
import com.example.service.GlobalNavAction
import com.example.service.JaniAccessibilityService

data class DeviceActionOutcome(
    val executed: Boolean,
    val summary: String,
    val requiresAccessibilitySetup: Boolean = false,
)

class DeviceActionExecutor(private val context: Context) {

    @Volatile
    private var torchEnabled: Boolean = false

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
            DeviceActionType.SET_TIMER -> setTimer(cleanTarget)
            DeviceActionType.SEND_SMS -> sendSms(cleanTarget)
            DeviceActionType.SEND_WHATSAPP -> sendWhatsApp(cleanTarget)
            DeviceActionType.DIAL_NUMBER -> dialNumber(cleanTarget)
            DeviceActionType.SEARCH_WEB -> searchWeb(cleanTarget)
            DeviceActionType.PLAY_YOUTUBE -> playYouTube(cleanTarget)
            DeviceActionType.NAVIGATE_TO -> navigateTo(cleanTarget)
            DeviceActionType.TOGGLE_FLASHLIGHT -> toggleFlashlight(cleanTarget)
            DeviceActionType.VOLUME_CONTROL -> controlVolume(cleanTarget)
            DeviceActionType.MEDIA_CONTROL -> controlMedia(cleanTarget)
            DeviceActionType.OPEN_CAMERA -> openCamera(cleanTarget)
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
            DeviceActionOutcome(true, String.format("Alarm set for %02d:%02d", hour, minute))
        } catch (e: Exception) {
            DeviceActionOutcome(false, "No Clock app available to set alarm: ${e.localizedMessage}")
        }
    }

    private fun setTimer(spec: String): DeviceActionOutcome {
        val parts = spec.split("|", limit = 2)
        val rawSec = parts.getOrNull(0)?.trim()?.filter { it.isDigit() }?.toIntOrNull() ?: 60
        val seconds = rawSec.coerceIn(1, 86_400)
        val label = parts.getOrNull(1)?.trim().orEmpty().ifBlank { "JANI Timer" }

        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            DeviceActionOutcome(true, "Timer started for ${seconds}s ($label)")
        } catch (e: Exception) {
            DeviceActionOutcome(false, "No Clock app available for timer: ${e.localizedMessage}")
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

    private fun sendWhatsApp(spec: String): DeviceActionOutcome {
        val parts = spec.split("|", limit = 2)
        val rawRecipient = parts.getOrNull(0)?.trim().orEmpty()
        val digits = rawRecipient.filter { it.isDigit() }
        val message = parts.getOrNull(1)?.trim().orEmpty()

        val waPkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { pkg ->
            context.packageManager.getLaunchIntentForPackage(pkg) != null
        }

        if (digits.length >= 7) {
            val url = "https://wa.me/$digits?text=${Uri.encode(message)}"
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                if (waPkg != null) setPackage(waPkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                context.startActivity(intent)
                DeviceActionOutcome(true, "WhatsApp chat opened for $digits")
            } catch (e: Exception) {
                DeviceActionOutcome(false, "Unable to open WhatsApp chat: ${e.localizedMessage}")
            }
        }

        if (message.isNotBlank() && waPkg != null) {
            try {
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, message)
                    setPackage(waPkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(share)
                return DeviceActionOutcome(true, "WhatsApp message prepared for contact selection")
            } catch (_: Exception) {
            }
        }

        return openApp("WhatsApp", emptyList())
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

    private fun playYouTube(query: String): DeviceActionOutcome {
        val clean = query.trim()
        val ytPkg = "com.google.android.youtube"
        val hasYt = context.packageManager.getLaunchIntentForPackage(ytPkg) != null
        val intent = if (hasYt && clean.isNotEmpty()) {
            Intent(Intent.ACTION_SEARCH).apply {
                setPackage(ytPkg)
                putExtra("query", clean)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(clean)}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return try {
            context.startActivity(intent)
            DeviceActionOutcome(true, "YouTube search opened: $clean")
        } catch (e: Exception) {
            searchWeb("youtube $clean")
        }
    }

    private fun navigateTo(destination: String): DeviceActionOutcome {
        val clean = destination.trim()
        if (clean.isEmpty()) return openApp("Maps", emptyList())
        val navIntent = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${Uri.encode(clean)}")).apply {
            setPackage("com.google.android.apps.maps")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(navIntent)
            DeviceActionOutcome(true, "Navigation opened for $clean")
        } catch (_: Exception) {
            val fallback = Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=${Uri.encode(clean)}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(fallback)
                DeviceActionOutcome(true, "Maps opened for $clean")
            } catch (e: Exception) {
                DeviceActionOutcome(false, "Unable to open Maps: ${e.localizedMessage}")
            }
        }
    }

    private fun toggleFlashlight(mode: String): DeviceActionOutcome {
        return try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val isBack = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                hasFlash && isBack
            } ?: cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return DeviceActionOutcome(false, "No flashlight hardware detected on this device.")

            val targetOn = when (mode.lowercase()) {
                "on", "true", "enable", "start" -> true
                "off", "false", "disable", "stop" -> false
                else -> !torchEnabled
            }
            cm.setTorchMode(cameraId, targetOn)
            torchEnabled = targetOn
            DeviceActionOutcome(true, if (targetOn) "Flashlight turned ON" else "Flashlight turned OFF")
        } catch (e: Exception) {
            DeviceActionOutcome(false, "Unable to control flashlight: ${e.localizedMessage}")
        }
    }

    private fun controlVolume(mode: String): DeviceActionOutcome {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val lower = mode.lowercase()
            when {
                "mute" in lower && "unmute" !in lower -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                    DeviceActionOutcome(true, "Media volume muted")
                }
                "unmute" in lower -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
                    DeviceActionOutcome(true, "Media volume unmuted")
                }
                "max" in lower || "full" in lower -> {
                    val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, maxVol, AudioManager.FLAG_SHOW_UI)
                    DeviceActionOutcome(true, "Volume set to maximum")
                }
                "down" in lower || "low" in lower || "kam" in lower -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
                    DeviceActionOutcome(true, "Volume decreased")
                }
                else -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
                    DeviceActionOutcome(true, "Volume increased")
                }
            }
        } catch (e: Exception) {
            DeviceActionOutcome(false, "Unable to adjust volume: ${e.localizedMessage}")
        }
    }

    private fun controlMedia(command: String): DeviceActionOutcome {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val keyCode = when (command.lowercase()) {
                "next", "skip", "agla" -> KeyEvent.KEYCODE_MEDIA_NEXT
                "previous", "prev", "pichla", "back" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
                "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
                "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
                else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            }
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
            DeviceActionOutcome(true, "Media playback command: $command")
        } catch (e: Exception) {
            DeviceActionOutcome(false, "Unable to control media: ${e.localizedMessage}")
        }
    }

    private fun openCamera(mode: String): DeviceActionOutcome {
        val action = if (mode.contains("video", ignoreCase = true)) {
            MediaStore.INTENT_ACTION_VIDEO_CAMERA
        } else {
            MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
        }
        val intent = Intent(action).apply {
            if (mode.contains("selfie", ignoreCase = true) || mode.contains("front", ignoreCase = true)) {
                putExtra("android.intent.extras.CAMERA_FACING", 1)
                putExtra("android.intent.extras.LENS_FACING_FRONT", 1)
                putExtra("android.intent.extra.USE_FRONT_CAMERA", true)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            DeviceActionOutcome(true, "Camera opened ($mode)")
        } catch (e: Exception) {
            DeviceActionOutcome(false, "No camera app available: ${e.localizedMessage}")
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
