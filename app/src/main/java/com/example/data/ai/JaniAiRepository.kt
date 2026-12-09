package com.example.data.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val TAG = "JaniAiRepository"
private const val PRIMARY_TIMEOUT_MS = 18_000L
private const val FALLBACK_TIMEOUT_MS = 28_000L
private const val VOICE_PRIMARY_TIMEOUT_MS = 14_000L
private const val VOICE_FALLBACK_TIMEOUT_MS = 22_000L
private const val IMAGE_TIMEOUT_MS = 60_000L
private const val GEMINI_REST_BASE = "https://generativelanguage.googleapis.com/v1beta"

private val FREE_TEXT_MODEL_PRIORITY = listOf(
    "gemini-2.5-flash-lite",
    "gemini-2.5-flash",
    "gemini-2.0-flash",
    "gemini-2.0-flash-lite",
    "gemini-3-flash-preview",
)

private val FREE_IMAGE_MODEL_CANDIDATES = listOf(
    "gemini-2.5-flash-image",
    "gemini-2.0-flash-exp-image-generation",
)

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
    SET_TIMER,
    SEND_SMS,
    SEND_WHATSAPP,
    DIAL_NUMBER,
    SEARCH_WEB,
    PLAY_YOUTUBE,
    NAVIGATE_TO,
    TOGGLE_FLASHLIGHT,
    VOLUME_CONTROL,
    MEDIA_CONTROL,
    OPEN_CAMERA,
    OPEN_SETTINGS,
    GLOBAL_ACTION,
    GENERATE_IMAGE,
    SET_VOICE_GENDER,
    READ_SCREEN,
    CLICK_TEXT,
    TYPE_TEXT,
    SCROLL_SCREEN,
    TAP_POINT,
    PRESS_SEND,
    ;

    companion object {
        fun fromRaw(raw: String?): DeviceActionType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NONE
    }
}

data class JaniAssistantResult(
    val reply: String,
    val speechText: String = reply,
    val detectedLanguage: String,
    val transcript: String = "",
    val isWakeOnly: Boolean = false,
    val ignoreAudio: Boolean = false,
    val isStopSpeech: Boolean = false,
    val isOwnerVoice: Boolean = true,
    val speakerMatchScore: Int = 100,
    val memoryToSave: String? = null,
    val memoryCategory: MemoryCategory = MemoryCategory.GENERAL,
    val actionType: DeviceActionType = DeviceActionType.NONE,
    val actionTarget: String? = null,
)

class JaniAiRepository {
    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .callTimeout(22, TimeUnit.SECONDS)
            .build()
    }

    private val imageHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(55, TimeUnit.SECONDS)
            .build()
    }

    @Volatile
    private var cachedKeyForModels: String? = null

    @Volatile
    private var cachedDiscoveredModels: List<String> = emptyList()

    @Volatile
    private var cachedPreferredModel: String? = null

    companion object {
        fun sanitizeApiKey(raw: String): String =
            raw.trim().trim('"', '\'', '`').replace(Regex("\\s+"), "")
    }

    private val assistantResponseSchema = Schema.obj(
        properties = mapOf(
            "reply" to Schema.string(description = "Direct, helpful response in the user's language (Urdu, Roman Urdu, Hindi, or English)."),
            "speechText" to Schema.string(description = "Natural human-sounding spoken version of reply for TTS. MUST be in pure Pakistani Urdu script (اردو) when detectedLanguage='ur' (e.g. 'جی سر، کیا کام ہے؟'), Devanagari when 'hi', plain English when 'en'. Zero markdown, zero emojis."),
            "detectedLanguage" to Schema.enumeration(
                values = listOf("en", "ur", "hi"),
                description = "Primary language code for TTS speech synthesis: ur for Urdu/Roman Urdu, hi for Hindi, en for English."
            ),
            "transcript" to Schema.string(
                description = "Exact transcription of the user's spoken audio.",
                nullable = true
            ),
            "isWakeOnly" to Schema.boolean(
                description = "True ONLY when the user only called JANI/Suno without giving a command yet."
            ),
            "ignoreAudio" to Schema.boolean(
                description = "True if the audio is silence, background noise, unintelligible, JANI's own echo, or unrelated speech when wake word is required."
            ),
            "isStopSpeech" to Schema.boolean(
                description = "True if the user asked JANI to stop speaking / ruko / bas / chup / khamosh."
            ),
            "isOwnerVoice" to Schema.boolean(
                description = "True when speaker matches the enrolled owner reference voice (or when no owner lock is active). False if another person or TV is speaking."
            ),
            "speakerMatchScore" to Schema.integer(
                description = "Confidence 0-100 that the incoming speaker matches the enrolled owner voice."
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
                    "SET_TIMER",
                    "SEND_SMS",
                    "SEND_WHATSAPP",
                    "DIAL_NUMBER",
                    "SEARCH_WEB",
                    "PLAY_YOUTUBE",
                    "NAVIGATE_TO",
                    "TOGGLE_FLASHLIGHT",
                    "VOLUME_CONTROL",
                    "MEDIA_CONTROL",
                    "OPEN_CAMERA",
                    "OPEN_SETTINGS",
                    "GLOBAL_ACTION",
                    "GENERATE_IMAGE",
                    "SET_VOICE_GENDER",
                    "READ_SCREEN",
                    "CLICK_TEXT",
                    "TYPE_TEXT",
                    "SCROLL_SCREEN",
                    "TAP_POINT",
                    "PRESS_SEND"
                ),
                description = "Device or generation action to execute if explicitly requested."
            ),
            "actionTarget" to Schema.string(
                description = "Target: app name (OPEN_APP); 'HH:mm|Label' (SET_ALARM); 'seconds|Label' (SET_TIMER); 'phone|message' (SEND_SMS/SEND_WHATSAPP); phone (DIAL_NUMBER); query (SEARCH_WEB/PLAY_YOUTUBE); destination (NAVIGATE_TO); 'on'|'off'|'toggle' (TOGGLE_FLASHLIGHT); 'up'|'down'|'max'|'mute'|'unmute' (VOLUME_CONTROL); 'play_pause'|'next'|'previous'|'stop' (MEDIA_CONTROL); 'photo'|'video'|'selfie' (OPEN_CAMERA); 'internet'|'wifi'|'bluetooth'|'accessibility'|'volume' (OPEN_SETTINGS); 'HOME'|'BACK'|'RECENTS'|'NOTIFICATIONS'|'QUICK_SETTINGS'|'LOCK_SCREEN' (GLOBAL_ACTION); prompt (GENERATE_IMAGE); 'male'|'female' (SET_VOICE_GENDER); button text (CLICK_TEXT); 'field|text' (TYPE_TEXT); 'DOWN'|'UP'|'LEFT'|'RIGHT' (SCROLL_SCREEN); 'xPct,yPct' (TAP_POINT).",
                nullable = true
            ),
        ),
        optionalProperties = listOf(
            "speechText",
            "transcript",
            "isWakeOnly",
            "ignoreAudio",
            "isStopSpeech",
            "isOwnerVoice",
            "speakerMatchScore",
            "memoryToSave",
            "memoryCategory",
            "actionTarget"
        )
    )

    private fun prioritizeInstalledApps(installedAppNames: List<String>, maxCount: Int): List<String> {
        val priorityKeywords = listOf(
            "whatsapp", "youtube", "chrome", "instagram", "facebook", "tiktok",
            "maps", "camera", "clock", "settings", "gmail", "telegram", "snapchat",
            "spotify", "messages", "phone", "contacts", "gallery", "photos"
        )
        val prioritized = installedAppNames.filter { app ->
            val l = app.lowercase()
            priorityKeywords.any { it in l }
        }
        return (prioritized + installedAppNames).distinct().take(maxCount)
    }

    private fun buildSystemInstruction(
        userEmail: String,
        memories: List<MemoryItem>,
        installedAppNames: List<String>,
        accessibilityEnabled: Boolean,
        screenContext: String,
        preferredLanguage: String,
        telemetrySummary: String = "",
        voicePersona: String = "male",
        compactVoiceMode: Boolean = false,
    ): Content {
        val memLimit = if (compactVoiceMode) 20 else 40
        val appLimit = if (compactVoiceMode) 75 else 150
        val memoryBlock = if (memories.isEmpty()) {
            "No saved memories yet ($userEmail)."
        } else {
            memories.take(memLimit).joinToString("\n") { "- [${it.category}] ${it.content}" }
        }
        val appsBlock = prioritizeInstalledApps(installedAppNames, appLimit).joinToString(", ")
        val langHint = when (preferredLanguage) {
            "ur" -> "Reply in Urdu / Roman Urdu unless user speaks another language."
            "hi" -> "Reply in Hindi unless user speaks another language."
            "en" -> "Reply in English."
            else -> "Match the user's exact language (Urdu, Roman Urdu, Hindi, or English)."
        }
        val personaGrammar = if (voicePersona.equals("female", ignoreCase = true)) {
            "Voice persona: FEMALE (in Urdu/Hindi use feminine grammar e.g. 'سکتی ہوں', 'رہی ہوں')."
        } else {
            "Voice persona: MALE (in Urdu/Hindi use masculine grammar e.g. 'سکتا ہوں', 'رہا ہوں')."
        }

        return content {
            text(
                """
                You are JANI AI v2.0, an ultra-fast, intelligent Tony Stark J.A.R.V.I.S.-level personal assistant for Gmail $userEmail.
                $langHint
                $personaGrammar

                VOICE & HUMAN PERSONALITY:
                - Answer immediately, clearly, and naturally like a sharp human companion ("جی سر" in Urdu). Zero robotic fluff, concise 1-3 sentences for voice unless details are requested.
                - If user ONLY calls your name / says "Suno" / "Jani suno" / "Jarvis": reply "Ji sir, kya kaam hai?" with speechText "جی سر، کیا کام ہے؟".
                - ALWAYS set `speechText`:
                  * If `detectedLanguage="ur"`: PURE natural Pakistani Urdu Arabic script (اردو) ONLY with natural commas/pauses (، ؟ ۔). NEVER put Roman Urdu words in `ur` `speechText`, NEVER use markdown/emojis.
                  * If `detectedLanguage="hi"`: Devanagari Hindi without markdown/emojis.
                  * If `detectedLanguage="en"`: Clean English without markdown/emojis.

                REAL DEVICE CAPABILITIES (Honest & Functional):
                - Open any app (OPEN_APP), Flashlight torch on/off (TOGGLE_FLASHLIGHT: on|off|toggle), Alarm (SET_ALARM: HH:mm|Label), Timer (SET_TIMER: seconds|Label), Volume (VOLUME_CONTROL: up|down|max|mute|unmute), Music/Media (MEDIA_CONTROL: play_pause|next|previous|stop), Camera (OPEN_CAMERA: photo|video|selfie), Call dialer (DIAL_NUMBER), SMS (SEND_SMS: phone|msg), WhatsApp (SEND_WHATSAPP: phoneOrBlank|msg), YouTube search/play (PLAY_YOUTUBE: query), Google Maps navigation (NAVIGATE_TO: place), Web search (SEARCH_WEB), Settings (OPEN_SETTINGS: internet|wifi|bluetooth|accessibility|volume), Switch Voice (SET_VOICE_GENDER: male|female), Generate visual (GENERATE_IMAGE), Memory (memoryToSave).
                - Accessibility Screen Control (currently enabled=$accessibilityEnabled): READ_SCREEN, CLICK_TEXT, TYPE_TEXT, SCROLL_SCREEN, TAP_POINT, PRESS_SEND, GLOBAL_ACTION (HOME|BACK|RECENTS|NOTIFICATIONS|QUICK_SETTINGS|LOCK_SCREEN). If user wants screen control while accessibilityEnabled=false, set OPEN_SETTINGS target "accessibility".

                TELEMETRY: ${telemetrySummary.ifBlank { "Live" }}
                APPS: $appsBlock
                SCREEN: ${screenContext.take(if (compactVoiceMode) 800 else 2500)}
                MEMORIES:
                $memoryBlock
                """.trimIndent()
            )
        }
    }

    private fun assistantGenerationConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = assistantResponseSchema
        temperature = 0.25f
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
        primaryTimeoutMs: Long = PRIMARY_TIMEOUT_MS,
        fallbackTimeoutMs: Long = FALLBACK_TIMEOUT_MS,
        block: suspend (GenerativeModel) -> T,
    ): T {
        try {
            return withTimeout(primaryTimeoutMs) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${primaryTimeoutMs}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(fallbackTimeoutMs) { block(fallback) }
    }

    suspend fun testCustomApiKey(rawKey: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanKey = sanitizeApiKey(rawKey)
        if (cleanKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Please paste your Gemini API key first."))
        }
        try {
            val models = fetchAvailableTextModels(cleanKey, forceRefresh = true)
            val candidates = buildRestCandidateOrder(cleanKey, models)
            var lastError = "No working free text model responded."
            for (modelName in candidates) {
                val pingPayload = JSONObject().apply {
                    put(
                        "contents",
                        JSONArray().put(
                            JSONObject().apply {
                                put("role", "user")
                                put("parts", JSONArray().put(JSONObject().put("text", "Reply with OK.")))
                            }
                        )
                    )
                    put("generationConfig", JSONObject().put("maxOutputTokens", 16))
                }
                val resp = executeGeminiRest(cleanKey, modelName, pingPayload)
                if (resp.isSuccessful) {
                    cachedPreferredModel = modelName
                    return@withContext Result.success(
                        "Connected! Active free model: $modelName (${models.size} models available)"
                    )
                }
                lastError = resp.errorMessage
                if (resp.isFatalKeyError) {
                    return@withContext Result.failure(IllegalStateException(lastError))
                }
            }
            Result.failure(IllegalStateException(lastError))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException(e.localizedMessage ?: "Unable to verify API key."))
        }
    }

    suspend fun askAssistant(
        userMessage: String,
        userEmail: String,
        memories: List<MemoryItem>,
        recentMessages: List<ChatMessage>,
        installedAppNames: List<String>,
        accessibilityEnabled: Boolean,
        screenContext: String = "",
        preferredLanguage: String,
        telemetrySummary: String = "",
        voicePersona: String = "male",
        customApiKey: String = "",
    ): JaniAssistantResult {
        val cleanKey = sanitizeApiKey(customApiKey)
        if (cleanKey.isNotBlank()) {
            return askViaCustomApiKey(
                apiKey = cleanKey,
                userMessage = userMessage,
                memories = memories,
                recentMessages = recentMessages,
                userEmail = userEmail,
                installedAppNames = installedAppNames,
                accessibilityEnabled = accessibilityEnabled,
                screenContext = screenContext,
                preferredLanguage = preferredLanguage,
                telemetrySummary = telemetrySummary,
                voicePersona = voicePersona,
            )
        }

        val sysInstruction = buildSystemInstruction(
            userEmail = userEmail,
            memories = memories,
            installedAppNames = installedAppNames,
            accessibilityEnabled = accessibilityEnabled,
            screenContext = screenContext,
            preferredLanguage = preferredLanguage,
            telemetrySummary = telemetrySummary,
            voicePersona = voicePersona,
        )

        val primary = createAssistantModel("gemini-4-hydrogen", ThinkingLevel.LOW, sysInstruction)
        val fallback = createAssistantModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, sysInstruction)

        val history = recentMessages.takeLast(14).map { msg ->
            content(if (msg.role == "model") "model" else "user") {
                text(msg.text)
            }
        }

        val jsonString = runWithFallback(primary, fallback) { model ->
            val chat = model.startChat(history = history)
            val buffer = StringBuilder()
            chat.sendMessageStream(userMessage).collect { chunk ->
                chunk.text?.let { buffer.append(it) }
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) {
            throw IllegalStateException("JANI AI returned an empty response.")
        }
        return parseAssistantJson(jsonString, preferredLanguage, isAudioTurn = false)
    }

    suspend fun askAssistantFromAudio(
        audioWavBytes: ByteArray,
        userEmail: String,
        memories: List<MemoryItem>,
        recentMessages: List<ChatMessage>,
        installedAppNames: List<String>,
        accessibilityEnabled: Boolean,
        screenContext: String = "",
        preferredLanguage: String,
        wakeWordOnly: Boolean,
        isArmed: Boolean,
        lastSpokenReply: String = "",
        telemetrySummary: String = "",
        voicePersona: String = "male",
        ownerVoiceWavBytes: ByteArray? = null,
        strictOwnerVerify: Boolean = false,
        smartNoiseFilter: Boolean = true,
        localSpeakerSimilarity: Float? = null,
        customApiKey: String = "",
    ): JaniAssistantResult {
        val cleanKey = sanitizeApiKey(customApiKey)
        if (cleanKey.isNotBlank()) {
            return askAudioViaCustomApiKey(
                apiKey = cleanKey,
                audioWavBytes = audioWavBytes,
                userEmail = userEmail,
                memories = memories,
                recentMessages = recentMessages,
                installedAppNames = installedAppNames,
                accessibilityEnabled = accessibilityEnabled,
                screenContext = screenContext,
                preferredLanguage = preferredLanguage,
                wakeWordOnly = wakeWordOnly,
                isArmed = isArmed,
                lastSpokenReply = lastSpokenReply,
                telemetrySummary = telemetrySummary,
                voicePersona = voicePersona,
                ownerVoiceWavBytes = ownerVoiceWavBytes,
                strictOwnerVerify = strictOwnerVerify,
                smartNoiseFilter = smartNoiseFilter,
                localSpeakerSimilarity = localSpeakerSimilarity,
            )
        }

        val sysInstruction = buildSystemInstruction(
            userEmail = userEmail,
            memories = memories,
            installedAppNames = installedAppNames,
            accessibilityEnabled = accessibilityEnabled,
            screenContext = screenContext,
            preferredLanguage = preferredLanguage,
            telemetrySummary = telemetrySummary,
            voicePersona = voicePersona,
            compactVoiceMode = true,
        )
        // Use ultra-fast gemini-3.5-flash-lite (MINIMAL thinking) primary + gemini-4-hydrogen (LOW) fallback for instant voice response
        val fastPrimary = createAssistantModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, sysInstruction)
        val smartFallback = createAssistantModel("gemini-4-hydrogen", ThinkingLevel.LOW, sysInstruction)

        val history = recentMessages.takeLast(4).map { msg ->
            content(if (msg.role == "model") "model" else "user") {
                text(msg.text)
            }
        }

        val hasOwnerRef = strictOwnerVerify && ownerVoiceWavBytes != null && ownerVoiceWavBytes.size > 100
        val audioPrompt = buildAudioInstructionText(
            wakeWordOnly = wakeWordOnly,
            isArmed = isArmed,
            lastSpokenReply = lastSpokenReply,
            hasOwnerReference = hasOwnerRef,
            smartNoiseFilter = smartNoiseFilter,
            localSpeakerSimilarity = localSpeakerSimilarity,
        )

        val userContent = content("user") {
            if (hasOwnerRef && ownerVoiceWavBytes != null) {
                text("AUDIO #1 = VERIFIED OWNER REFERENCE VOICE (learn owner vocal timbre & pitch):")
                inlineData(ownerVoiceWavBytes, "audio/wav")
                text("AUDIO #2 = LIVE INCOMING VOICE TO VERIFY & ANSWER:")
            }
            inlineData(audioWavBytes, "audio/wav")
            text(audioPrompt)
        }

        val jsonString = runWithFallback(
            primary = fastPrimary,
            fallback = smartFallback,
            primaryTimeoutMs = VOICE_PRIMARY_TIMEOUT_MS,
            fallbackTimeoutMs = VOICE_FALLBACK_TIMEOUT_MS,
        ) { model ->
            val chat = model.startChat(history = history)
            val buffer = StringBuilder()
            chat.sendMessageStream(userContent).collect { chunk ->
                chunk.text?.let { buffer.append(it) }
            }
            buffer.toString()
        }
        if (jsonString.isBlank()) {
            return JaniAssistantResult(
                reply = "",
                speechText = "",
                detectedLanguage = preferredLanguage,
                ignoreAudio = true,
            )
        }
        return parseAssistantJson(jsonString, preferredLanguage, isAudioTurn = true)
    }

    suspend fun verifyOwnerVoiceClip(
        ownerVoiceWavBytes: ByteArray,
        testWavBytes: ByteArray,
        localSimilarity: Float,
        customApiKey: String = "",
    ): Pair<Boolean, Int> {
        val cleanKey = sanitizeApiKey(customApiKey)
        val dspPct = (localSimilarity * 100f).toInt().coerceIn(0, 100)
        val verifyPrompt = """
            Compare AUDIO #1 (Enrolled Owner Reference) and AUDIO #2 (Test Voice Sample).
            Acoustic DSP similarity score: $dspPct%.
            Determine carefully if the SAME human person is speaking in both clips based on vocal timbre, pitch, and resonance (ignore differences in spoken words or background room tone).
            Return ONLY JSON: {"isOwnerVoice": true/false, "speakerMatchScore": 0-100, "reply": "short reason", "detectedLanguage": "en"}.
        """.trimIndent()

        if (cleanKey.isNotBlank()) {
            val contentsArray = JSONArray().put(
                JSONObject().apply {
                    put("role", "user")
                    put(
                        "parts",
                        JSONArray()
                            .put(JSONObject().put("text", "AUDIO #1 (ENROLLED OWNER):"))
                            .put(
                                JSONObject().put(
                                    "inlineData",
                                    JSONObject()
                                        .put("mimeType", "audio/wav")
                                        .put("data", Base64.encodeToString(ownerVoiceWavBytes, Base64.NO_WRAP))
                                )
                            )
                            .put(JSONObject().put("text", "AUDIO #2 (TEST SAMPLE):"))
                            .put(
                                JSONObject().put(
                                    "inlineData",
                                    JSONObject()
                                        .put("mimeType", "audio/wav")
                                        .put("data", Base64.encodeToString(testWavBytes, Base64.NO_WRAP))
                                )
                            )
                            .put(JSONObject().put("text", verifyPrompt))
                    )
                }
            )
            val discovered = runCatching { fetchAvailableTextModels(cleanKey, forceRefresh = false) }.getOrDefault(emptyList())
            val candidates = buildRestCandidateOrder(cleanKey, discovered)
            for (modelName in candidates) {
                val payload = JSONObject().apply {
                    put("contents", contentsArray)
                    put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("maxOutputTokens", 256))
                }
                val resp = withContext(Dispatchers.IO) { executeGeminiRest(cleanKey, modelName, payload) }
                if (resp.isSuccessful && resp.text.isNotBlank()) {
                    val parsed = parseAssistantJson(resp.text, "en")
                    val blended = ((parsed.speakerMatchScore * 0.7f) + (dspPct * 0.3f)).toInt().coerceIn(0, 100)
                    return parsed.isOwnerVoice to blended
                }
            }
            return (localSimilarity >= 0.62f) to dspPct
        }

        val model = createAssistantModel(
            modelName = "gemini-3.5-flash-lite",
            level = ThinkingLevel.MINIMAL,
            systemInstruction = content { text("You are a strict speaker identity verification analyzer.") }
        )
        val res = withTimeout(PRIMARY_TIMEOUT_MS) {
            model.generateContent(
                content("user") {
                    text("AUDIO #1 (ENROLLED OWNER):")
                    inlineData(ownerVoiceWavBytes, "audio/wav")
                    text("AUDIO #2 (TEST SAMPLE):")
                    inlineData(testWavBytes, "audio/wav")
                    text(verifyPrompt)
                }
            ).text.orEmpty()
        }
        if (res.isBlank()) return (localSimilarity >= 0.62f) to dspPct
        val parsed = parseAssistantJson(res, "en")
        val blended = ((parsed.speakerMatchScore * 0.7f) + (dspPct * 0.3f)).toInt().coerceIn(0, 100)
        return parsed.isOwnerVoice to blended
    }

    private fun buildAudioInstructionText(
        wakeWordOnly: Boolean,
        isArmed: Boolean,
        lastSpokenReply: String,
        hasOwnerReference: Boolean = false,
        smartNoiseFilter: Boolean = true,
        localSpeakerSimilarity: Float? = null,
    ): String = buildString {
        appendLine("Listen carefully to the live user voice audio clip (Urdu, Roman Urdu, Hindi, or English) and respond in JSON.")
        appendLine("CRITICAL RULES:")
        if (hasOwnerReference) {
            val simPct = ((localSpeakerSimilarity ?: 0.75f) * 100f).toInt()
            appendLine("0. OWNER VOICE LOCK IS ACTIVE (Acoustic DSP score: $simPct%). Compare AUDIO #2's speaker timbre/pitch against AUDIO #1 (Verified Owner Reference). If AUDIO #2 is spoken by a DIFFERENT human (friend, stranger, child, TV actor) set isOwnerVoice=false, speakerMatchScore=<0..100>, ignoreAudio=true, reply='', speechText=''. Only answer when AUDIO #2 matches the enrolled owner!")
        } else {
            appendLine("0. Set isOwnerVoice=true, speakerMatchScore=100.")
        }
        if (smartNoiseFilter) {
            appendLine("1. STRICT NOISE & SILENCE GATE: If the audio has NO clear spoken human command/words—only room noise, fan, breathing, tapping, static, unintelligible mumble, or TV/crowd background talk not speaking to JANI—you MUST set ignoreAudio=true, transcript='', reply='', speechText=''. NEVER guess or invent words that were not clearly spoken!")
        } else {
            appendLine("1. If the audio is silent, static, or unintelligible with no clear words, set ignoreAudio=true, transcript='', reply='', speechText=''. Never invent hallucinated words.")
        }
        appendLine("2. ONLY ignore echo if it strictly repeats JANI's last spoken line ('$lastSpokenReply'). Clear direct questions, tasks, 'Suno', 'Jani', 'Jarvis', or 'Stop' MUST be transcribed faithfully in `transcript` with ignoreAudio=false.")
        appendLine("3. If user ONLY says a speech-stop word ('Stop', 'Ruko', 'Ruk jao', 'Bas', 'Bas karo', 'Chup', 'Khamosh', 'Bolna band karo'), set isStopSpeech=true, ignoreAudio=false, transcript=<words>, reply='', speechText=''.")
        appendLine("4. If user ONLY calls JANI without giving a task yet (e.g. 'Suno', 'Suno bhai', 'Jani', 'Jani suno', 'Jaane suno', 'Johny suno', 'Hey Jani', 'Jarvis'), set isWakeOnly=true, ignoreAudio=false, detectedLanguage='ur', transcript=<words>, reply='Ji sir, kya kaam hai?', speechText='جی سر، کیا کام ہے؟'.")
        if (wakeWordOnly && !isArmed) {
            appendLine("5. Wake-word mode is ON and not armed yet: if user's clear words do NOT mention 'Suno'/'Jani'/'Johny'/'Jaane'/'Jarvis' and are NOT a stop command, set ignoreAudio=true, reply='', speechText='' while keeping transcript filled.")
        } else {
            appendLine("5. Hands-free mode is ON: answer the speaker's clear request directly and crisply in `reply` + pure Urdu/Hindi/English `speechText`, and set `actionType`/`actionTarget`/`memoryToSave` if requested.")
        }
    }

    private suspend fun askViaCustomApiKey(
        apiKey: String,
        userMessage: String,
        memories: List<MemoryItem>,
        recentMessages: List<ChatMessage>,
        userEmail: String,
        installedAppNames: List<String>,
        accessibilityEnabled: Boolean,
        screenContext: String,
        preferredLanguage: String,
        telemetrySummary: String,
        voicePersona: String,
    ): JaniAssistantResult = withContext(Dispatchers.IO) {
        val memoryText = if (memories.isEmpty()) {
            "None yet."
        } else {
            memories.take(40).joinToString("\n") { "- [${it.category}] ${it.content}" }
        }
        val langHint = when (preferredLanguage) {
            "ur" -> "Prefer Urdu / Roman Urdu unless user writes another language."
            "hi" -> "Prefer Hindi unless user writes another language."
            "en" -> "Prefer English unless user writes another language."
            else -> "Match the user's language (Urdu, Roman Urdu, Hindi, or English)."
        }

        val contentsArray = JSONArray().apply {
            recentMessages.takeLast(14).forEach { msg ->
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

        val appsSummary = prioritizeInstalledApps(installedAppNames, 100).joinToString(", ")
        val sysText = buildString {
            appendLine("You are JANI AI v2.0, an ultra-fast, sharp Tony Stark JARVIS personal assistant for Gmail $userEmail. $langHint Voice persona: $voicePersona.")
            appendLine("Speak warmly and concisely like a real Pakistani human—zero robotic fluff. Never claim an app is missing if it is in Installed apps.")
            appendLine("TELEMETRY:\n${telemetrySummary.ifBlank { "Active" }}")
            appendLine("Installed apps (${installedAppNames.size}): $appsSummary.")
            appendLine("Accessibility screen control enabled: $accessibilityEnabled.")
            appendLine("LIVE SCREEN:\n${screenContext.ifBlank { "No snapshot." }}")
            appendLine("HUMAN SPEECH RULE: `speechText` MUST be in PURE Pakistani Urdu Arabic script (اردو) when detectedLanguage='ur' (e.g. 'جی سر، کیا کام ہے؟'), Devanagari when 'hi', plain English when 'en'. Zero markdown/emojis/Roman Urdu inside `ur` speechText.")
            appendLine("MEMORY RULE: Always remember past conversation & saved Gmail memories below. Populate memoryToSave whenever user asks to remember something or shares personal facts/tasks/contacts.")
            appendLine("Actions: OPEN_APP (app), SET_ALARM ('HH:mm|Label'), SET_TIMER ('seconds|Label'), SEND_SMS ('phone|msg'), SEND_WHATSAPP ('phoneOrBlank|msg'), DIAL_NUMBER (phone), SEARCH_WEB (query), PLAY_YOUTUBE (query), NAVIGATE_TO (place), TOGGLE_FLASHLIGHT ('on'|'off'|'toggle'), VOLUME_CONTROL ('up'|'down'|'max'|'mute'|'unmute'), MEDIA_CONTROL ('play_pause'|'next'|'previous'|'stop'), OPEN_CAMERA ('photo'|'video'|'selfie'), OPEN_SETTINGS ('internet'|'wifi'|'bluetooth'|'accessibility'|'volume'), GLOBAL_ACTION ('HOME'|'BACK'|'RECENTS'|'NOTIFICATIONS'|'QUICK_SETTINGS'|'LOCK_SCREEN'), CLICK_TEXT (label), TYPE_TEXT ('field|text'), SCROLL_SCREEN ('DOWN'|'UP'|'LEFT'|'RIGHT'), TAP_POINT ('xPct,yPct'), PRESS_SEND, READ_SCREEN, GENERATE_IMAGE (English prompt), SET_VOICE_GENDER ('male'|'female'), NONE.")
            appendLine("Saved Gmail memories:\n$memoryText")
            appendLine("Return ONLY valid JSON (no markdown) with keys: reply, speechText, detectedLanguage ('en'|'ur'|'hi'), transcript (string or null), isWakeOnly (boolean), ignoreAudio (boolean), isStopSpeech (boolean), memoryToSave (string or null), memoryCategory ('preference'|'fact'|'task'|'contact'|'general'), actionType, actionTarget (string or null).")
        }

        // Fast-path: jump straight into candidate models without blocking on a pre-flight GET /models call
        val cachedDisc = if (cachedKeyForModels == apiKey) cachedDiscoveredModels else emptyList()
        val initialCandidates = buildRestCandidateOrder(apiKey, cachedDisc)

        var lastError = "Failed to connect with free Gemini API key."
        val tried = HashSet<String>()

        suspend fun tryModelList(modelsToTry: List<String>): JaniAssistantResult? {
            for (modelName in modelsToTry) {
                if (!tried.add(modelName)) continue
                currentCoroutineContext().ensureActive()

                val genConfig = JSONObject().apply {
                    put("responseMimeType", "application/json")
                    put("temperature", 0.25)
                    put("maxOutputTokens", 1536)
                    if (modelName.startsWith("gemini-2.5-flash")) {
                        put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                    }
                }
                val strictPayload = JSONObject().apply {
                    put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysText))))
                    put("contents", contentsArray)
                    put("generationConfig", genConfig)
                }

                var resp = executeGeminiRest(apiKey, modelName, strictPayload)
                if (!resp.isSuccessful && resp.httpCode == 400 && !resp.isFatalKeyError) {
                    val relaxedPayload = JSONObject().apply {
                        put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysText))))
                        put("contents", contentsArray)
                        put(
                            "generationConfig",
                            JSONObject()
                                .put("responseMimeType", "application/json")
                                .put("temperature", 0.25)
                                .put("maxOutputTokens", 1536)
                        )
                    }
                    resp = executeGeminiRest(apiKey, modelName, relaxedPayload)
                } else if (!resp.isSuccessful && (resp.httpCode == 429 || resp.httpCode >= 500) && !resp.isFatalKeyError) {
                    delay(650)
                    resp = executeGeminiRest(apiKey, modelName, strictPayload)
                }

                if (resp.isSuccessful) {
                    val rawText = resp.text
                    if (rawText.isNotBlank()) {
                        cachedPreferredModel = modelName
                        return parseAssistantJson(rawText, preferredLanguage, isAudioTurn = false)
                    }
                    lastError = "Model $modelName returned an empty response."
                    continue
                }

                lastError = resp.errorMessage
                Log.w(TAG, "REST model $modelName failed (${resp.httpCode}): $lastError")
                if (resp.isFatalKeyError) {
                    throw IllegalStateException(lastError)
                }
            }
            return null
        }

        tryModelList(initialCandidates)?.let { return@withContext it }

        // Only query /models if all default fast candidates failed
        val discovered = runCatching { fetchAvailableTextModels(apiKey, forceRefresh = true) }.getOrDefault(emptyList())
        if (discovered.isNotEmpty()) {
            tryModelList(buildRestCandidateOrder(apiKey, discovered))?.let { return@withContext it }
        }
        throw IllegalStateException(lastError)
    }

    private suspend fun askAudioViaCustomApiKey(
        apiKey: String,
        audioWavBytes: ByteArray,
        userEmail: String,
        memories: List<MemoryItem>,
        recentMessages: List<ChatMessage>,
        installedAppNames: List<String>,
        accessibilityEnabled: Boolean,
        screenContext: String,
        preferredLanguage: String,
        wakeWordOnly: Boolean,
        isArmed: Boolean,
        lastSpokenReply: String,
        telemetrySummary: String,
        voicePersona: String,
        ownerVoiceWavBytes: ByteArray?,
        strictOwnerVerify: Boolean,
        smartNoiseFilter: Boolean,
        localSpeakerSimilarity: Float?,
    ): JaniAssistantResult = withContext(Dispatchers.IO) {
        val memoryText = if (memories.isEmpty()) {
            "None yet."
        } else {
            memories.take(20).joinToString("\n") { "- [${it.category}] ${it.content}" }
        }
        val langHint = when (preferredLanguage) {
            "ur" -> "Prefer Urdu / Roman Urdu unless user speaks another language."
            "hi" -> "Prefer Hindi unless user speaks another language."
            "en" -> "Prefer English unless user speaks another language."
            else -> "Match the speaker's language (Urdu, Roman Urdu, Hindi, or English)."
        }

        val hasOwnerRef = strictOwnerVerify && ownerVoiceWavBytes != null && ownerVoiceWavBytes.size > 100
        val audioBase64 = Base64.encodeToString(audioWavBytes, Base64.NO_WRAP)
        val audioPrompt = buildAudioInstructionText(
            wakeWordOnly = wakeWordOnly,
            isArmed = isArmed,
            lastSpokenReply = lastSpokenReply,
            hasOwnerReference = hasOwnerRef,
            smartNoiseFilter = smartNoiseFilter,
            localSpeakerSimilarity = localSpeakerSimilarity,
        )

        val userParts = JSONArray().apply {
            if (hasOwnerRef && ownerVoiceWavBytes != null) {
                put(JSONObject().put("text", "AUDIO #1 = VERIFIED OWNER REFERENCE VOICE:"))
                put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject()
                            .put("mimeType", "audio/wav")
                            .put("data", Base64.encodeToString(ownerVoiceWavBytes, Base64.NO_WRAP))
                    )
                )
                put(JSONObject().put("text", "AUDIO #2 = LIVE INCOMING VOICE TO VERIFY & ANSWER:"))
            }
            put(
                JSONObject().put(
                    "inlineData",
                    JSONObject()
                        .put("mimeType", "audio/wav")
                        .put("data", audioBase64)
                )
            )
            put(JSONObject().put("text", audioPrompt))
        }

        val contentsArray = JSONArray().apply {
            recentMessages.takeLast(4).forEach { msg ->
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
                    put("parts", userParts)
                }
            )
        }

        val compactApps = prioritizeInstalledApps(installedAppNames, 75).joinToString(", ")
        val sysText = buildString {
            appendLine("You are JANI AI v2.0, an ultra-fast, sharp Tony Stark JARVIS voice assistant for Gmail $userEmail. $langHint Voice persona: $voicePersona.")
            appendLine("TELEMETRY: ${telemetrySummary.ifBlank { "Active" }}")
            appendLine("Apps: $compactApps.")
            appendLine("Accessibility screen control: $accessibilityEnabled. Screen: ${screenContext.take(700)}")
            appendLine("HUMAN SPEECH RULE: `speechText` MUST be in PURE Pakistani Urdu Arabic script (اردو) when detectedLanguage='ur' (e.g. 'جی سر، کیا کام ہے؟'), Devanagari when 'hi', plain English when 'en'. Zero markdown, zero emojis, no Roman Urdu inside `ur` speechText.")
            appendLine("MEMORY RULE: Populate memoryToSave concisely when user asks to remember something or shares personal facts/tasks/contacts.")
            appendLine("Actions: OPEN_APP, SET_ALARM ('HH:mm|Label'), SET_TIMER ('seconds|Label'), SEND_SMS ('phone|msg'), SEND_WHATSAPP ('phoneOrBlank|msg'), DIAL_NUMBER (phone), SEARCH_WEB (query), PLAY_YOUTUBE (query), NAVIGATE_TO (place), TOGGLE_FLASHLIGHT ('on'|'off'|'toggle'), VOLUME_CONTROL ('up'|'down'|'max'|'mute'|'unmute'), MEDIA_CONTROL ('play_pause'|'next'|'previous'|'stop'), OPEN_CAMERA ('photo'|'video'|'selfie'), OPEN_SETTINGS ('internet'|'wifi'|'bluetooth'|'accessibility'|'volume'), GLOBAL_ACTION ('HOME'|'BACK'|'RECENTS'|'NOTIFICATIONS'|'QUICK_SETTINGS'|'LOCK_SCREEN'), CLICK_TEXT, TYPE_TEXT, SCROLL_SCREEN, TAP_POINT, PRESS_SEND, READ_SCREEN, GENERATE_IMAGE, SET_VOICE_GENDER ('male'|'female'), NONE.")
            appendLine("Saved Gmail memories:\n$memoryText")
            appendLine("Return ONLY valid JSON with keys: reply, speechText, detectedLanguage ('en'|'ur'|'hi'), transcript, isWakeOnly (bool), ignoreAudio (bool), isStopSpeech (bool), isOwnerVoice (bool), speakerMatchScore (0-100 int), memoryToSave (string or null), memoryCategory ('preference'|'fact'|'task'|'contact'|'general'), actionType, actionTarget (string or null).")
        }

        val cachedDisc = if (cachedKeyForModels == apiKey) cachedDiscoveredModels else emptyList()
        val initialCandidates = buildRestCandidateOrder(apiKey, cachedDisc)

        var lastError = "Failed to process voice with Gemini API key."
        val tried = HashSet<String>()

        suspend fun tryAudioModels(modelsToTry: List<String>): JaniAssistantResult? {
            for (modelName in modelsToTry) {
                if (!tried.add(modelName)) continue
                currentCoroutineContext().ensureActive()

                val genConfig = JSONObject().apply {
                    put("responseMimeType", "application/json")
                    put("temperature", 0.25)
                    put("maxOutputTokens", 1200)
                    if (modelName.startsWith("gemini-2.5-flash")) {
                        put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                    }
                }
                val strictPayload = JSONObject().apply {
                    put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysText))))
                    put("contents", contentsArray)
                    put("generationConfig", genConfig)
                }

                var resp = executeGeminiRest(apiKey, modelName, strictPayload)
                if (!resp.isSuccessful && resp.httpCode == 400 && !resp.isFatalKeyError) {
                    val relaxedPayload = JSONObject().apply {
                        put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysText))))
                        put("contents", contentsArray)
                        put(
                            "generationConfig",
                            JSONObject()
                                .put("responseMimeType", "application/json")
                                .put("temperature", 0.25)
                                .put("maxOutputTokens", 1200)
                        )
                    }
                    resp = executeGeminiRest(apiKey, modelName, relaxedPayload)
                } else if (!resp.isSuccessful && (resp.httpCode == 429 || resp.httpCode >= 500) && !resp.isFatalKeyError) {
                    delay(650)
                    resp = executeGeminiRest(apiKey, modelName, strictPayload)
                }

                if (resp.isSuccessful && resp.text.isNotBlank()) {
                    cachedPreferredModel = modelName
                    return parseAssistantJson(resp.text, preferredLanguage, isAudioTurn = true)
                }
                lastError = resp.errorMessage
                if (resp.isFatalKeyError) {
                    throw IllegalStateException(lastError)
                }
            }
            return null
        }

        tryAudioModels(initialCandidates)?.let { return@withContext it }

        val discovered = runCatching { fetchAvailableTextModels(apiKey, forceRefresh = true) }.getOrDefault(emptyList())
        if (discovered.isNotEmpty()) {
            tryAudioModels(buildRestCandidateOrder(apiKey, discovered))?.let { return@withContext it }
        }
        throw IllegalStateException(lastError)
    }

    private fun isUnintelligibleTranscript(rawTranscript: String): Boolean {
        val clean = rawTranscript.trim().lowercase()
        if (clean.isEmpty()) return true
        if (clean.matches(Regex("^[\\p{Punct}\\s.…]+$"))) return true
        val bracketTag = clean.startsWith("[") && clean.endsWith("]") || clean.startsWith("(") && clean.endsWith(")")
        if (bracketTag) return true
        return clean in setOf(
            "inaudible", "silence", "noise", "background noise", "no speech",
            "unintelligible", "unknown", "music", "cough", "sigh", "hmm", "uh"
        )
    }

    private fun parseAssistantJson(
        rawInput: String,
        fallbackLang: String = "en",
        isAudioTurn: Boolean = false,
    ): JaniAssistantResult {
        val cleaned = rawInput
            .trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val jsonCandidate = run {
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start >= 0 && end > start) cleaned.substring(start, end + 1) else cleaned
        }

        return try {
            val json = JSONObject(jsonCandidate)
            val rawIgnore = json.optBoolean("ignoreAudio", false)
            val isStopSpeech = json.optBoolean("isStopSpeech", false)
            val isWakeOnly = json.optBoolean("isWakeOnly", false)
            val isOwnerVoice = json.optBoolean("isOwnerVoice", true)
            val speakerMatchScore = json.optInt("speakerMatchScore", if (isOwnerVoice) 100 else 20).coerceIn(0, 100)
            val transcript = if (json.isNull("transcript")) "" else json.optString("transcript").takeIf { it != "null" }.orEmpty()
            val rawReply = json.optString("reply").takeIf { it != "null" }.orEmpty()

            // Strictly honor ignoreAudio and never let random noise/unintelligible audio speak out loud
            val unintelligibleAudio = isAudioTurn && isUnintelligibleTranscript(transcript) && !isWakeOnly && !isStopSpeech
            val ignoreAudio = !isOwnerVoice || rawIgnore || unintelligibleAudio

            val reply = when {
                ignoreAudio || isStopSpeech -> ""
                isWakeOnly && rawReply.isBlank() -> "Ji sir, kya kaam hai?"
                rawReply.isNotBlank() -> rawReply
                isAudioTurn -> ""
                else -> cleaned.ifBlank { "Command processed." }
            }
            val lang = json.optString("detectedLanguage", inferLanguageCode(reply, fallbackLang))
                .ifBlank { inferLanguageCode(reply, fallbackLang) }
            val rawSpeech = if (json.isNull("speechText")) "" else json.optString("speechText").takeIf { it != "null" }.orEmpty()
            val speechText = when {
                ignoreAudio || isStopSpeech -> ""
                isWakeOnly && rawSpeech.isBlank() -> "جی سر، کیا کام ہے؟"
                rawSpeech.isNotBlank() -> rawSpeech
                else -> reply
            }
            val memory = if (json.isNull("memoryToSave")) null else json.optString("memoryToSave").takeIf { it.isNotBlank() && it != "null" }
            val memCat = MemoryCategory.fromRaw(json.optString("memoryCategory", "general"))
            val actionType = DeviceActionType.fromRaw(json.optString("actionType", "NONE"))
            val actionTarget = if (json.isNull("actionTarget")) null else json.optString("actionTarget").takeIf { it.isNotBlank() && it != "null" }
            JaniAssistantResult(
                reply = reply,
                speechText = speechText,
                detectedLanguage = lang,
                transcript = if (unintelligibleAudio) "" else transcript,
                isWakeOnly = isWakeOnly,
                ignoreAudio = ignoreAudio,
                isStopSpeech = isStopSpeech,
                isOwnerVoice = isOwnerVoice,
                speakerMatchScore = speakerMatchScore,
                memoryToSave = memory,
                memoryCategory = memCat,
                actionType = actionType,
                actionTarget = actionTarget,
            )
        } catch (_: Exception) {
            if (isAudioTurn) {
                JaniAssistantResult(
                    reply = "",
                    speechText = "",
                    detectedLanguage = fallbackLang,
                    ignoreAudio = true,
                )
            } else {
                val plainReply = cleaned.ifBlank { "Command processed." }
                JaniAssistantResult(
                    reply = plainReply,
                    speechText = plainReply,
                    detectedLanguage = inferLanguageCode(plainReply, fallbackLang),
                )
            }
        }
    }

    private fun inferLanguageCode(text: String, preferred: String): String {
        if (preferred in listOf("ur", "hi", "en")) return preferred
        if (text.any { it in '\u0600'..'\u06FF' }) return "ur"
        if (text.any { it in '\u0900'..'\u097F' }) return "hi"
        return "en"
    }

    suspend fun generateImage(prompt: String, customApiKey: String = ""): Bitmap {
        val cleanKey = sanitizeApiKey(customApiKey)
        if (cleanKey.isNotBlank()) {
            return generateImageViaCustomApiKey(cleanKey, prompt)
        }
        val bitmap = withTimeout(IMAGE_TIMEOUT_MS) {
            val response = imageModel.generateContent(prompt)
            response.candidates.firstOrNull()
                ?.content?.parts?.filterIsInstance<ImagePart>()
                ?.firstOrNull()?.image
        }
        return bitmap ?: throw IllegalStateException("No image was returned by Gemini image generation.")
    }

    private suspend fun generateImageViaCustomApiKey(apiKey: String, prompt: String): Bitmap =
        withContext(Dispatchers.IO) {
            var lastError = "Image generation is not available on this free API key tier."
            for (modelName in FREE_IMAGE_MODEL_CANDIDATES) {
                val payload = JSONObject().apply {
                    put(
                        "contents",
                        JSONArray().put(
                            JSONObject().apply {
                                put("role", "user")
                                put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                            }
                        )
                    )
                    put(
                        "generationConfig",
                        JSONObject().apply {
                            put("responseModalities", JSONArray().put("TEXT").put("IMAGE"))
                        }
                    )
                }

                val url = "$GEMINI_REST_BASE/models/$modelName:generateContent?key=$apiKey"
                val req = Request.Builder()
                    .url(url)
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                val response = imageHttpClient.newCall(req).execute()
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val parsedMsg = extractRestErrorMessage(response.code, bodyStr)
                    if (response.code == 429 && ("limit: 0" in parsedMsg.lowercase() || "quota" in parsedMsg.lowercase())) {
                        lastError = "Free Gemini API keys have 0 quota for Gemini image generation models. Chat, Voice & AI Tools work free; enable AI Studio billing or use built-in mode for image synthesis."
                        continue
                    }
                    lastError = parsedMsg
                    if (isFatalKeyHttpError(response.code, parsedMsg)) {
                        throw IllegalStateException(lastError)
                    }
                    continue
                }

                val root = JSONObject(bodyStr)
                val parts = root.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")

                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        val part = parts.optJSONObject(i) ?: continue
                        val inline = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data")
                        val b64 = inline?.optString("data").orEmpty()
                        if (b64.isNotBlank()) {
                            val bytes = Base64.decode(b64, Base64.DEFAULT)
                            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            if (bmp != null) return@withContext bmp
                        }
                    }
                }
            }
            throw IllegalStateException(lastError)
        }

    suspend fun runToolStream(
        toolPrompt: String,
        customApiKey: String = "",
        onChunk: (String) -> Unit,
    ): String {
        val cleanKey = sanitizeApiKey(customApiKey)
        if (cleanKey.isNotBlank()) {
            val output = runToolViaCustomApiKey(cleanKey, toolPrompt)
            onChunk(output)
            return output
        }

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

    private suspend fun runToolViaCustomApiKey(apiKey: String, prompt: String): String =
        withContext(Dispatchers.IO) {
            val discovered = runCatching { fetchAvailableTextModels(apiKey, forceRefresh = false) }.getOrDefault(emptyList())
            val candidates = buildRestCandidateOrder(apiKey, discovered)
            var lastError = "AI tool request failed."
            for (modelName in candidates) {
                currentCoroutineContext().ensureActive()
                val payload = JSONObject().apply {
                    put(
                        "contents",
                        JSONArray().put(
                            JSONObject().apply {
                                put("role", "user")
                                put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                            }
                        )
                    )
                    put("generationConfig", JSONObject().put("maxOutputTokens", 3072))
                }
                val resp = executeGeminiRest(apiKey, modelName, payload)
                if (resp.isSuccessful && resp.text.isNotBlank()) {
                    cachedPreferredModel = modelName
                    return@withContext resp.text
                }
                lastError = resp.errorMessage
                if (resp.isFatalKeyError) {
                    throw IllegalStateException(lastError)
                }
            }
            throw IllegalStateException(lastError)
        }

    private data class RestCallOutcome(
        val isSuccessful: Boolean,
        val httpCode: Int,
        val text: String,
        val errorMessage: String,
        val isFatalKeyError: Boolean,
    )

    private fun executeGeminiRest(apiKey: String, modelName: String, payload: JSONObject): RestCallOutcome {
        val url = "$GEMINI_REST_BASE/models/$modelName:generateContent?key=$apiKey"
        val request = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val response = try {
            httpClient.newCall(request).execute()
        } catch (e: IOException) {
            return RestCallOutcome(
                isSuccessful = false,
                httpCode = 504,
                text = "",
                errorMessage = "Network timeout on $modelName: ${e.localizedMessage ?: "Connection reset"}",
                isFatalKeyError = false,
            )
        }
        val bodyStr = response.body?.string().orEmpty()
        if (!response.isSuccessful) {
            val msg = extractRestErrorMessage(response.code, bodyStr)
            return RestCallOutcome(
                isSuccessful = false,
                httpCode = response.code,
                text = "",
                errorMessage = msg,
                isFatalKeyError = isFatalKeyHttpError(response.code, msg),
            )
        }

        val root = JSONObject(bodyStr)
        val parts = root.optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
        val combined = buildString {
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val t = parts.optJSONObject(i)?.optString("text").orEmpty()
                    if (t.isNotBlank()) append(t)
                }
            }
        }
        return RestCallOutcome(
            isSuccessful = true,
            httpCode = response.code,
            text = combined,
            errorMessage = "",
            isFatalKeyError = false,
        )
    }

    private fun fetchAvailableTextModels(apiKey: String, forceRefresh: Boolean): List<String> {
        if (!forceRefresh && cachedKeyForModels == apiKey && cachedDiscoveredModels.isNotEmpty()) {
            return cachedDiscoveredModels
        }
        val request = Request.Builder()
            .url("$GEMINI_REST_BASE/models?key=$apiKey&pageSize=100")
            .get()
            .build()
        val response = httpClient.newCall(request).execute()
        val bodyStr = response.body?.string().orEmpty()
        if (!response.isSuccessful) {
            val msg = extractRestErrorMessage(response.code, bodyStr)
            throw IllegalStateException(msg)
        }
        val modelsArr = JSONObject(bodyStr).optJSONArray("models") ?: JSONArray()
        val discovered = mutableListOf<String>()
        for (i in 0 until modelsArr.length()) {
            val obj = modelsArr.optJSONObject(i) ?: continue
            val methods = obj.optJSONArray("supportedGenerationMethods") ?: continue
            var supportsGenerate = false
            for (j in 0 until methods.length()) {
                if (methods.optString(j) == "generateContent") {
                    supportsGenerate = true
                    break
                }
            }
            if (!supportsGenerate) continue
            val name = obj.optString("name").removePrefix("models/")
            if (name.startsWith("gemini") &&
                "embedding" !in name &&
                "image" !in name &&
                "tts" !in name &&
                "robotics" !in name
            ) {
                discovered.add(name)
            }
        }
        cachedKeyForModels = apiKey
        cachedDiscoveredModels = discovered
        return discovered
    }

    private fun buildRestCandidateOrder(apiKey: String, discovered: List<String>): List<String> {
        val ordered = LinkedHashSet<String>()
        val cached = cachedPreferredModel
        if (cached != null && cachedKeyForModels == apiKey && (discovered.isEmpty() || cached in discovered)) {
            ordered.add(cached)
        }
        if (discovered.isNotEmpty()) {
            for (preferred in FREE_TEXT_MODEL_PRIORITY) {
                if (preferred in discovered) ordered.add(preferred)
            }
            discovered.filter { "flash" in it }.forEach { ordered.add(it) }
            discovered.forEach { ordered.add(it) }
        } else {
            ordered.addAll(FREE_TEXT_MODEL_PRIORITY)
        }
        return ordered.take(6)
    }

    private fun extractRestErrorMessage(code: Int, bodyStr: String): String {
        val parsed = runCatching {
            JSONObject(bodyStr).optJSONObject("error")?.optString("message").orEmpty()
        }.getOrDefault("")
        val detail = parsed.ifBlank { bodyStr.take(200) }
        return when {
            "api key not valid" in detail.lowercase() || "api_key_invalid" in bodyStr.lowercase() ->
                "Invalid Gemini API key. Copy a valid free key from aistudio.google.com/apikey."
            code == 403 && "leaked" in detail.lowercase() ->
                "This API key was disabled/leaked by Google. Generate a fresh free key in Google AI Studio."
            code == 429 ->
                "Free-tier rate limit reached ($detail). Wait a few seconds and try again."
            else -> "Gemini API ($code): $detail"
        }
    }

    private fun isFatalKeyHttpError(code: Int, message: String): Boolean {
        val lower = message.lowercase()
        return code == 401 ||
            "api key not valid" in lower ||
            "api_key_invalid" in lower ||
            "leaked" in lower ||
            (code == 403 && "quota" !in lower && "rate" !in lower)
    }
}
