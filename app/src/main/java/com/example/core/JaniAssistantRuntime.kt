package com.example.core

import android.content.Context
import android.util.Log
import com.example.R
import com.example.data.ai.DeviceActionType
import com.example.data.ai.JaniAiRepository
import com.example.data.firestore.JaniRepository
import com.example.data.model.ActivityCategory
import com.example.data.model.ChatMessage
import com.example.data.model.MemoryItem
import com.example.data.prefs.JaniPreferences
import com.example.data.prefs.JaniSettingsState
import com.example.data.system.DeviceActionExecutor
import com.example.data.system.DeviceTelemetryProvider
import com.example.data.system.InstalledAppInfo
import com.example.data.system.WeatherSnapshot
import com.example.service.JaniAccessibilityService
import com.example.service.JaniAssistantService
import com.example.voice.JaniVoiceEngine
import com.example.voice.SpeakerProfile
import com.example.voice.SpeakerVerifier
import com.example.voice.WakeMatch
import com.example.voice.WakeWordDetector
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "JaniAssistantRuntime"

sealed interface VoiceVerifyUiState {
    data object Idle : VoiceVerifyUiState
    data class RecordingStep(val step: Int, val totalSteps: Int, val phraseToSpeak: String) : VoiceVerifyUiState
    data class Processing(val label: String) : VoiceVerifyUiState
    data class Success(val message: String, val matchPercent: Int? = null) : VoiceVerifyUiState
    data class Error(val message: String) : VoiceVerifyUiState
}

class JaniAssistantRuntime private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val preferences = JaniPreferences(appContext)
    val aiRepository = JaniAiRepository()
    val telemetryProvider = DeviceTelemetryProvider(appContext)
    val actionExecutor = DeviceActionExecutor(appContext)
    val voiceEngine = JaniVoiceEngine(appContext)
    val repository: JaniRepository by lazy {
        val dbId = appContext.getString(R.string.firestore_database_id)
        JaniRepository(FirebaseFirestore.getInstance(dbId))
    }

    private val ownerVoiceWavFile = File(appContext.filesDir, "owner_voice_ref.wav")

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppInfo>> = _installedApps.asStateFlow()

    private val _aiProcessing = MutableStateFlow(false)
    val aiProcessing: StateFlow<Boolean> = _aiProcessing.asStateFlow()

    private val _statusBanner = MutableStateFlow("READY FOR YOUR COMMAND...")
    val statusBanner: StateFlow<String> = _statusBanner.asStateFlow()

    private val _aiError = MutableStateFlow<String?>(null)
    val aiError: StateFlow<String?> = _aiError.asStateFlow()

    private val _isArmed = MutableStateFlow(false)
    val isArmed: StateFlow<Boolean> = _isArmed.asStateFlow()

    private val _voiceVerifyState = MutableStateFlow<VoiceVerifyUiState>(VoiceVerifyUiState.Idle)
    val voiceVerifyState: StateFlow<VoiceVerifyUiState> = _voiceVerifyState.asStateFlow()

    private val audioUtteranceChannel = Channel<ByteArray>(
        capacity = 2,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    @Volatile
    private var latestSettings = JaniSettingsState()

    @Volatile
    private var ownerSpeakerProfile: SpeakerProfile? = null

    @Volatile
    private var cachedOwnerWavBytes: ByteArray? = null

    @Volatile
    private var cachedWeather = WeatherSnapshot()

    @Volatile
    private var armedUntilMs: Long = 0L

    @Volatile
    private var cachedUid: String? = null

    @Volatile
    private var memoryCache: List<MemoryItem> = emptyList()

    @Volatile
    private var messageCache: List<ChatMessage> = emptyList()

    @Volatile
    var onImageRequestListener: ((String) -> Unit)? = null

    @Volatile
    private var spokenFatalAuthErrorOnce: Boolean = false

    init {
        scope.launch {
            preferences.settingsFlow.collect { s ->
                latestSettings = s
                ownerSpeakerProfile = if (s.ownerVoiceProfile.isNotBlank()) {
                    SpeakerProfile.deserialize(s.ownerVoiceProfile)
                } else {
                    null
                }
                voiceEngine.updateLanguage(s.preferredLanguage)
                voiceEngine.setVoiceGender(s.voiceGender)
            }
        }
        scope.launch {
            for (wavBytes in audioUtteranceChannel) {
                try {
                    handleAudioUtterance(wavBytes)
                } catch (e: TimeoutCancellationException) {
                    Log.e(TAG, "Voice turn timed out", e)
                    _aiError.value = "Voice request timed out. Check internet or API key."
                    _statusBanner.value = defaultListeningBanner()
                    _aiProcessing.value = false
                } catch (e: CancellationException) {
                    if (!isActive) throw e
                    Log.w(TAG, "Voice turn cancelled gracefully", e)
                    _aiProcessing.value = false
                } catch (e: Exception) {
                    Log.e(TAG, "Unexpected voice consumer error", e)
                    _aiError.value = formatAiError(e, latestSettings.customApiKey)
                    _statusBanner.value = defaultListeningBanner()
                    _aiProcessing.value = false
                }
            }
        }
        refreshInstalledApps()
    }

    fun updateCachedContext(uid: String, memories: List<MemoryItem>?, messages: List<ChatMessage>?) {
        if (cachedUid != uid) {
            cachedUid = uid
            memoryCache = emptyList()
            messageCache = emptyList()
        }
        if (memories != null) memoryCache = memories
        if (messages != null) messageCache = messages
    }

    fun updateWeather(snapshot: WeatherSnapshot) {
        cachedWeather = snapshot
    }

    fun setVoiceGender(gender: String, announce: Boolean = false) {
        val normalized = if (gender.equals("female", ignoreCase = true)) "female" else "male"
        voiceEngine.setVoiceGender(normalized)
        scope.launch {
            preferences.setVoiceGender(normalized)
            Firebase.auth.currentUser?.uid?.let { uid ->
                repository.logActivity(uid, "Voice switched to ${normalized.uppercase()}", ActivityCategory.VOICE)
            }
        }
        if (announce) {
            val speech = if (normalized == "female") {
                "جی بالکل، اب میں فیمیل آواز میں بات کر رہی ہوں۔"
            } else {
                "جی بالکل، اب میں میل آواز میں بات کر رہا ہوں۔"
            }
            voiceEngine.speak(speech, "ur")
        }
    }

    fun refreshInstalledApps() {
        scope.launch(Dispatchers.IO) {
            _installedApps.value = telemetryProvider.getInstalledLaunchableApps()
        }
    }

    fun startAlwaysOnListening(
        startForegroundService: Boolean = true,
        announceReady: Boolean = false,
    ) {
        if (startForegroundService) {
            runCatching { JaniAssistantService.start(appContext) }
        }
        val wasActive = voiceEngine.continuousMode.value
        if (!wasActive) {
            voiceEngine.startContinuousListening(latestSettings.preferredLanguage) { wavBytes ->
                audioUtteranceChannel.trySend(wavBytes)
            }
            _statusBanner.value = defaultListeningBanner()
        }
        if (announceReady && !wasActive) {
            val readySpeech = if (latestSettings.voiceGender.equals("female", ignoreCase = true)) {
                "جی سر، جاروس موڈ آن ہے۔ میں سن رہی ہوں، بتائیے کیا حکم ہے؟"
            } else {
                "جی سر، جاروس موڈ آن ہے۔ میں سن رہا ہوں، بتائیے کیا حکم ہے؟"
            }
            voiceEngine.speak(readySpeech, "ur")
        }
    }

    fun stopAlwaysOnListening(stopForegroundService: Boolean = true) {
        _isArmed.value = false
        armedUntilMs = 0L
        voiceEngine.stopListening()
        _statusBanner.value = "READY FOR YOUR COMMAND..."
        if (stopForegroundService && JaniAssistantService.isRunning.value) {
            runCatching { JaniAssistantService.stop(appContext) }
        }
        scope.launch {
            preferences.setPersistentServiceEnabled(false)
        }
    }

    fun startOwnerVoiceEnrollment() {
        if (_voiceVerifyState.value is VoiceVerifyUiState.RecordingStep ||
            _voiceVerifyState.value is VoiceVerifyUiState.Processing
        ) {
            return
        }
        scope.launch {
            voiceEngine.stopSpeaking()
            try {
                val prompts = listOf(
                    "\"Jani suno, aaj ka mausam kaisa hai\"",
                    "\"Suno Jani, main aapka maalik hoon meri awaaz pehchano\""
                )
                val clips = mutableListOf<ByteArray>()
                val extractedProfiles = mutableListOf<SpeakerProfile>()

                for ((index, phrase) in prompts.withIndex()) {
                    _voiceVerifyState.value = VoiceVerifyUiState.RecordingStep(
                        step = index + 1,
                        totalSteps = prompts.size,
                        phraseToSpeak = phrase
                    )
                    delay(350)
                    val captureRes = voiceEngine.captureEnrollmentWav(3_200L)
                    if (captureRes.isFailure) {
                        _voiceVerifyState.value = VoiceVerifyUiState.Error(
                            captureRes.exceptionOrNull()?.localizedMessage
                                ?: "Aawaz capture nahi ho saki. Thoda kareeb bol kar dubara koshish karein."
                        )
                        return@launch
                    }
                    val wav = captureRes.getOrThrow()
                    val prof = SpeakerVerifier.extractProfileFromWav(wav)
                    if (prof == null) {
                        _voiceVerifyState.value = VoiceVerifyUiState.Error(
                            "Aawaz saaf nahi thi (sample ${index + 1}). Shor se hat kar dubara bolein."
                        )
                        return@launch
                    }
                    clips.add(wav)
                    extractedProfiles.add(prof)
                    if (index < prompts.lastIndex) {
                        _voiceVerifyState.value = VoiceVerifyUiState.Processing("Sample 1 saved — get ready for Sample 2...")
                        delay(700)
                    }
                }

                _voiceVerifyState.value = VoiceVerifyUiState.Processing("Building encrypted owner voiceprint...")
                val combinedProfile = SpeakerVerifier.averageProfiles(extractedProfiles)
                    ?: run {
                        _voiceVerifyState.value = VoiceVerifyUiState.Error("Voice profile creation failed. Try again.")
                        return@launch
                    }
                val combinedWav = SpeakerVerifier.trimSilenceWav(SpeakerVerifier.combineWavClips(clips))
                withContext(Dispatchers.IO) {
                    ownerVoiceWavFile.writeBytes(combinedWav)
                }
                cachedOwnerWavBytes = combinedWav
                ownerSpeakerProfile = combinedProfile
                preferences.setOwnerVoiceProfile(combinedProfile.serialize(), enableLock = true)

                Firebase.auth.currentUser?.uid?.let { uid ->
                    repository.logActivity(uid, "Owner Voice Lock enrolled & activated", ActivityCategory.VOICE)
                }

                _voiceVerifyState.value = VoiceVerifyUiState.Success(
                    "Verified Voice Enrolled! Ab JANI sirf aapki aawaz par chalega.",
                    matchPercent = 100
                )
                val confirmUrdu = if (latestSettings.voiceGender.equals("female", ignoreCase = true)) {
                    "جی سر، آپ کی آواز کامیابی سے ویریفائی ہو گئی ہے۔ اب میں صرف آپ ہی کی آواز کا جواب دوں گی۔"
                } else {
                    "جی سر، آپ کی آواز کامیابی سے ویریفائی ہو گئی ہے۔ اب میں صرف آپ ہی کی آواز کا جواب دوں گا۔"
                }
                voiceEngine.speak(confirmUrdu, "ur")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Voice enrollment failed", e)
                _voiceVerifyState.value = VoiceVerifyUiState.Error(e.localizedMessage ?: "Voice enrollment failed.")
            }
        }
    }

    fun testOwnerVoiceMatch() {
        if (_voiceVerifyState.value is VoiceVerifyUiState.RecordingStep ||
            _voiceVerifyState.value is VoiceVerifyUiState.Processing
        ) {
            return
        }
        val enrolledProfile = ownerSpeakerProfile
        val ownerWav = getOwnerVoiceWav()
        if (enrolledProfile == null || ownerWav == null) {
            _voiceVerifyState.value = VoiceVerifyUiState.Error("Pehle 'Enroll My Voice' par click kar ke apni aawaz verify karein.")
            return
        }
        scope.launch {
            voiceEngine.stopSpeaking()
            try {
                _voiceVerifyState.value = VoiceVerifyUiState.RecordingStep(
                    step = 1,
                    totalSteps = 1,
                    phraseToSpeak = "\"Jani test karo yeh meri aawaz hai\""
                )
                delay(250)
                val testRes = voiceEngine.captureEnrollmentWav(3_000L)
                if (testRes.isFailure) {
                    _voiceVerifyState.value = VoiceVerifyUiState.Error(
                        testRes.exceptionOrNull()?.localizedMessage ?: "Test aawaz nahi sunai di."
                    )
                    return@launch
                }
                val testWav = testRes.getOrThrow()
                _voiceVerifyState.value = VoiceVerifyUiState.Processing("Verifying speaker against owner voiceprint...")
                val candidateProfile = SpeakerVerifier.extractProfileFromWav(testWav)
                val localSim = if (candidateProfile != null) {
                    SpeakerVerifier.computeSimilarity(enrolledProfile, candidateProfile)
                } else {
                    0f
                }

                val (matched, score) = aiRepository.verifyOwnerVoiceClip(
                    ownerVoiceWavBytes = ownerWav,
                    testWavBytes = testWav,
                    localSimilarity = localSim,
                    customApiKey = latestSettings.customApiKey,
                )
                if (matched) {
                    _voiceVerifyState.value = VoiceVerifyUiState.Success(
                        "Owner Verified ($score%) — JANI aapki aawaz pehchan gaya!",
                        matchPercent = score
                    )
                } else {
                    _voiceVerifyState.value = VoiceVerifyUiState.Error(
                        "Not Owner ($score%) — Doosray banday ki aawaz reject kar di gayi."
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Voice test failed", e)
                _voiceVerifyState.value = VoiceVerifyUiState.Error(e.localizedMessage ?: "Voice test failed.")
            }
        }
    }

    fun clearOwnerVoice() {
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { if (ownerVoiceWavFile.exists()) ownerVoiceWavFile.delete() }
            }
            cachedOwnerWavBytes = null
            ownerSpeakerProfile = null
            preferences.clearOwnerVoiceProfile()
            _voiceVerifyState.value = VoiceVerifyUiState.Idle
            Firebase.auth.currentUser?.uid?.let { uid ->
                repository.logActivity(uid, "Owner voiceprint removed", ActivityCategory.VOICE)
            }
        }
    }

    fun dismissVoiceVerifyMessage() {
        if (_voiceVerifyState.value is VoiceVerifyUiState.Success || _voiceVerifyState.value is VoiceVerifyUiState.Error) {
            _voiceVerifyState.value = VoiceVerifyUiState.Idle
        }
    }

    fun dismissError() {
        _aiError.value = null
    }

    fun setStatusBanner(banner: String) {
        _statusBanner.value = banner
    }

    fun setAiError(error: String?) {
        _aiError.value = error
    }

    private fun getOwnerVoiceWav(): ByteArray? {
        cachedOwnerWavBytes?.let { return it }
        if (!ownerVoiceWavFile.exists()) return null
        return runCatching {
            ownerVoiceWavFile.readBytes().also { cachedOwnerWavBytes = it }
        }.getOrNull()
    }

    private fun defaultListeningBanner(): String = when {
        !voiceEngine.continuousMode.value -> "READY FOR YOUR COMMAND..."
        latestSettings.voiceVerificationEnabled && ownerSpeakerProfile != null ->
            if (latestSettings.wakeWordOnly) "OWNER LOCK ON • SAY 'SUNO'" else "VERIFIED VOICE LOCK • 24/7 ACTIVE"
        latestSettings.wakeWordOnly -> "JARVIS ACTIVE • SAY 'SUNO'"
        else -> "JARVIS 24/7 MIC ACTIVE • SPEAK ANYTIME"
    }

    private fun buildTelemetrySummary(): String {
        val sys = runCatching { telemetryProvider.readTelemetry() }.getOrNull()
        val w = cachedWeather
        val now = SimpleDateFormat("hh:mm a, EEE dd MMM yyyy", Locale.getDefault()).format(Date())
        val weatherPart = if (w.temperatureC != null) "${w.temperatureC}°C (${w.condition}) in ${w.locationLabel}" else w.condition
        return if (sys != null) {
            "Local Time: $now | Battery: ${sys.batteryPercent}% | RAM Used: ${sys.ramPercent}% | Storage Used: ${sys.storagePercent}% | Network: ${sys.networkLabel} | Weather: $weatherPart"
        } else {
            "Local Time: $now | Weather: $weatherPart"
        }
    }

    private suspend fun handleAudioUtterance(wavBytes: ByteArray) {
        if (!voiceEngine.continuousMode.value) return

        val user = Firebase.auth.currentUser
        if (user == null) {
            _aiError.value = "Please sign in with your Gmail account first."
            return
        }
        val uid = user.uid
        val email = user.email ?: "user@gmail.com"

        // On-device fast biometric check if Owner Voice Verification Lock is active
        val enrolledProfile = ownerSpeakerProfile
        val ownerLockActive = latestSettings.voiceVerificationEnabled && enrolledProfile != null
        var localSim: Float? = null
        if (ownerLockActive && enrolledProfile != null) {
            val cand = SpeakerVerifier.extractProfileFromWav(wavBytes)
            if (cand != null) {
                val sim = SpeakerVerifier.computeSimilarity(enrolledProfile, cand)
                localSim = sim
                if (sim < 0.40f) {
                    voiceEngine.setTranscriptPreview("")
                    _statusBanner.value = "VOICE LOCK: UNVERIFIED SPEAKER IGNORED (${(sim * 100).toInt()}%)"
                    return
                }
            }
        }

        _aiProcessing.value = true
        _aiError.value = null
        _statusBanner.value = if (ownerLockActive) "VERIFYING OWNER & ANALYZING..." else "JARVIS ANALYZING VOICE..."

        try {
            val (currentMemories, recentMsgs) = loadMemoryAndHistory(uid)
            if (_installedApps.value.isEmpty()) {
                _installedApps.value = telemetryProvider.getInstalledLaunchableApps()
            }
            val appNames = _installedApps.value.map { it.label }
            val accessibilityOn = JaniAccessibilityService.isConnected.value
            val liveScreen = if (accessibilityOn) {
                JaniAccessibilityService.captureScreenContext()
            } else {
                "Accessibility screen control is currently OFF."
            }
            val armedActive = _isArmed.value && System.currentTimeMillis() <= armedUntilMs

            val result = aiRepository.askAssistantFromAudio(
                audioWavBytes = wavBytes,
                userEmail = email,
                memories = currentMemories,
                recentMessages = recentMsgs,
                installedAppNames = appNames,
                accessibilityEnabled = accessibilityOn,
                screenContext = liveScreen,
                preferredLanguage = latestSettings.preferredLanguage,
                wakeWordOnly = latestSettings.wakeWordOnly,
                isArmed = armedActive,
                lastSpokenReply = voiceEngine.lastSpokenText,
                telemetrySummary = buildTelemetrySummary(),
                voicePersona = latestSettings.voiceGender,
                ownerVoiceWavBytes = if (ownerLockActive) getOwnerVoiceWav() else null,
                strictOwnerVerify = ownerLockActive,
                smartNoiseFilter = latestSettings.smartNoiseFilterEnabled,
                localSpeakerSimilarity = localSim,
                customApiKey = latestSettings.customApiKey,
            )

            // Unverified speaker rejected by AI biometric comparison
            if (ownerLockActive && !result.isOwnerVoice) {
                voiceEngine.setTranscriptPreview("")
                _statusBanner.value = "VOICE LOCK: OTHER SPEAKER IGNORED (${result.speakerMatchScore}%)"
                return
            }

            val transcript = result.transcript.trim()
            if (transcript.isNotEmpty() && !result.ignoreAudio) {
                voiceEngine.setTranscriptPreview(transcript)
            } else {
                voiceEngine.setTranscriptPreview("")
            }

            if (transcript.isNotEmpty() && WakeWordDetector.isMicTurnOffCommand(transcript)) {
                voiceEngine.stopSpeaking()
                stopAlwaysOnListening(stopForegroundService = true)
                return
            }

            if (result.isStopSpeech || (transcript.isNotEmpty() && WakeWordDetector.isInterruptStopCommand(transcript))) {
                voiceEngine.stopSpeaking()
                _statusBanner.value = "SPEECH PAUSED • MIC STILL ON"
                return
            }

            // Ambient noise / TV / side talk not addressed to JANI
            if (result.ignoreAudio) {
                _statusBanner.value = defaultListeningBanner()
                return
            }

            val parsedWake = if (transcript.isNotEmpty()) WakeWordDetector.parse(transcript) else WakeMatch.PlainText("")
            if (result.isWakeOnly || parsedWake is WakeMatch.WakeOnly) {
                armedUntilMs = System.currentTimeMillis() + 45_000L
                _isArmed.value = true
                _statusBanner.value = "JI SIR, KYA KAAM HAI?"
                voiceEngine.speak(result.speechText.ifBlank { "جی سر، کیا کام ہے؟" }, "ur")
                return
            }

            armedUntilMs = System.currentTimeMillis() + 25_000L
            _isArmed.value = true

            val userVisibleText = when (parsedWake) {
                is WakeMatch.WakeWithCommand -> parsedWake.command
                else -> transcript.ifBlank { "Voice command" }
            }

            val voiceSwitchTarget = WakeWordDetector.detectVoiceGenderCommand(transcript)
            if (voiceSwitchTarget != null && transcript.split(Regex("\\s+")).size <= 8) {
                setVoiceGender(voiceSwitchTarget, announce = false)
                val displayReply = if (voiceSwitchTarget == "female") {
                    "Ji bilkul, ab main female voice mein baat kar rahi hoon. Bataiye kya madad karun?"
                } else {
                    "Ji bilkul, ab main male voice mein baat kar raha hoon. Bataiye kya madad karun?"
                }
                val speechReply = if (voiceSwitchTarget == "female") {
                    "جی بالکل، اب میں فیمیل آواز میں بات کر رہی ہوں۔ بتائیے کیا مدد کروں؟"
                } else {
                    "جی بالکل، اب میں میل آواز میں بات کر رہا ہوں۔ بتائیے کیا مدد کروں؟"
                }
                scope.launch {
                    repository.addMessage(uid, role = "user", text = userVisibleText)
                    repository.addMessage(
                        uid,
                        role = "model",
                        text = displayReply,
                        actionTaken = "Switched voice to ${voiceSwitchTarget.uppercase()}"
                    )
                }
                voiceEngine.speak(speechReply, "ur")
                _statusBanner.value = defaultListeningBanner()
                return
            }

            var actionNote: String? = null
            var generatedImage = false
            if (result.actionType == DeviceActionType.SET_VOICE_GENDER) {
                val gender = if (result.actionTarget.equals("female", ignoreCase = true)) "female" else "male"
                setVoiceGender(gender, announce = false)
                actionNote = "Switched voice to ${gender.uppercase()}"
            } else if (result.actionType == DeviceActionType.GENERATE_IMAGE) {
                generatedImage = true
                val imgPrompt = result.actionTarget ?: userVisibleText
                actionNote = "Generating visual: ${imgPrompt.take(80)}"
                onImageRequestListener?.invoke(imgPrompt)
            } else if (result.actionType != DeviceActionType.NONE) {
                val outcome = actionExecutor.execute(
                    actionType = result.actionType,
                    target = result.actionTarget,
                    installedApps = _installedApps.value,
                )
                actionNote = outcome.summary
                if (outcome.summary.isNotBlank()) {
                    scope.launch { repository.logActivity(uid, outcome.summary, ActivityCategory.SYSTEM) }
                }
            }

            val spokenOut = result.speechText.ifBlank { result.reply }
            if (spokenOut.isNotBlank()) {
                voiceEngine.speak(spokenOut, result.detectedLanguage)
            }

            scope.launch {
                repository.addMessage(uid, role = "user", text = userVisibleText)
                repository.logActivity(uid, "Voice: ${userVisibleText.take(60)}", ActivityCategory.VOICE)
                if (!result.memoryToSave.isNullOrBlank()) {
                    repository.addMemory(
                        userId = uid,
                        content = result.memoryToSave,
                        category = result.memoryCategory,
                        source = "voice",
                    )
                    repository.logActivity(
                        uid,
                        "Memory stored: ${result.memoryToSave.take(50)}",
                        ActivityCategory.MEMORY
                    )
                }
                repository.addMessage(
                    userId = uid,
                    role = "model",
                    text = result.reply,
                    actionTaken = actionNote,
                    hasGeneratedImage = generatedImage,
                )
            }

            spokenFatalAuthErrorOnce = false
            _statusBanner.value = defaultListeningBanner()
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Voice audio timed out", e)
            voiceEngine.setTranscriptPreview("")
            _aiError.value = "Network slow — speak again when ready."
            _statusBanner.value = defaultListeningBanner()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Voice audio processing failed", e)
            voiceEngine.setTranscriptPreview("")
            val formatted = formatAiError(e, latestSettings.customApiKey)
            _aiError.value = formatted
            val lower = formatted.lowercase()
            val isAuthOrKeyIssue = "api key" in lower || "app check" in lower || "403" in lower
            _statusBanner.value = if (isAuthOrKeyIssue) "GEMINI KEY NEEDED IN SETTINGS" else defaultListeningBanner()
            if (isAuthOrKeyIssue && !spokenFatalAuthErrorOnce && voiceEngine.continuousMode.value) {
                spokenFatalAuthErrorOnce = true
                voiceEngine.speak("سیٹنگز میں جا کر مفت جیمینائی اے پی آئی کی لگائیں۔", "ur")
            }
        } finally {
            _aiProcessing.value = false
        }
    }

    fun sendCommand(
        rawInput: String,
        fromVoice: Boolean = false,
        cachedMemories: List<MemoryItem>? = null,
        cachedMessages: List<ChatMessage>? = null,
    ) {
        val input = rawInput.trim()
        if (input.isEmpty() || _aiProcessing.value) return

        val user = Firebase.auth.currentUser
        if (user == null) {
            _aiError.value = "Please sign in with your Gmail account first."
            return
        }
        val uid = user.uid
        val email = user.email ?: "user@gmail.com"
        updateCachedContext(uid, cachedMemories, cachedMessages)

        val voiceSwitchTarget = WakeWordDetector.detectVoiceGenderCommand(input)
        if (voiceSwitchTarget != null && input.split(Regex("\\s+")).size <= 8) {
            setVoiceGender(voiceSwitchTarget, announce = false)
            val displayReply = if (voiceSwitchTarget == "female") {
                "Ji bilkul, ab main female voice mein baat kar rahi hoon. Bataiye kya madad karun?"
            } else {
                "Ji bilkul, ab main male voice mein baat kar raha hoon. Bataiye kya madad karun?"
            }
            val speechReply = if (voiceSwitchTarget == "female") {
                "جی بالکل، اب میں فیمیل آواز میں بات کر رہی ہوں۔ بتائیے کیا مدد کروں؟"
            } else {
                "جی بالکل، اب میں میل آواز میں بات کر رہا ہوں۔ بتائیے کیا مدد کروں؟"
            }
            scope.launch {
                repository.addMessage(uid, role = "user", text = input)
                repository.addMessage(
                    uid,
                    role = "model",
                    text = displayReply,
                    actionTaken = "Switched voice to ${voiceSwitchTarget.uppercase()}"
                )
            }
            if (latestSettings.voiceAutoSpeak || fromVoice) {
                voiceEngine.speak(speechReply, "ur")
            }
            _statusBanner.value = "VOICE MODE: ${voiceSwitchTarget.uppercase()}"
            return
        }

        scope.launch {
            _aiProcessing.value = true
            _aiError.value = null
            _statusBanner.value = "PROCESSING NEURAL REQUEST..."

            try {
                launch {
                    repository.addMessage(uid, role = "user", text = input)
                    if (fromVoice) {
                        repository.logActivity(uid, "Voice command: ${input.take(60)}", ActivityCategory.VOICE)
                    }
                }

                val (currentMemories, recentMsgs) = loadMemoryAndHistory(uid)

                if (_installedApps.value.isEmpty()) {
                    _installedApps.value = telemetryProvider.getInstalledLaunchableApps()
                }
                val appNames = _installedApps.value.map { it.label }
                val accessibilityOn = JaniAccessibilityService.isConnected.value
                val liveScreen = if (accessibilityOn) {
                    JaniAccessibilityService.captureScreenContext()
                } else {
                    "Accessibility screen control is currently OFF."
                }

                val result = aiRepository.askAssistant(
                    userMessage = input,
                    userEmail = email,
                    memories = currentMemories,
                    recentMessages = recentMsgs,
                    installedAppNames = appNames,
                    accessibilityEnabled = accessibilityOn,
                    screenContext = liveScreen,
                    preferredLanguage = latestSettings.preferredLanguage,
                    telemetrySummary = buildTelemetrySummary(),
                    voicePersona = latestSettings.voiceGender,
                    customApiKey = latestSettings.customApiKey,
                )

                var actionNote: String? = null
                var generatedImage = false

                if (result.actionType == DeviceActionType.SET_VOICE_GENDER) {
                    val gender = if (result.actionTarget.equals("female", ignoreCase = true)) "female" else "male"
                    setVoiceGender(gender, announce = false)
                    actionNote = "Switched voice to ${gender.uppercase()}"
                } else if (result.actionType == DeviceActionType.GENERATE_IMAGE) {
                    generatedImage = true
                    val imgPrompt = result.actionTarget ?: input
                    actionNote = "Generating visual: ${imgPrompt.take(80)}"
                    onImageRequestListener?.invoke(imgPrompt)
                } else if (result.actionType != DeviceActionType.NONE) {
                    val outcome = actionExecutor.execute(
                        actionType = result.actionType,
                        target = result.actionTarget,
                        installedApps = _installedApps.value,
                    )
                    actionNote = outcome.summary
                    if (outcome.summary.isNotBlank()) {
                        launch { repository.logActivity(uid, outcome.summary, ActivityCategory.SYSTEM) }
                    }
                }

                if (latestSettings.voiceAutoSpeak || fromVoice) {
                    voiceEngine.speak(result.speechText.ifBlank { result.reply }, result.detectedLanguage)
                }

                launch {
                    if (!result.memoryToSave.isNullOrBlank()) {
                        repository.addMemory(
                            userId = uid,
                            content = result.memoryToSave,
                            category = result.memoryCategory,
                            source = if (fromVoice) "voice" else "chat",
                        )
                        repository.logActivity(
                            uid,
                            "Memory stored: ${result.memoryToSave.take(50)}",
                            ActivityCategory.MEMORY
                        )
                    }
                    repository.addMessage(
                        userId = uid,
                        role = "model",
                        text = result.reply,
                        actionTaken = actionNote,
                        hasGeneratedImage = generatedImage,
                    )
                }

                _statusBanner.value = defaultListeningBanner()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI command failed", e)
                val formatted = formatAiError(e, latestSettings.customApiKey)
                _aiError.value = formatted
                _statusBanner.value = "AI LINK INTERRUPTED"
                if (fromVoice && voiceEngine.continuousMode.value) {
                    voiceEngine.speak("معاف کیجیے، اے آئی کنکشن میں مسئلہ آیا ہے۔", "ur")
                }
            } finally {
                _aiProcessing.value = false
            }
        }
    }

    private suspend fun loadMemoryAndHistory(uid: String): Pair<List<MemoryItem>, List<ChatMessage>> = coroutineScope {
        if (cachedUid == uid && (memoryCache.isNotEmpty() || messageCache.isNotEmpty())) {
            memoryCache to messageCache
        } else {
            val fetched = withTimeoutOrNull(1_800L) {
                val memDeferred = async { runCatching { repository.fetchRecentMemories(uid) }.getOrDefault(emptyList()) }
                val msgDeferred = async { runCatching { repository.fetchRecentMessages(uid) }.getOrDefault(emptyList()) }
                memDeferred.await() to msgDeferred.await()
            }
            if (fetched != null) {
                memoryCache = fetched.first
                messageCache = fetched.second
                fetched
            } else {
                memoryCache to messageCache
            }
        }
    }

    fun formatAiError(e: Exception, currentKey: String): String {
        val raw = e.localizedMessage ?: "Failed to connect to Gemini AI."
        val lower = raw.lowercase()
        if (currentKey.isBlank() && ("app check" in lower || "403" in lower || "forbidden" in lower)) {
            return "Built-in Firebase AI is blocked on sideloaded builds. Open Settings -> Gemini AI Key and paste your free Google AI Studio API key."
        }
        return raw
    }

    companion object {
        @Volatile
        private var instance: JaniAssistantRuntime? = null

        fun get(context: Context): JaniAssistantRuntime {
            return instance ?: synchronized(this) {
                instance ?: JaniAssistantRuntime(context.applicationContext).also { instance = it }
            }
        }
    }
}
