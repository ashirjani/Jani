package com.example.data.system

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

data class SystemTelemetry(
    val cpuPercent: Int = 0,
    val cpuCores: Int = Runtime.getRuntime().availableProcessors(),
    val ramPercent: Int = 0,
    val ramUsedGb: Float = 0f,
    val ramTotalGb: Float = 0f,
    val storagePercent: Int = 0,
    val storageUsedGb: Float = 0f,
    val storageTotalGb: Float = 0f,
    val rxKbps: Float = 0f,
    val txKbps: Float = 0f,
    val networkLabel: String = "Offline",
    val batteryPercent: Int = 100,
    val networkHistory: List<Float> = List(24) { 0f },
)

data class WeatherSnapshot(
    val temperatureC: Int? = null,
    val condition: String = "Syncing...",
    val locationLabel: String = "Local",
    val isNight: Boolean = false,
)

data class InstalledAppInfo(
    val label: String,
    val packageName: String,
)

class DeviceTelemetryProvider(private val context: Context) {
    private var lastRxBytes: Long = TrafficStats.getTotalRxBytes().coerceAtLeast(0L)
    private var lastTxBytes: Long = TrafficStats.getTotalTxBytes().coerceAtLeast(0L)
    private var lastSampleTimeMs: Long = SystemClock.elapsedRealtime()
    private var lastProcCpuMs: Long = Process.getElapsedCpuTime()
    private var lastWallMs: Long = SystemClock.elapsedRealtime()
    private val historyBuffer = ArrayDeque<Float>(24).apply { repeat(24) { add(0f) } }

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    fun readTelemetry(): SystemTelemetry {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        val totalMem = memInfo.totalMem.coerceAtLeast(1L)
        val usedMem = (totalMem - memInfo.availMem).coerceAtLeast(0L)
        val ramPercent = ((usedMem.toDouble() / totalMem.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
        val gbDiv = 1024f * 1024f * 1024f

        val statFs = StatFs(Environment.getDataDirectory().path)
        val totalStorage = statFs.totalBytes.coerceAtLeast(1L)
        val availStorage = statFs.availableBytes.coerceAtLeast(0L)
        val usedStorage = (totalStorage - availStorage).coerceAtLeast(0L)
        val storagePercent = ((usedStorage.toDouble() / totalStorage.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)

        val nowMs = SystemClock.elapsedRealtime()
        val elapsedSec = ((nowMs - lastSampleTimeMs).coerceAtLeast(200L)) / 1000f
        val curRx = TrafficStats.getTotalRxBytes().coerceAtLeast(0L)
        val curTx = TrafficStats.getTotalTxBytes().coerceAtLeast(0L)
        val rxKbps = if (curRx >= lastRxBytes) ((curRx - lastRxBytes) / 1024f) / elapsedSec else 0f
        val txKbps = if (curTx >= lastTxBytes) ((curTx - lastTxBytes) / 1024f) / elapsedSec else 0f
        lastRxBytes = curRx
        lastTxBytes = curTx
        lastSampleTimeMs = nowMs

        val totalTraffic = (rxKbps + txKbps).coerceAtLeast(0f)
        if (historyBuffer.size >= 24) historyBuffer.removeFirst()
        historyBuffer.addLast(totalTraffic)

        val cpuPercent = readCpuUsagePercent()

        val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val batteryPct = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)

        return SystemTelemetry(
            cpuPercent = cpuPercent,
            cpuCores = Runtime.getRuntime().availableProcessors(),
            ramPercent = ramPercent,
            ramUsedGb = usedMem / gbDiv,
            ramTotalGb = totalMem / gbDiv,
            storagePercent = storagePercent,
            storageUsedGb = usedStorage / gbDiv,
            storageTotalGb = totalStorage / gbDiv,
            rxKbps = rxKbps,
            txKbps = txKbps,
            networkLabel = resolveNetworkLabel(),
            batteryPercent = batteryPct,
            networkHistory = historyBuffer.toList(),
        )
    }

    private fun readCpuUsagePercent(): Int {
        // Try /proc/loadavg first, then fall back to process CPU delta normalized by cores
        try {
            val loadFile = File("/proc/loadavg")
            if (loadFile.canRead()) {
                val firstToken = loadFile.readText().trim().split(Regex("\\s+")).firstOrNull()?.toDoubleOrNull()
                if (firstToken != null) {
                    val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
                    return ((firstToken / cores) * 100.0).roundToInt().coerceIn(2, 100)
                }
            }
        } catch (_: Exception) {
        }

        val nowWall = SystemClock.elapsedRealtime()
        val nowCpu = Process.getElapsedCpuTime()
        val wallDelta = (nowWall - lastWallMs).coerceAtLeast(100L)
        val cpuDelta = (nowCpu - lastProcCpuMs).coerceAtLeast(0L)
        lastWallMs = nowWall
        lastProcCpuMs = nowCpu
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        return ((cpuDelta.toDouble() / (wallDelta * cores)) * 100.0).roundToInt().coerceIn(1, 100)
    }

    private fun resolveNetworkLabel(): String {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return "Offline"
        val caps = cm.getNetworkCapabilities(net) ?: return "Offline"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi Connected"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Connected"
        }
    }

    fun getInstalledLaunchableApps(): List<InstalledAppInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val flags = PackageManager.MATCH_ALL.toLong()
        val resolveList = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(flags))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        }
        val apps = resolveList
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null
                val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
                if (label.isEmpty()) return@mapNotNull null
                InstalledAppInfo(label = label, packageName = pkg)
            }
            .toMutableList()

        val knownPackages = listOf(
            "com.whatsapp" to "WhatsApp",
            "com.whatsapp.w4b" to "WhatsApp Business",
            "com.google.android.youtube" to "YouTube",
            "com.android.chrome" to "Chrome",
            "com.instagram.android" to "Instagram",
            "com.facebook.katana" to "Facebook",
            "com.zhiliaoapp.musically" to "TikTok",
            "com.snapchat.android" to "Snapchat",
            "org.telegram.messenger" to "Telegram",
            "com.google.android.gm" to "Gmail",
            "com.google.android.apps.maps" to "Maps",
            "com.android.settings" to "Settings",
        )
        for ((pkg, fallbackLabel) in knownPackages) {
            if (apps.none { it.packageName == pkg } && pm.getLaunchIntentForPackage(pkg) != null) {
                val realLabel = runCatching {
                    val ai = pm.getApplicationInfo(pkg, 0)
                    pm.getApplicationLabel(ai).toString().trim()
                }.getOrDefault(fallbackLabel).ifBlank { fallbackLabel }
                apps.add(InstalledAppInfo(label = realLabel, packageName = pkg))
            }
        }

        return apps
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    suspend fun fetchLiveWeather(): WeatherSnapshot = withContext(Dispatchers.IO) {
        val (lat, lon, label) = resolveCoordinates()
        try {
            val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code,is_day"
            val req = Request.Builder().url(url).get().build()
            val res = httpClient.newCall(req).execute()
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful || body.isBlank()) {
                return@withContext WeatherSnapshot(null, "Weather Unavailable", label, false)
            }
            val current = JSONObject(body).getJSONObject("current")
            val temp = current.getDouble("temperature_2m").roundToInt()
            val code = current.optInt("weather_code", 0)
            val isDay = current.optInt("is_day", 1) == 1
            WeatherSnapshot(
                temperatureC = temp,
                condition = mapWeatherCode(code),
                locationLabel = label,
                isNight = !isDay,
            )
        } catch (_: Exception) {
            WeatherSnapshot(null, "Offline", label, false)
        }
    }

    @Suppress("MissingPermission")
    private fun resolveCoordinates(): Triple<Double, Double, String> {
        val hasCoarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (hasCoarse) {
            try {
                val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
                val loc = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                    ?: lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                if (loc != null) {
                    return Triple(loc.latitude, loc.longitude, "GPS Region")
                }
            } catch (_: Exception) {
            }
        }
        val tzId = TimeZone.getDefault().id
        return when {
            tzId.contains("Karachi", ignoreCase = true) -> Triple(33.6844, 73.0479, "Islamabad, PK")
            tzId.contains("Kolkata", ignoreCase = true) -> Triple(28.6139, 77.2090, "New Delhi, IN")
            tzId.contains("Dubai", ignoreCase = true) -> Triple(25.2048, 55.2708, "Dubai, UAE")
            tzId.contains("London", ignoreCase = true) -> Triple(51.5072, -0.1276, "London, UK")
            else -> Triple(33.6844, 73.0479, TimeZone.getDefault().id.substringAfterLast('/').replace('_', ' '))
        }
    }

    private fun mapWeatherCode(code: Int): String = when (code) {
        0 -> "Clear Sky"
        1, 2 -> "Partly Cloudy"
        3 -> "Overcast"
        45, 48 -> "Foggy"
        51, 53, 55, 61, 63, 65 -> "Rain"
        71, 73, 75 -> "Snow"
        80, 81, 82 -> "Showers"
        95, 96, 99 -> "Thunderstorm"
        else -> "Clear"
    }
}
