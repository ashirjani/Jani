package com.example.data.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.data.model.ChatMessage
import com.example.data.model.MemoryCategory
import com.example.data.model.MemoryItem
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private const val TAG = "JaniAiRepository"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val IMAGE_TIMEOUT_MS = 60_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

enum class DeviceActionType {
    NONE,
    OPEN_APP,
    SET_ALARM,
    SEND_SMS,
    DIAL_NUMBER,
    SEARCH_WEB,
    OPEN_SETTINGS,
    GLOBAL_ACTION,
    GENERATE_IMAGE,
    ;

    companion object {
        fun fromRaw(raw: String?): DeviceActionType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NONE
    }
}

data class JaniAssistantResult(
    val reply: String,
    val detectedLanguage: String,
    val memoryToSave: String? = null,
    val memoryCategory: MemoryCategory = MemoryCategory.GENERAL,
    val actionType: DeviceActionType = DeviceActionType.NONE,
    val actionTarget: String? = null,
)

class JaniAiRepository {
    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .build()
    }

    private val assistantResponseSchema = Schema.obj(
        properties = mapOf(
            "reply" to Schema.string(description = "Direct, helpful response in the user's language (Urdu, Roman Urdu, Hindi, or English)."),
            "detectedLanguage" to Schema.enumeration(
                values = listOf("en", "ur", "hi"),
                description = "Primary language code for TTS speech synthesis: ur for Urdu/Roman Urdu, hi for Hindi, en for English."
            ),
            "memoryToSave" to Schema.string(
                description = "Concise personal fact, preference, or reminder to store permanently if the user asked JANI to remember something or shared important personal info. Omit if nothing to save.",
                nullable = true
            ),
            "memoryCategory" to Schema.enumeration(
                values = listOf("preference", "fact", "task", "contact", "general"),
                description = "Category for memoryToSave."
            ),
            "actionType" to Schema.enumeration(
                values = listOf(
                    "NONE",
                    "OPEN_APP",
                    "SET_ALARM",
                    "SEND_SMS",
                    "DIAL_NUMBER",
                    "SEARCH_WEB",
                    "OPEN_SETTINGS",
                    "GLOBAL_ACTION",
                    "GENERATE_IMAGE"
                ),
                description = "Device or generation action to execute if explicitly requested."
            ),
            "actionTarget" to Schema.string(
                description = "Action target: app name for OPEN_APP; 'HH:mm|Label' for SET_ALARM; 'phone|message' for SEND_SMS; phone for DIAL_NUMBER; query for SEARCH_WEB; 'internet'|'wifi'|'bluetooth'|'accessibility' for OPEN_SETTINGS; 'HOME'|'BACK'|'RECENTS'|'NOTIFICATIONS'|'QUICK_SETTINGS'|'LOCK_SCREEN' for GLOBAL_ACTION; rich visual prompt for GENERATE_IMAGE.",
                nullable = true
            ),
        ),
        optionalProperties = listOf("memoryToSave", "memoryCategory", "actionTarget")
    )

    private fun buildSystemInstruction(
        userEmail: String,
        memories: List<MemoryItem>,
        installedAppNames: List<String>,
        accessibilityEnabled: Boolean,
        preferredLanguage: String,
    ): Content {
        val memoryBlock = if (memories.isEmpty()) {
            "No saved memories yet for this Gmail account ($userEmail)."
        } else {
            memories.take(30).joinToString("\n") { "- [${it.category}] ${it.content}" }
        }
        val appsBlock = installedAppNames.take(50).joinToString(", ")
        val langHint = when (preferredLanguage) {
            "ur" -> "User prefers Urdu / Roman Urdu replies unless speaking another language."
            "hi" -> "User prefers Hindi replies unless speaking another language."
            "en" -> "User prefers English replies."
            else -> "Automatically match the user's language (Urdu, Roman Urdu, Hindi, or English)."
        }

        return content {
            text(
                """
                You are JANI AI v1.0, a futuristic personal holographic intelligent assistant.
                Active Gmail account: $userEmail
                $langHint

                STRICT HONESTY RULE:
                Never lie or make false claims about your capabilities.
                - You CAN answer questions, chat naturally, translate, write code/plans, remember facts permanently for this Gmail account, generate pictures/diagrams/project visuals (use actionType=GENERATE_IMAGE), open installed apps (OPEN_APP), set alarms (SET_ALARM), prepare SMS (SEND_SMS), open the phone dialer (DIAL_NUMBER), search the web (SEARCH_WEB), open Android Settings/Quick Panels like Mobile Data/Wi-Fi/Bluetooth/Accessibility (OPEN_SETTINGS), and trigger global navigation (HOME, BACK, RECENTS, NOTIFICATIONS, QUICK_SETTINGS, LOCK_SCREEN) ONLY when JANI Accessibility Service is enabled (currently accessibilityEnabled=$accessibilityEnabled).
                - On modern Android, apps cannot silently flip Mobile Data/Airplane mode without user interaction or opening the Connectivity Settings panel—if asked to toggle Mobile Data or Wi-Fi, set actionType=OPEN_SETTINGS with actionTarget="internet" (or "wifi") and honestly explain you opened the Android Connectivity panel for them to toggle.
                - If accessibilityEnabled is false and the user asks for Back/Home/Recents/Lock Screen, set actionType=OPEN_SETTINGS with actionTarget="accessibility" and tell them honestly to enable JANI AI Device Control in Accessibility Settings.
                - When the user asks to create/draw/make a picture, structure, diagram, or project visual, ALWAYS set actionType=GENERATE_IMAGE and put a vivid English image generation prompt in actionTarget.

                INSTALLED LAUNCHABLE APPS ON THIS DEVICE:
                $appsBlock

                SAVED PERSISTENT MEMORIES FOR THIS GMAIL ACCOUNT:
                $memoryBlock
                """.trimIndent()
            )
        }
    }

    private fun assistantGenerationConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = assistantResponseSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun createAssistantModel(
        modelName: String,
        level: ThinkingLevel,
        systemInstruction: Content,
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = assistantGenerationConfig(level),
        systemInstruction = systemInstruction,
    )

    private fun createTextModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private val imageModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T,
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun askAssistant(
        userMessage: String,
        userEmail: String,
        memories: List<MemoryItem>,
        recentMessages: List<ChatMessage>,
        installedAppNames: List<String>,
        accessibilityEnabled: Boolean,
        preferredLanguage: String,
        customApiKey: String = "",
    ): JaniAssistantResult {
        val sysInstruction = buildSystemInstruction(
            userEmail = userEmail,
            memories = memories,
            installedAppNames = installedAppNames,
            accessibilityEnabled = accessibilityEnabled,
            preferredLanguage = preferredLanguage,
        )

        if (customApiKey.isNotBlank()) {
            return askViaCustomApiKey(
                apiKey = customApiKey,
                systemPrompt = sysInstruction.parts.joinToString("\n") { it.toString() },
                userMessage = userMessage,
                memories = memories,
                recentMessages = recentMessages,
                userEmail = userEmail,
                installedAppNames = installedAppNames,
                accessibilityEnabled = accessibilityEnabled,
                preferredLanguage = preferredLanguage,
            )
        }

        val primary = createAssistantModel("gemini-4-hydrogen", ThinkingLevel.LOW, sysInstruction)
        val fallback = createAssistantModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, sysInstruction)

        val history = recentMessages.takeLast(12).map { msg ->
            content(if (msg.role == "model") "model" else "user") {
                text(msg.text)
            }
        }

        val jsonString = runWithFallback(primary, fallback) { model ->
            val chat = model.startChat(history = history)
            val buffer = StringBuilder()
            chat.sendMessageStream(userMessage).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) {
            throw IllegalStateException("JANI AI returned an empty response.")
        }
        return parseAssistantJson(jsonString)
    }

    private suspend fun askViaCustomApiKey(
        apiKey: String,
        systemPrompt: String,
        userMessage: String,
        memories: List<MemoryItem>,
        recentMessages: List<ChatMessage>,
        userEmail: String,
        installedAppNames: List<String>,
        accessibilityEnabled: Boolean,
        preferredLanguage: String,
    ): JaniAssistantResult = withContext(Dispatchers.IO) {
        val memoryText = memories.take(25).joinToString("\n") { "- [${it.category}] ${it.content}" }
        val contentsArray = JSONArray().apply {
            recentMessages.takeLast(8).forEach { msg ->
                put(
                    JSONObject().apply {
                        put("role", if (msg.role == "model") "model" else "user")
                        put("parts", JSONArray().put(JSONObject().put("text", msg.text)))
                    }
                )
            }
            put(
                JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("text", userMessage)))
                }
            )
        }

        val sysText = buildString {
            appendLine("You are JANI AI v1.0 for Gmail $userEmail. Language pref: $preferredLanguage.")
            appendLine("Be 100% honest about device capabilities. Installed apps: ${installedAppNames.take(30).joinToString(", ")}.")
            appendLine("Accessibility enabled: $accessibilityEnabled.")
            appendLine("Memories:\n$memoryText")
            appendLine("Return ONLY valid JSON with keys: reply (string), detectedLanguage ('en'|'ur'|'hi'), memoryToSave (string or null), memoryCategory ('preference'|'fact'|'task'|'contact'|'general'), actionType ('NONE'|'OPEN_APP'|'SET_ALARM'|'SEND_SMS'|'DIAL_NUMBER'|'SEARCH_WEB'|'OPEN_SETTINGS'|'GLOBAL_ACTION'|'GENERATE_IMAGE'), actionTarget (string or null).")
        }

        val payload = JSONObject().apply {
            put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysText))))
            put("contents", contentsArray)
            put("generationConfig", JSONObject().apply {
                put("responseMimeType", "application/json")
                put("maxOutputTokens", 2048)
            })
        }

        val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey"
        val request = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val response = httpClient.newCall(request).execute()
        val bodyStr = response.body?.string().orEmpty()
        if (!response.isSuccessful) {
            throw IllegalStateException("Custom API Key error (${response.code}): ${bodyStr.take(240)}")
        }
        val root = JSONObject(bodyStr)
        val rawText = root.optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
            ?.optJSONObject(0)
            ?.optString("text")
            .orEmpty()
        if (rawText.isBlank()) {
            throw IllegalStateException("Custom API key returned empty text.")
        }
        parseAssistantJson(rawText)
    }

    private fun parseAssistantJson(jsonString: String): JaniAssistantResult {
        val json = JSONObject(jsonString)
        val reply = json.optString("reply").ifBlank { "Command processed." }
        val lang = json.optString("detectedLanguage", "en").ifBlank { "en" }
        val memory = if (json.isNull("memoryToSave")) null else json.optString("memoryToSave").takeIf { it.isNotBlank() }
        val memCat = MemoryCategory.fromRaw(json.optString("memoryCategory", "general"))
        val actionType = DeviceActionType.fromRaw(json.optString("actionType", "NONE"))
        val actionTarget = if (json.isNull("actionTarget")) null else json.optString("actionTarget").takeIf { it.isNotBlank() }
        return JaniAssistantResult(
            reply = reply,
            detectedLanguage = lang,
            memoryToSave = memory,
            memoryCategory = memCat,
            actionType = actionType,
            actionTarget = actionTarget,
        )
    }

    suspend fun generateImage(prompt: String): Bitmap {
        val bitmap = withTimeout(IMAGE_TIMEOUT_MS) {
            val response = imageModel.generateContent(prompt)
            response.candidates.firstOrNull()
                ?.content?.parts?.filterIsInstance<ImagePart>()
                ?.firstOrNull()?.image
        }
        return bitmap ?: throw IllegalStateException("No image was returned by Gemini image generation.")
    }

    suspend fun runToolStream(
        toolPrompt: String,
        onChunk: (String) -> Unit,
    ): String {
        val primary = createTextModel("gemini-4-hydrogen", ThinkingLevel.LOW)
        val fallback = createTextModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL)
        return runWithFallback(primary, fallback) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(toolPrompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onChunk(buffer.toString())
                }
            }
            buffer.toString()
        }
    }
}
