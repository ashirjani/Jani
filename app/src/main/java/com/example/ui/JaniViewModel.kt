package com.example.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.DeviceActionType
import com.example.data.ai.JaniAiRepository
import com.example.data.firestore.JaniRepository
import com.example.data.model.ActivityCategory
import com.example.data.model.ActivityLog
import com.example.data.model.ChatMessage
import com.example.data.model.MemoryCategory
import com.example.data.model.MemoryItem
import com.example.data.prefs.JaniPreferences
import com.example.data.prefs.JaniSettingsState
import com.example.data.system.DeviceActionExecutor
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

data class PickedFileItem(
    val uri: Uri,
    val name: String,
    val sizeLabel: String,
    val mimeType: String,
)

class JaniViewModel(
    private val repository: JaniRepository,
    private val aiRepository: JaniAiRepository,
    private val preferences: JaniPreferences,
    private val telemetryProvider: DeviceTelemetryProvider,
    private val actionExecutor: DeviceActionExecutor,
    val voiceEngine: JaniVoiceEngine,
    private val currentUserId: String,
    val userEmail: String,
    val userDisplayName: String,
    val userPhotoUrl: String?,
) : ViewModel() {

    private val _activeSection = MutableStateFlow(JaniNavSection.HOME)
    val activeSection: StateFlow<JaniNavSection> = _activeSection.asStateFlow()

    private val _telemetry = MutableStateFlow(telemetryProvider.readTelemetry())
    val telemetry: StateFlow<SystemTelemetry> = _telemetry.asStateFlow()

    private val _weather = MutableStateFlow(WeatherSnapshot())
    val weather: StateFlow<WeatherSnapshot> = _weather.asStateFlow()

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppInfo>> = _installedApps.asStateFlow()

    private val _pickedFiles = MutableStateFlow<List<PickedFileItem>>(emptyList())
    val pickedFiles: StateFlow<List<PickedFileItem>> = _pickedFiles.asStateFlow()

    private val _aiProcessing = MutableStateFlow(false)
    val aiProcessing: StateFlow<Boolean> = _aiProcessing.asStateFlow()

    private val _statusBanner = MutableStateFlow("READY FOR YOUR COMMAND...")
    val statusBanner: StateFlow<String> = _statusBanner.asStateFlow()

    private val _aiError = MutableStateFlow<String?>(null)
    val aiError: StateFlow<String?> = _aiError.asStateFlow()

    private val _imageGenState = MutableStateFlow<ImageGenUiState>(ImageGenUiState.Idle)
    val imageGenState: StateFlow<ImageGenUiState> = _imageGenState.asStateFlow()

    private val _toolUiState = MutableStateFlow<ToolUiState>(ToolUiState.Idle)
    val toolUiState: StateFlow<ToolUiState> = _toolUiState.asStateFlow()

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
        refreshInstalledApps()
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
            _weather.value = telemetryProvider.fetchLiveWeather()
        }
    }

    fun refreshInstalledApps() {
        viewModelScope.launch(Dispatchers.IO) {
            _installedApps.value = telemetryProvider.getInstalledLaunchableApps()
        }
    }

    fun selectSection(section: JaniNavSection) {
        _activeSection.value = section
    }

    fun toggleVoiceListening() {
        if (voiceEngine.isListening.value) {
            voiceEngine.stopListening()
            _statusBanner.value = "READY FOR YOUR COMMAND..."
        } else {
            _statusBanner.value = "LISTENING..."
            voiceEngine.startListening(settings.value.preferredLanguage) { spokenText ->
                sendCommand(spokenText, fromVoice = true)
            }
        }
    }

    fun sendCommand(rawInput: String, fromVoice: Boolean = false) {
        val input = rawInput.trim()
        if (input.isEmpty() || _aiProcessing.value) return

        viewModelScope.launch {
            _aiProcessing.value = true
            _aiError.value = null
            _statusBanner.value = "PROCESSING NEURAL REQUEST..."

            repository.addMessage(currentUserId, role = "user", text = input)
            if (fromVoice) {
                repository.logActivity(currentUserId, "Voice command: ${input.take(60)}", ActivityCategory.VOICE)
            }

            try {
                val currentMemories = (memoriesState.value as? UiState.Success)?.data ?: emptyList()
                val recentMsgs = (messagesState.value as? UiState.Success)?.data ?: emptyList()
                val appNames = _installedApps.value.map { it.label }

                val result = aiRepository.askAssistant(
                    userMessage = input,
                    userEmail = userEmail,
                    memories = currentMemories,
                    recentMessages = recentMsgs,
                    installedAppNames = appNames,
                    accessibilityEnabled = accessibilityConnected.value,
                    preferredLanguage = settings.value.preferredLanguage,
                    customApiKey = settings.value.customApiKey,
                )

                var actionNote: String? = null
                var generatedImage = false

                if (!result.memoryToSave.isNullOrBlank()) {
                    repository.addMemory(
                        userId = currentUserId,
                        content = result.memoryToSave,
                        category = result.memoryCategory,
                        source = if (fromVoice) "voice" else "chat",
                    )
                    repository.logActivity(
                        currentUserId,
                        "Memory stored: ${result.memoryToSave.take(50)}",
                        ActivityCategory.MEMORY
                    )
                }

                if (result.actionType == DeviceActionType.GENERATE_IMAGE) {
                    generatedImage = true
                    val imgPrompt = result.actionTarget ?: input
                    actionNote = "Generating visual: ${imgPrompt.take(80)}"
                    generateImage(imgPrompt, switchToStudio = true)
                } else if (result.actionType != DeviceActionType.NONE) {
                    val outcome = actionExecutor.execute(
                        actionType = result.actionType,
                        target = result.actionTarget,
                        installedApps = _installedApps.value,
                    )
                    actionNote = outcome.summary
                    if (outcome.summary.isNotBlank()) {
                        repository.logActivity(currentUserId, outcome.summary, ActivityCategory.SYSTEM)
                    }
                }

                repository.addMessage(
                    userId = currentUserId,
                    role = "model",
                    text = result.reply,
                    actionTaken = actionNote,
                    hasGeneratedImage = generatedImage,
                )

                if (settings.value.voiceAutoSpeak) {
                    voiceEngine.speak(result.reply, result.detectedLanguage)
                }
                _statusBanner.value = "READY FOR YOUR COMMAND..."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI command failed", e)
                val msg = e.localizedMessage ?: "Failed to connect to Gemini AI."
                _aiError.value = msg
                _statusBanner.value = "AI LINK INTERRUPTED"
            } finally {
                _aiProcessing.value = false
            }
        }
    }

    fun generateImage(prompt: String, switchToStudio: Boolean = false) {
        val clean = prompt.trim()
        if (clean.isEmpty()) return
        if (switchToStudio) {
            _activeSection.value = JaniNavSection.AI_TOOLS
        }
        viewModelScope.launch {
            _imageGenState.value = ImageGenUiState.Loading
            _statusBanner.value = "SYNTHESIZING HOLOGRAPHIC IMAGE..."
            try {
                val bitmap = aiRepository.generateImage(clean)
                _imageGenState.value = ImageGenUiState.Success(bitmap, clean)
                repository.logActivity(currentUserId, "Generated image: ${clean.take(45)}", ActivityCategory.IMAGE)
                _statusBanner.value = "IMAGE SYNTHESIS COMPLETE"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Image generation failed", e)
                _imageGenState.value = ImageGenUiState.Error(e.localizedMessage ?: "Image generation failed.")
                _statusBanner.value = "IMAGE SYNTHESIS FAILED"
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
                val full = aiRepository.runToolStream(prompt) { partial ->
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
                _toolUiState.value = ToolUiState.Error(e.localizedMessage ?: "AI Tool failed.")
            }
        }
    }

    fun addManualMemory(content: String, category: MemoryCategory) {
        viewModelScope.launch {
            val res = repository.addMemory(currentUserId, content, category, source = "manual")
            if (res.isSuccess) {
                repository.logActivity(currentUserId, "Saved memory: ${content.take(45)}", ActivityCategory.MEMORY)
            } else {
                _aiError.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to save memory."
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
        val outcome = actionExecutor.execute(DeviceActionType.OPEN_APP, app.label, _installedApps.value)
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
            _aiError.value = outcome.summary
        }
        viewModelScope.launch {
            repository.logActivity(currentUserId, outcome.summary, ActivityCategory.SYSTEM)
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
            _aiError.value = "No installed app can open ${item.name}."
        }
    }

    fun updateCustomApiKey(key: String) {
        viewModelScope.launch {
            preferences.setCustomApiKey(key)
            repository.logActivity(
                currentUserId,
                if (key.isBlank()) "Switched to built-in Firebase AI Logic" else "Custom Gemini API key updated",
                ActivityCategory.SYSTEM
            )
        }
    }

    fun updateVoiceAutoSpeak(enabled: Boolean) {
        viewModelScope.launch { preferences.setVoiceAutoSpeak(enabled) }
    }

    fun updateLockScreenMode(enabled: Boolean) {
        viewModelScope.launch { preferences.setLockScreenMode(enabled) }
    }

    fun updatePersistentService(context: Context, enabled: Boolean) {
        viewModelScope.launch {
            preferences.setPersistentServiceEnabled(enabled)
            if (enabled) {
                JaniAssistantService.start(context)
                repository.logActivity(currentUserId, "Always-Active Background Mode enabled", ActivityCategory.SYSTEM)
            } else {
                JaniAssistantService.stop(context)
                repository.logActivity(currentUserId, "Always-Active Background Mode stopped", ActivityCategory.SYSTEM)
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
        _aiError.value = null
    }

    override fun onCleared() {
        super.onCleared()
        voiceEngine.release()
    }
}
