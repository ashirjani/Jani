package com.example.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.JaniAssistantRuntime
import com.example.core.VoiceVerifyUiState
import com.example.data.ai.DeviceActionType
import com.example.data.ai.JaniAiRepository
import com.example.data.model.ActivityCategory
import com.example.data.model.ActivityLog
import com.example.data.model.ChatMessage
import com.example.data.model.MemoryCategory
import com.example.data.model.MemoryItem
import com.example.data.prefs.JaniSettingsState
import com.example.data.system.DeviceTelemetryProvider
import com.example.data.system.InstalledAppInfo
import com.example.data.system.SystemTelemetry
import com.example.data.system.WeatherSnapshot
import com.example.service.JaniAccessibilityService
import com.example.service.JaniAssistantService
import com.example.voice.JaniVoiceEngine
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val TAG = "JaniViewModel"
private const val STOP_TIMEOUT_MS = 5_000L

enum class JaniNavSection(val title: String) {
    HOME("Home"),
    VOICE("Voice Assistant"),
    SYSTEM("System Control"),
    FILES("File Manager"),
    AI_TOOLS("AI Tools"),
    SETTINGS("Settings"),
    ABOUT("About"),
}

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

sealed interface ImageGenUiState {
    data object Idle : ImageGenUiState
    data object Loading : ImageGenUiState
    data class Success(val bitmap: Bitmap, val prompt: String) : ImageGenUiState
    data class Error(val message: String) : ImageGenUiState
}

sealed interface ToolUiState {
    data object Idle : ToolUiState
    data object Loading : ToolUiState
    data class Streaming(val text: String) : ToolUiState
    data class Success(val text: String) : ToolUiState
    data class Error(val message: String) : ToolUiState
}

sealed interface ApiKeyTestState {
    data object Idle : ApiKeyTestState
    data object Testing : ApiKeyTestState
    data class Success(val message: String) : ApiKeyTestState
    data class Error(val message: String) : ApiKeyTestState
}

data class PickedFileItem(
    val uri: Uri,
    val name: String,
    val sizeLabel: String,
    val mimeType: String,
)

class JaniViewModel(
    private val runtime: JaniAssistantRuntime,
    private val telemetryProvider: DeviceTelemetryProvider,
    private val currentUserId: String,
    val userEmail: String,
    val userDisplayName: String,
    val userPhotoUrl: String?,
) : ViewModel() {

    private val repository = runtime.repository
    private val aiRepository = runtime.aiRepository
    private val preferences = runtime.preferences
    private val actionExecutor = runtime.actionExecutor
    val voiceEngine: JaniVoiceEngine = runtime.voiceEngine

    private val _activeSection = MutableStateFlow(JaniNavSection.HOME)
    val activeSection: StateFlow<JaniNavSection> = _activeSection.asStateFlow()

    private val _telemetry = MutableStateFlow(telemetryProvider.readTelemetry())
    val telemetry: StateFlow<SystemTelemetry> = _telemetry.asStateFlow()

    private val _weather = MutableStateFlow(WeatherSnapshot())
    val weather: StateFlow<WeatherSnapshot> = _weather.asStateFlow()

    val installedApps: StateFlow<List<InstalledAppInfo>> = runtime.installedApps

    private val _pickedFiles = MutableStateFlow<List<PickedFileItem>>(emptyList())
    val pickedFiles: StateFlow<List<PickedFileItem>> = _pickedFiles.asStateFlow()

    val aiProcessing: StateFlow<Boolean> = runtime.aiProcessing
    val statusBanner: StateFlow<String> = runtime.statusBanner
    val aiError: StateFlow<String?> = runtime.aiError
    val isArmed: StateFlow<Boolean> = runtime.isArmed
    val voiceVerifyState: StateFlow<VoiceVerifyUiState> = runtime.voiceVerifyState

    private val _imageGenState = MutableStateFlow<ImageGenUiState>(ImageGenUiState.Idle)
    val imageGenState: StateFlow<ImageGenUiState> = _imageGenState.asStateFlow()

    private val _toolUiState = MutableStateFlow<ToolUiState>(ToolUiState.Idle)
    val toolUiState: StateFlow<ToolUiState> = _toolUiState.asStateFlow()

    private val _apiKeyTestState = MutableStateFlow<ApiKeyTestState>(ApiKeyTestState.Idle)
    val apiKeyTestState: StateFlow<ApiKeyTestState> = _apiKeyTestState.asStateFlow()

    val accessibilityConnected: StateFlow<Boolean> = JaniAccessibilityService.isConnected
    val serviceRunning: StateFlow<Boolean> = JaniAssistantService.isRunning

    val settings: StateFlow<JaniSettingsState> = preferences.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), JaniSettingsState())

    val memoriesState: StateFlow<UiState<List<MemoryItem>>> = repository.observeMemories(currentUserId)
        .map<List<MemoryItem>, UiState<List<MemoryItem>>> { UiState.Success(it) }
        .catch { error ->
            val fsError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (fsError == null && error is CancellationException) throw error
            val root = fsError ?: error
            Log.w(TAG, "Error observing memories", root)
            emit(UiState.Error(root.message ?: "Failed to load memories"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val messagesState: StateFlow<UiState<List<ChatMessage>>> = repository.observeMessages(currentUserId)
        .map<List<ChatMessage>, UiState<List<ChatMessage>>> { UiState.Success(it) }
        .catch { error ->
            val fsError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (fsError == null && error is CancellationException) throw error
            val root = fsError ?: error
            Log.w(TAG, "Error observing messages", root)
            emit(UiState.Error(root.message ?: "Failed to load chat history"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val activitiesState: StateFlow<UiState<List<ActivityLog>>> = repository.observeActivities(currentUserId)
        .map<List<ActivityLog>, UiState<List<ActivityLog>>> { UiState.Success(it) }
        .catch { error ->
            val fsError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (fsError == null && error is CancellationException) throw error
            val root = fsError ?: error
            Log.w(TAG, "Error observing activities", root)
            emit(UiState.Error(root.message ?: "Failed to load recent activity"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    init {
        initializeUserWorkspace()
        startTelemetryTicker()
        refreshWeather()
        runtime.refreshInstalledApps()
        runtime.onImageRequestListener = { imgPrompt ->
            generateImage(imgPrompt, switchToStudio = true)
        }
        viewModelScope.launch {
            memoriesState.collect { st ->
                if (st is UiState.Success) {
                    runtime.updateCachedContext(currentUserId, st.data, null)
                }
            }
        }
        viewModelScope.launch {
            messagesState.collect { st ->
                if (st is UiState.Success) {
                    runtime.updateCachedContext(currentUserId, null, st.data)
                }
            }
        }
    }

    private fun initializeUserWorkspace() {
        viewModelScope.launch {
            val user = Firebase.auth.currentUser
            if (user != null && user.uid == currentUserId) {
                repository.ensureUserProfile(user, settings.value.preferredLanguage)
                repository.logActivity(currentUserId, "Gmail session synced: $userEmail", ActivityCategory.AUTH)
            }
        }
    }

    private fun startTelemetryTicker() {
        viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                _telemetry.value = telemetryProvider.readTelemetry()
                delay(2_000L)
            }
        }
    }

    fun refreshWeather() {
        viewModelScope.launch {
            val snap = telemetryProvider.fetchLiveWeather()
            _weather.value = snap
            runtime.updateWeather(snap)
        }
    }

    fun refreshInstalledApps() {
        runtime.refreshInstalledApps()
    }

    fun selectSection(section: JaniNavSection) {
        _activeSection.value = section
    }

    fun toggleVoiceListening() {
        if (voiceEngine.continuousMode.value || voiceEngine.isListening.value) {
            runtime.stopAlwaysOnListening(stopForegroundService = true)
        } else {
            viewModelScope.launch {
                preferences.setPersistentServiceEnabled(true)
            }
            runtime.startAlwaysOnListening(startForegroundService = true, announceReady = true)
        }
    }

    fun sendCommand(rawInput: String, fromVoice: Boolean = false) {
        val currentMemories = (memoriesState.value as? UiState.Success)?.data
        val recentMsgs = (messagesState.value as? UiState.Success)?.data
        runtime.sendCommand(
            rawInput = rawInput,
            fromVoice = fromVoice,
            cachedMemories = currentMemories,
            cachedMessages = recentMsgs,
        )
    }

    fun generateImage(prompt: String, switchToStudio: Boolean = false) {
        val clean = prompt.trim()
        if (clean.isEmpty()) return
        if (switchToStudio) {
            _activeSection.value = JaniNavSection.AI_TOOLS
        }
        viewModelScope.launch {
            _imageGenState.value = ImageGenUiState.Loading
            runtime.setStatusBanner("SYNTHESIZING HOLOGRAPHIC IMAGE...")
            try {
                val bitmap = aiRepository.generateImage(clean, settings.value.customApiKey)
                _imageGenState.value = ImageGenUiState.Success(bitmap, clean)
                repository.logActivity(currentUserId, "Generated image: ${clean.take(45)}", ActivityCategory.IMAGE)
                runtime.setStatusBanner("IMAGE SYNTHESIS COMPLETE")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Image generation failed", e)
                _imageGenState.value = ImageGenUiState.Error(runtime.formatAiError(e, settings.value.customApiKey))
                runtime.setStatusBanner("IMAGE SYNTHESIS FAILED")
            }
        }
    }

    fun runAiTool(mode: String, inputText: String) {
        val clean = inputText.trim()
        if (clean.isEmpty()) return
        val prompt = when (mode) {
            "translate" -> "Detect the language and translate the following text clearly into English, Urdu (Roman Urdu + script), and Hindi:\n\n$clean"
            "summarize" -> "Provide a crisp executive summary with key bullet points (matching the input language):\n\n$clean"
            else -> "Create a clean architectural blueprint, structured project plan, or working code outline for:\n\n$clean"
        }
        viewModelScope.launch {
            _toolUiState.value = ToolUiState.Loading
            try {
                val full = aiRepository.runToolStream(prompt, settings.value.customApiKey) { partial ->
                    _toolUiState.value = ToolUiState.Streaming(partial)
                }
                if (full.isNotBlank()) {
                    _toolUiState.value = ToolUiState.Success(full)
                    repository.logActivity(currentUserId, "AI Tool ($mode) completed", ActivityCategory.AI)
                } else {
                    _toolUiState.value = ToolUiState.Error("Model returned empty output.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI Tool failed", e)
                _toolUiState.value = ToolUiState.Error(runtime.formatAiError(e, settings.value.customApiKey))
            }
        }
    }

    fun addManualMemory(content: String, category: MemoryCategory) {
        viewModelScope.launch {
            val res = repository.addMemory(currentUserId, content, category, source = "manual")
            if (res.isSuccess) {
                repository.logActivity(currentUserId, "Saved memory: ${content.take(45)}", ActivityCategory.MEMORY)
            } else {
                runtime.setAiError(res.exceptionOrNull()?.localizedMessage ?: "Failed to save memory.")
            }
        }
    }

    fun deleteMemory(memoryId: String) {
        viewModelScope.launch {
            repository.deleteMemory(currentUserId, memoryId)
        }
    }

    fun clearChatHistory() {
        viewModelScope.launch {
            repository.clearConversation(currentUserId)
            repository.logActivity(currentUserId, "Conversation history cleared", ActivityCategory.AI)
        }
    }

    fun openDeviceApp(app: InstalledAppInfo) {
        val outcome = actionExecutor.execute(DeviceActionType.OPEN_APP, app.label, installedApps.value)
        viewModelScope.launch {
            repository.logActivity(currentUserId, outcome.summary, ActivityCategory.SYSTEM)
        }
    }

    fun openSettingsPanel(panel: String) {
        val outcome = actionExecutor.openSettings(panel)
        viewModelScope.launch {
            repository.logActivity(currentUserId, outcome.summary, ActivityCategory.SYSTEM)
        }
    }

    fun runGlobalAction(actionName: String) {
        val outcome = actionExecutor.executeGlobalAction(actionName)
        if (!outcome.executed) {
            runtime.setAiError(outcome.summary)
        }
        viewModelScope.launch {
            repository.logActivity(currentUserId, outcome.summary, ActivityCategory.SYSTEM)
        }
    }

    fun runQuickDeviceAction(actionType: DeviceActionType, target: String) {
        val outcome = actionExecutor.execute(actionType, target, installedApps.value)
        if (!outcome.executed) {
            runtime.setAiError(outcome.summary)
        } else if (outcome.summary.isNotBlank()) {
            runtime.setStatusBanner(outcome.summary.uppercase())
        }
        if (outcome.summary.isNotBlank()) {
            viewModelScope.launch {
                repository.logActivity(currentUserId, outcome.summary, ActivityCategory.SYSTEM)
            }
        }
    }

    fun searchWeb(query: String) {
        val outcome = actionExecutor.searchWeb(query)
        viewModelScope.launch {
            repository.logActivity(currentUserId, outcome.summary, ActivityCategory.SYSTEM)
        }
    }

    fun addPickedFile(context: Context, uri: Uri) {
        val cr = context.contentResolver
        var name = uri.lastPathSegment ?: "Document"
        var sizeStr = "Unknown size"
        try {
            cr.query(uri, null, null, null, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        val bytes = cursor.getLong(sizeIdx)
                        sizeStr = when {
                            bytes >= 1_048_576 -> String.format("%.1f MB", bytes / 1_048_576f)
                            bytes >= 1_024 -> String.format("%.1f KB", bytes / 1_024f)
                            else -> "$bytes B"
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        val mime = cr.getType(uri) ?: "application/octet-stream"
        val item = PickedFileItem(uri, name, sizeStr, mime)
        _pickedFiles.value = listOf(item) + _pickedFiles.value.filterNot { it.uri == uri }
        viewModelScope.launch {
            repository.logActivity(currentUserId, "Accessed file: ${name.take(40)}", ActivityCategory.SYSTEM)
        }
    }

    fun openPickedFile(context: Context, item: PickedFileItem) {
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(item.uri, item.mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            runtime.setAiError("No installed app can open ${item.name}.")
        }
    }

    fun updateCustomApiKey(key: String) {
        val clean = JaniAiRepository.sanitizeApiKey(key)
        viewModelScope.launch {
            preferences.setCustomApiKey(clean)
            if (clean.isBlank()) {
                _apiKeyTestState.value = ApiKeyTestState.Idle
                repository.logActivity(currentUserId, "Switched to built-in Firebase AI Logic", ActivityCategory.SYSTEM)
            } else {
                _apiKeyTestState.value = ApiKeyTestState.Testing
                val verify = aiRepository.testCustomApiKey(clean)
                _apiKeyTestState.value = verify.fold(
                    onSuccess = { msg -> ApiKeyTestState.Success(msg) },
                    onFailure = { err -> ApiKeyTestState.Error(err.localizedMessage ?: "Invalid API key.") }
                )
                repository.logActivity(currentUserId, "Free Gemini API key saved & verified", ActivityCategory.SYSTEM)
            }
        }
    }

    fun testCustomApiKey(key: String) {
        val clean = JaniAiRepository.sanitizeApiKey(key)
        if (clean.isBlank()) {
            _apiKeyTestState.value = ApiKeyTestState.Error("Paste your free Gemini API key from aistudio.google.com first.")
            return
        }
        viewModelScope.launch {
            _apiKeyTestState.value = ApiKeyTestState.Testing
            val verify = aiRepository.testCustomApiKey(clean)
            _apiKeyTestState.value = verify.fold(
                onSuccess = { msg -> ApiKeyTestState.Success(msg) },
                onFailure = { err -> ApiKeyTestState.Error(err.localizedMessage ?: "API key test failed.") }
            )
        }
    }

    fun updateVoiceAutoSpeak(enabled: Boolean) {
        viewModelScope.launch { preferences.setVoiceAutoSpeak(enabled) }
    }

    fun updateLockScreenMode(enabled: Boolean) {
        viewModelScope.launch { preferences.setLockScreenMode(enabled) }
    }

    fun updateWakeWordOnly(enabled: Boolean) {
        viewModelScope.launch { preferences.setWakeWordOnly(enabled) }
    }

    fun updateVoiceGender(gender: String, announce: Boolean = false) {
        runtime.setVoiceGender(gender, announce = announce)
    }

    fun updateVoiceVerificationEnabled(enabled: Boolean) {
        if (enabled && !settings.value.ownerVoiceEnrolled) {
            runtime.startOwnerVoiceEnrollment()
            return
        }
        viewModelScope.launch {
            preferences.setVoiceVerificationEnabled(enabled)
            val label = if (enabled) "Owner Voice Lock activated" else "Owner Voice Lock unlocked"
            repository.logActivity(currentUserId, label, ActivityCategory.VOICE)
        }
    }

    fun updateSmartNoiseFilter(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setSmartNoiseFilterEnabled(enabled)
            val label = if (enabled) "Clean Brain noise filter enabled" else "Clean Brain noise filter disabled"
            repository.logActivity(currentUserId, label, ActivityCategory.VOICE)
        }
    }

    fun startOwnerVoiceEnrollment() {
        runtime.startOwnerVoiceEnrollment()
    }

    fun testOwnerVoiceMatch() {
        runtime.testOwnerVoiceMatch()
    }

    fun clearOwnerVoice() {
        runtime.clearOwnerVoice()
    }

    fun dismissVoiceVerifyMessage() {
        runtime.dismissVoiceVerifyMessage()
    }

    fun updatePersistentService(context: Context, enabled: Boolean) {
        viewModelScope.launch {
            preferences.setPersistentServiceEnabled(enabled)
            if (enabled) {
                runtime.startAlwaysOnListening(startForegroundService = true)
                repository.logActivity(currentUserId, "Always-Active Background Listening enabled", ActivityCategory.SYSTEM)
            } else {
                runtime.stopAlwaysOnListening(stopForegroundService = true)
                repository.logActivity(currentUserId, "Always-Active Background Listening stopped", ActivityCategory.SYSTEM)
            }
        }
    }

    fun updatePreferredLanguage(lang: String) {
        viewModelScope.launch {
            preferences.setPreferredLanguage(lang)
            repository.updatePreferredLanguage(currentUserId, lang)
        }
    }

    fun dismissError() {
        runtime.dismissError()
    }

    override fun onCleared() {
        super.onCleared()
        runtime.onImageRequestListener = null
    }
}
