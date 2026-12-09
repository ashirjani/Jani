package com.example.ui.dashboard

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.model.ChatMessage
import com.example.ui.JaniNavSection
import com.example.ui.JaniViewModel
import com.example.ui.UiState
import com.example.ui.auth.signOutUser
import com.example.ui.components.AiCoreCard
import com.example.ui.components.AnimatedHolographicCore
import com.example.ui.components.ClockWeatherCard
import com.example.ui.components.HexBadgeJ
import com.example.ui.components.HexBannerShape
import com.example.ui.components.HoloPanel
import com.example.ui.components.HolographicBackdrop
import com.example.ui.components.HolographicGlobe
import com.example.ui.components.HolographicWaveformBar
import com.example.ui.components.QuickActionsCard
import com.example.ui.components.RecentActivityCard
import com.example.ui.components.SystemStatusCard
import com.example.ui.components.VoiceGenderTogglePill
import com.example.ui.components.VoiceVerifyBadgeChip
import com.example.ui.theme.DangerRed
import com.example.ui.theme.DeepPanel
import com.example.ui.theme.GlassPanelLight
import com.example.ui.theme.HudBlue
import com.example.ui.theme.HudCyan
import com.example.ui.theme.HudCyanDim
import com.example.ui.theme.NeonIce
import com.example.ui.theme.PulseGreen
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.VoidBlack

@Composable
fun JaniDashboardScreen(
    viewModel: JaniViewModel,
    initialOpenVoice: Boolean = false,
    onLockScreenPreferenceChanged: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember { CredentialManager.create(context) }

    val activeSection by viewModel.activeSection.collectAsStateWithLifecycle()
    val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
    val weather by viewModel.weather.collectAsStateWithLifecycle()
    val installedApps by viewModel.installedApps.collectAsStateWithLifecycle()
    val pickedFiles by viewModel.pickedFiles.collectAsStateWithLifecycle()
    val aiProcessing by viewModel.aiProcessing.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()
    val aiError by viewModel.aiError.collectAsStateWithLifecycle()
    val imageGenState by viewModel.imageGenState.collectAsStateWithLifecycle()
    val toolUiState by viewModel.toolUiState.collectAsStateWithLifecycle()
    val apiKeyTestState by viewModel.apiKeyTestState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val accessibilityConnected by viewModel.accessibilityConnected.collectAsStateWithLifecycle()
    val serviceRunning by viewModel.serviceRunning.collectAsStateWithLifecycle()

    val memoriesState by viewModel.memoriesState.collectAsStateWithLifecycle()
    val messagesState by viewModel.messagesState.collectAsStateWithLifecycle()
    val activitiesState by viewModel.activitiesState.collectAsStateWithLifecycle()

    val isListening by viewModel.voiceEngine.isListening.collectAsStateWithLifecycle()
    val continuousMode by viewModel.voiceEngine.continuousMode.collectAsStateWithLifecycle()
    val isArmed by viewModel.isArmed.collectAsStateWithLifecycle()
    val isSpeaking by viewModel.voiceEngine.isSpeaking.collectAsStateWithLifecycle()
    val rmsLevel by viewModel.voiceEngine.rmsLevel.collectAsStateWithLifecycle()
    val partialTranscript by viewModel.voiceEngine.partialTranscript.collectAsStateWithLifecycle()
    val voiceError by viewModel.voiceEngine.voiceError.collectAsStateWithLifecycle()
    val voiceVerifyState by viewModel.voiceVerifyState.collectAsStateWithLifecycle()

    var commandDraft by remember { mutableStateOf("") }
    var permissionTick by remember { mutableIntStateOf(0) }
    var pendingMicAction by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(settings.lockScreenMode) {
        onLockScreenPreferenceChanged(settings.lockScreenMode)
    }

    LaunchedEffect(settings.persistentServiceEnabled) {
        if (settings.persistentServiceEnabled &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) {
            viewModel.updatePersistentService(context, true)
        }
    }

    val micGranted = remember(permissionTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
    val notifGranted = remember(permissionTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
    val locationGranted = remember(permissionTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionTick++
        val pending = pendingMicAction
        pendingMicAction = null
        if (granted) {
            when (pending) {
                "enroll" -> viewModel.startOwnerVoiceEnrollment()
                "test" -> viewModel.testOwnerVoiceMatch()
                else -> viewModel.toggleVoiceListening()
            }
        }
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionTick++
        if (granted && micGranted) {
            viewModel.updatePersistentService(context, true)
        }
    }
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionTick++
        if (granted) {
            viewModel.refreshWeather()
        }
    }

    fun triggerVoiceWithPermission() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            viewModel.toggleVoiceListening()
        } else {
            pendingMicAction = "listen"
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun triggerEnrollmentWithPermission() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            viewModel.startOwnerVoiceEnrollment()
        } else {
            pendingMicAction = "enroll"
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun triggerVoiceTestWithPermission() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            viewModel.testOwnerVoiceMatch()
        } else {
            pendingMicAction = "test"
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun togglePersistentServiceWithPermissions(enable: Boolean) {
        if (!enable) {
            viewModel.updatePersistentService(context, false)
            return
        }
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val hasNotif = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (!hasNotif) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        viewModel.updatePersistentService(context, true)
    }

    LaunchedEffect(initialOpenVoice) {
        if (initialOpenVoice) {
            viewModel.selectSection(JaniNavSection.VOICE)
        }
    }

    BackHandler(enabled = activeSection != JaniNavSection.HOME) {
        viewModel.selectSection(JaniNavSection.HOME)
    }

    val activitiesList = (activitiesState as? UiState.Success)?.data ?: emptyList()
    val latestReply: ChatMessage? = (messagesState as? UiState.Success)?.data?.lastOrNull { it.role == "model" }

    val activeError = aiError ?: voiceError

    HolographicBackdrop {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            val isWideHud = maxWidth >= 760.dp

            if (isWideHud) {
                // EXACT 3-COLUMN FUTURISTIC HOLOGRAPHIC DASHBOARD (Landscape / Tablet)
                Column(modifier = Modifier.fillMaxSize()) {
                    HudTopHeader(
                        userEmail = viewModel.userEmail,
                        onOpenAccount = { viewModel.selectSection(JaniNavSection.SETTINGS) },
                        isCompact = false
                    )

                    if (!activeError.isNullOrBlank()) {
                        ErrorBanner(
                            message = activeError,
                            onOpenSettings = { viewModel.selectSection(JaniNavSection.SETTINGS) },
                            onDismiss = { viewModel.dismissError() }
                        )
                    }

                    Spacer(Modifier.height(6.dp))

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // LEFT COLUMN: Navigation + System Status + Globe + AI Core
                        Column(
                            modifier = Modifier
                                .weight(0.27f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HoloPanel {
                                JaniNavSection.entries.forEach { section ->
                                    SidebarMenuItem(
                                        section = section,
                                        selected = activeSection == section,
                                        onClick = { viewModel.selectSection(section) }
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Voice", style = MaterialTheme.typography.labelMedium, color = NeonIce)
                                    VoiceGenderTogglePill(
                                        voiceGender = settings.voiceGender,
                                        onSelectGender = { viewModel.updateVoiceGender(it, announce = true) }
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                VoiceVerifyBadgeChip(
                                    isEnrolled = settings.ownerVoiceEnrolled,
                                    lockEnabled = settings.voiceVerificationEnabled,
                                    onClick = { viewModel.selectSection(JaniNavSection.SETTINGS) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            SystemStatusCard(telemetry = telemetry)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                HolographicGlobe(modifier = Modifier.weight(0.45f))
                                AiCoreCard(
                                    usingCustomKey = settings.customApiKey.isNotBlank(),
                                    isProcessing = aiProcessing,
                                    modifier = Modifier.weight(0.55f)
                                )
                            }
                        }

                        // CENTER COLUMN: Holographic Core / Active Module + Command Bar + Waveform
                        Column(
                            modifier = Modifier
                                .weight(0.46f)
                                .fillMaxHeight(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState()),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                if (activeSection == JaniNavSection.HOME) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        AnimatedHolographicCore(
                                            isListening = isListening || continuousMode,
                                            isProcessing = aiProcessing,
                                            isSpeaking = isSpeaking,
                                            avatarSize = 185.dp
                                        )
                                        if ((isListening || continuousMode) && partialTranscript.isNotBlank()) {
                                            HoloPanel(modifier = Modifier.fillMaxWidth()) {
                                                Text("Hearing: $partialTranscript", color = PulseGreen, style = MaterialTheme.typography.bodyMedium)
                                            }
                                        } else if (latestReply != null) {
                                            HoloPanel(title = "JANI AI Response", modifier = Modifier.fillMaxWidth()) {
                                                Text(
                                                    text = latestReply.text,
                                                    color = TextPrimary,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    maxLines = 4,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                } else {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
                                        ) {
                                            TextButton(onClick = { viewModel.selectSection(JaniNavSection.HOME) }) {
                                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = HudCyan)
                                                Spacer(Modifier.width(4.dp))
                                                Text("Core HUD", color = HudCyan)
                                            }
                                            Text(activeSection.title.uppercase(), style = MaterialTheme.typography.labelLarge, color = NeonIce)
                                        }
                                        ActiveModuleBody(
                                            section = activeSection,
                                            viewModel = viewModel,
                                            micGranted = micGranted,
                                            notifGranted = notifGranted,
                                            locationGranted = locationGranted,
                                            accessibilityConnected = accessibilityConnected,
                                            serviceRunning = serviceRunning,
                                            installedApps = installedApps,
                                            pickedFiles = pickedFiles,
                                            memoriesState = memoriesState,
                                            messagesState = messagesState,
                                            imageGenState = imageGenState,
                                            toolUiState = toolUiState,
                                            apiKeyTestState = apiKeyTestState,
                                            voiceVerifyState = voiceVerifyState,
                                            settings = settings,
                                            isProcessing = aiProcessing,
                                            onRequestMic = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                            onRequestNotif = {
                                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                                }
                                            },
                                            onRequestLocation = { locationLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION) },
                                            onToggleService = ::togglePersistentServiceWithPermissions,
                                            onToggleVoiceVerification = { enabled ->
                                                if (enabled && !settings.ownerVoiceEnrolled) {
                                                    triggerEnrollmentWithPermission()
                                                } else {
                                                    viewModel.updateVoiceVerificationEnabled(enabled)
                                                }
                                            },
                                            onStartVoiceEnrollment = ::triggerEnrollmentWithPermission,
                                            onTestVoiceMatch = ::triggerVoiceTestWithPermission,
                                            onSignOut = {
                                                signOutUser(credentialManager, scope)
                                            }
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.height(6.dp))
                            CommandInputBar(
                                value = commandDraft,
                                onValueChange = { commandDraft = it },
                                onSend = {
                                    val txt = commandDraft
                                    commandDraft = ""
                                    viewModel.sendCommand(txt, fromVoice = false)
                                },
                                enabled = !aiProcessing
                            )
                            Spacer(Modifier.height(6.dp))
                            HolographicWaveformBar(
                                isListening = isListening,
                                continuousMode = continuousMode,
                                isArmed = isArmed,
                                isSpeaking = isSpeaking,
                                isProcessing = aiProcessing,
                                rmsLevel = rmsLevel,
                                statusBanner = statusBanner,
                                onMicClick = ::triggerVoiceWithPermission,
                                onStopSpeechClick = { viewModel.voiceEngine.stopSpeaking() }
                            )
                        }

                        // RIGHT COLUMN: Clock & Weather + Recent Activity + Quick Actions + Command Ready
                        Column(
                            modifier = Modifier
                                .weight(0.27f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ClockWeatherCard(weather = weather, onRefreshWeather = { viewModel.refreshWeather() })
                            RecentActivityCard(activities = activitiesList)
                            QuickActionsCard(
                                onStartVoice = ::triggerVoiceWithPermission,
                                onOpenVoiceChat = { viewModel.selectSection(JaniNavSection.VOICE) },
                                onSearchWeb = { viewModel.searchWeb("latest technology news") },
                                onOpenSystemControl = { viewModel.selectSection(JaniNavSection.SYSTEM) }
                            )
                            HoloPanel(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = statusBanner,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = HudCyan
                                )
                            }
                        }
                    }
                }
            } else {
                // PORTRAIT PHONE HOLOGRAPHIC DASHBOARD (Preserves exact aesthetics & every module cleanly)
                Column(modifier = Modifier.fillMaxSize()) {
                    HudTopHeader(
                        userEmail = viewModel.userEmail,
                        onOpenAccount = { viewModel.selectSection(JaniNavSection.SETTINGS) },
                        isCompact = true
                    )

                    Spacer(Modifier.height(6.dp))

                    // Horizontal HUD Nav Strip
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        JaniNavSection.entries.forEach { section ->
                            CompactNavChip(
                                section = section,
                                selected = activeSection == section,
                                onClick = { viewModel.selectSection(section) }
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))

                    // Voice Verify Lock + Male/Female Persona Strip
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        VoiceVerifyBadgeChip(
                            isEnrolled = settings.ownerVoiceEnrolled,
                            lockEnabled = settings.voiceVerificationEnabled,
                            onClick = { viewModel.selectSection(JaniNavSection.SETTINGS) }
                        )
                        VoiceGenderTogglePill(
                            voiceGender = settings.voiceGender,
                            onSelectGender = { viewModel.updateVoiceGender(it, announce = true) }
                        )
                    }

                    if (!activeError.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        ErrorBanner(
                            message = activeError,
                            onOpenSettings = { viewModel.selectSection(JaniNavSection.SETTINGS) },
                            onDismiss = { viewModel.dismissError() }
                        )
                    }

                    Spacer(Modifier.height(8.dp))

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (activeSection == JaniNavSection.HOME) {
                            AnimatedHolographicCore(
                                isListening = isListening || continuousMode,
                                isProcessing = aiProcessing,
                                isSpeaking = isSpeaking,
                                avatarSize = 158.dp
                            )

                            if ((isListening || continuousMode) && partialTranscript.isNotBlank()) {
                                HoloPanel(modifier = Modifier.fillMaxWidth()) {
                                    Text("Hearing: $partialTranscript", color = PulseGreen, style = MaterialTheme.typography.bodyMedium)
                                }
                            } else if (latestReply != null) {
                                HoloPanel(title = "JANI AI Response", modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        text = latestReply.text,
                                        color = TextPrimary,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 5,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            ClockWeatherCard(
                                weather = weather,
                                onRefreshWeather = { viewModel.refreshWeather() },
                                modifier = Modifier.fillMaxWidth()
                            )

                            AiCoreCard(
                                usingCustomKey = settings.customApiKey.isNotBlank(),
                                isProcessing = aiProcessing,
                                modifier = Modifier.fillMaxWidth()
                            )

                            SystemStatusCard(
                                telemetry = telemetry,
                                modifier = Modifier.fillMaxWidth()
                            )

                            QuickActionsCard(
                                onStartVoice = ::triggerVoiceWithPermission,
                                onOpenVoiceChat = { viewModel.selectSection(JaniNavSection.VOICE) },
                                onSearchWeb = { viewModel.searchWeb("latest technology news") },
                                onOpenSystemControl = { viewModel.selectSection(JaniNavSection.SYSTEM) },
                                modifier = Modifier.fillMaxWidth()
                            )

                            RecentActivityCard(
                                activities = activitiesList,
                                modifier = Modifier.fillMaxWidth()
                            )

                            HolographicGlobe()
                        } else {
                            ActiveModuleBody(
                                section = activeSection,
                                viewModel = viewModel,
                                micGranted = micGranted,
                                notifGranted = notifGranted,
                                locationGranted = locationGranted,
                                accessibilityConnected = accessibilityConnected,
                                serviceRunning = serviceRunning,
                                installedApps = installedApps,
                                pickedFiles = pickedFiles,
                                memoriesState = memoriesState,
                                messagesState = messagesState,
                                imageGenState = imageGenState,
                                toolUiState = toolUiState,
                                apiKeyTestState = apiKeyTestState,
                                voiceVerifyState = voiceVerifyState,
                                settings = settings,
                                isProcessing = aiProcessing,
                                onRequestMic = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                onRequestNotif = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                },
                                onRequestLocation = { locationLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION) },
                                onToggleService = ::togglePersistentServiceWithPermissions,
                                onToggleVoiceVerification = { enabled ->
                                    if (enabled && !settings.ownerVoiceEnrolled) {
                                        triggerEnrollmentWithPermission()
                                    } else {
                                        viewModel.updateVoiceVerificationEnabled(enabled)
                                    }
                                },
                                onStartVoiceEnrollment = ::triggerEnrollmentWithPermission,
                                onTestVoiceMatch = ::triggerVoiceTestWithPermission,
                                onSignOut = {
                                    signOutUser(credentialManager, scope)
                                }
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    CommandInputBar(
                        value = commandDraft,
                        onValueChange = { commandDraft = it },
                        onSend = {
                            val txt = commandDraft
                            commandDraft = ""
                            viewModel.sendCommand(txt, fromVoice = false)
                        },
                        enabled = !aiProcessing
                    )
                    Spacer(Modifier.height(6.dp))
                    HolographicWaveformBar(
                        isListening = isListening,
                        continuousMode = continuousMode,
                        isArmed = isArmed,
                        isSpeaking = isSpeaking,
                        isProcessing = aiProcessing,
                        rmsLevel = rmsLevel,
                        statusBanner = statusBanner,
                        onMicClick = ::triggerVoiceWithPermission,
                        onStopSpeechClick = { viewModel.voiceEngine.stopSpeaking() }
                    )
                }
            }
        }
    }
}

@Composable
private fun ActiveModuleBody(
    section: JaniNavSection,
    viewModel: JaniViewModel,
    micGranted: Boolean,
    notifGranted: Boolean,
    locationGranted: Boolean,
    accessibilityConnected: Boolean,
    serviceRunning: Boolean,
    installedApps: List<com.example.data.system.InstalledAppInfo>,
    pickedFiles: List<com.example.ui.PickedFileItem>,
    memoriesState: UiState<List<com.example.data.model.MemoryItem>>,
    messagesState: UiState<List<ChatMessage>>,
    imageGenState: com.example.ui.ImageGenUiState,
    toolUiState: com.example.ui.ToolUiState,
    apiKeyTestState: com.example.ui.ApiKeyTestState,
    voiceVerifyState: com.example.core.VoiceVerifyUiState,
    settings: com.example.data.prefs.JaniSettingsState,
    isProcessing: Boolean,
    onRequestMic: () -> Unit,
    onRequestNotif: () -> Unit,
    onRequestLocation: () -> Unit,
    onToggleService: (Boolean) -> Unit,
    onToggleVoiceVerification: (Boolean) -> Unit,
    onStartVoiceEnrollment: () -> Unit,
    onTestVoiceMatch: () -> Unit,
    onSignOut: () -> Unit,
) {
    val context = LocalContext.current
    when (section) {
        JaniNavSection.HOME -> {}
        JaniNavSection.VOICE -> {
            VoiceAssistantPanel(
                messagesState = messagesState,
                memoriesState = memoriesState,
                userEmail = viewModel.userEmail,
                isProcessing = isProcessing,
                onSendPrompt = { viewModel.sendCommand(it) },
                onAddManualMemory = { text, cat -> viewModel.addManualMemory(text, cat) },
                onDeleteMemory = { viewModel.deleteMemory(it) },
                onClearChat = { viewModel.clearChatHistory() },
                onOpenImageStudio = { viewModel.selectSection(JaniNavSection.AI_TOOLS) },
            )
        }
        JaniNavSection.SYSTEM -> {
            SystemControlPanel(
                micGranted = micGranted,
                notifGranted = notifGranted,
                locationGranted = locationGranted,
                accessibilityConnected = accessibilityConnected,
                serviceRunning = serviceRunning,
                installedApps = installedApps,
                onRequestMic = onRequestMic,
                onRequestNotif = onRequestNotif,
                onRequestLocation = onRequestLocation,
                onOpenSettingsPanel = { viewModel.openSettingsPanel(it) },
                onGlobalAction = { viewModel.runGlobalAction(it) },
                onQuickDeviceAction = { act, tgt -> viewModel.runQuickDeviceAction(act, tgt) },
                onLaunchApp = { viewModel.openDeviceApp(it) },
                onToggleService = onToggleService,
                onRefreshApps = { viewModel.refreshInstalledApps() },
            )
        }
        JaniNavSection.FILES -> {
            FileManagerPanel(
                pickedFiles = pickedFiles,
                onFilePicked = { uri -> viewModel.addPickedFile(context, uri) },
                onOpenFile = { file -> viewModel.openPickedFile(context, file) },
                onAskAboutFile = { file ->
                    viewModel.selectSection(JaniNavSection.VOICE)
                    viewModel.sendCommand("I opened a file named '${file.name}' (${file.mimeType}, ${file.sizeLabel}). How can you help me with it?")
                },
            )
        }
        JaniNavSection.AI_TOOLS -> {
            AiToolsPanel(
                imageGenState = imageGenState,
                toolUiState = toolUiState,
                onGenerateImage = { viewModel.generateImage(it) },
                onRunTool = { mode, input -> viewModel.runAiTool(mode, input) },
            )
        }
        JaniNavSection.SETTINGS -> {
            SettingsPanel(
                userEmail = viewModel.userEmail,
                userDisplayName = viewModel.userDisplayName,
                userPhotoUrl = viewModel.userPhotoUrl,
                settings = settings,
                apiKeyTestState = apiKeyTestState,
                voiceVerifyState = voiceVerifyState,
                onSaveApiKey = { viewModel.updateCustomApiKey(it) },
                onTestApiKey = { viewModel.testCustomApiKey(it) },
                onToggleAutoSpeak = { viewModel.updateVoiceAutoSpeak(it) },
                onToggleLockScreen = { viewModel.updateLockScreenMode(it) },
                onTogglePersistentService = onToggleService,
                onToggleWakeWordOnly = { viewModel.updateWakeWordOnly(it) },
                onToggleVoiceVerification = onToggleVoiceVerification,
                onToggleSmartNoiseFilter = { viewModel.updateSmartNoiseFilter(it) },
                onStartVoiceEnrollment = onStartVoiceEnrollment,
                onTestVoiceMatch = onTestVoiceMatch,
                onClearOwnerVoice = { viewModel.clearOwnerVoice() },
                onDismissVoiceVerify = { viewModel.dismissVoiceVerifyMessage() },
                onSelectVoiceGender = { viewModel.updateVoiceGender(it, announce = true) },
                onSelectLanguage = { viewModel.updatePreferredLanguage(it) },
                onSignOut = onSignOut,
            )
        }
        JaniNavSection.ABOUT -> {
            AboutPanel()
        }
    }
}

@Composable
private fun HudTopHeader(
    userEmail: String,
    onOpenAccount: () -> Unit,
    isCompact: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f)
        ) {
            HexBadgeJ()
            Column {
                Text(
                    text = stringResource(R.string.jani_version),
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.jani_subtitle),
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!isCompact) {
                Box(
                    modifier = Modifier
                        .clip(HexBannerShape)
                        .background(DeepPanel)
                        .border(1.dp, HudCyanDim, HexBannerShape)
                        .padding(horizontal = 18.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = stringResource(R.string.jani_tagline),
                        style = MaterialTheme.typography.labelMedium,
                        color = NeonIce
                    )
                }
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(DeepPanel)
                    .border(1.dp, HudCyan.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
                    .clickable(onClick = onOpenAccount)
                    .testTag("account_chip")
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = userEmail.substringBefore("@"),
                    style = MaterialTheme.typography.labelSmall,
                    color = HudCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ErrorBanner(
    message: String,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(DangerRed.copy(alpha = 0.2f))
            .border(1.dp, DangerRed, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = TextPrimary,
            modifier = Modifier.weight(1f),
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )
        if ("api key" in message.lowercase() || "settings" in message.lowercase()) {
            TextButton(onClick = onOpenSettings) {
                Text("Settings", color = HudCyan, style = MaterialTheme.typography.labelMedium)
            }
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
            Icon(Icons.Default.Close, contentDescription = "Dismiss Error", tint = TextPrimary, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun SidebarMenuItem(
    section: JaniNavSection,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (selected) Brush.horizontalGradient(listOf(HudBlue.copy(alpha = 0.7f), HudCyan.copy(alpha = 0.2f)))
                else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
            )
            .border(
                width = if (selected) 1.dp else 0.dp,
                color = if (selected) HudCyan else Color.Transparent,
                shape = RoundedCornerShape(8.dp)
            )
            .clickable(onClick = onClick)
            .testTag("nav_${section.name.lowercase()}")
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = sectionIcon(section),
            contentDescription = section.title,
            tint = if (selected) Color.White else HudCyan,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = section.title,
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) Color.White else TextSecondary,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
        )
    }
}

@Composable
private fun CompactNavChip(
    section: JaniNavSection,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) HudCyan else GlassPanelLight)
            .border(1.dp, if (selected) NeonIce else HudCyanDim, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .testTag("nav_${section.name.lowercase()}")
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = sectionIcon(section),
            contentDescription = section.title,
            tint = if (selected) VoidBlack else HudCyan,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = section.title,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) VoidBlack else TextPrimary,
            fontWeight = FontWeight.SemiBold
        )
    }
}

private fun sectionIcon(section: JaniNavSection): ImageVector = when (section) {
    JaniNavSection.HOME -> Icons.Default.Home
    JaniNavSection.VOICE -> Icons.Default.Mic
    JaniNavSection.SYSTEM -> Icons.Default.Tune
    JaniNavSection.FILES -> Icons.Default.FolderOpen
    JaniNavSection.AI_TOOLS -> Icons.Default.AutoAwesome
    JaniNavSection.SETTINGS -> Icons.Default.Settings
    JaniNavSection.ABOUT -> Icons.Default.Info
}
