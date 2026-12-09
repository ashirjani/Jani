package com.example.ui.dashboard

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.ViewCarousel
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.model.ChatMessage
import com.example.data.model.MemoryCategory
import com.example.data.model.MemoryItem
import com.example.data.prefs.JaniSettingsState
import com.example.data.system.InstalledAppInfo
import com.example.core.VoiceVerifyUiState
import com.example.data.ai.DeviceActionType
import com.example.ui.ApiKeyTestState
import com.example.ui.ImageGenUiState
import com.example.ui.PickedFileItem
import com.example.ui.ToolUiState
import com.example.ui.UiState
import com.example.ui.components.HoloPanel
import com.example.ui.theme.DangerRed
import com.example.ui.theme.DeepPanel
import com.example.ui.theme.GlassPanelLight
import com.example.ui.theme.HudBlue
import com.example.ui.theme.HudCyan
import com.example.ui.theme.HudCyanDim
import com.example.ui.theme.NeonIce
import com.example.ui.theme.PulseGreen
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.VoidBlack
import com.example.ui.theme.WarningAmber
import java.io.OutputStream

@Composable
private fun hudFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = HudCyan,
    unfocusedBorderColor = HudCyanDim,
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary,
    cursorColor = HudCyan,
    focusedLabelColor = NeonIce,
    unfocusedLabelColor = TextSecondary,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceAssistantPanel(
    messagesState: UiState<List<ChatMessage>>,
    memoriesState: UiState<List<MemoryItem>>,
    userEmail: String,
    isProcessing: Boolean,
    onSendPrompt: (String) -> Unit,
    onAddManualMemory: (String, MemoryCategory) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onClearChat: () -> Unit,
    onOpenImageStudio: () -> Unit,
) {
    var showMemoriesTab by remember { mutableStateOf(false) }
    var newMemoryText by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf(MemoryCategory.FACT) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HoloPanel(title = "Voice & Neural Memory Console") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !showMemoriesTab,
                        onClick = { showMemoriesTab = false },
                        label = { Text("Conversation") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = HudCyan,
                            selectedLabelColor = VoidBlack,
                            labelColor = TextSecondary
                        )
                    )
                    FilterChip(
                        selected = showMemoriesTab,
                        onClick = { showMemoriesTab = true },
                        label = {
                            val count = (memoriesState as? UiState.Success)?.data?.size ?: 0
                            Text("Memories ($count)")
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = HudCyan,
                            selectedLabelColor = VoidBlack,
                            labelColor = TextSecondary
                        )
                    )
                }
                if (!showMemoriesTab) {
                    TextButton(onClick = onClearChat) {
                        Text("Clear Chat", color = TextSecondary)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            if (!showMemoriesTab) {
                when (messagesState) {
                    is UiState.Loading -> CircularProgressIndicator(color = HudCyan, modifier = Modifier.size(26.dp))
                    is UiState.Error -> Text(messagesState.message, color = DangerRed)
                    is UiState.Success -> {
                        val msgs = messagesState.data
                        if (msgs.isEmpty()) {
                            Text(
                                text = "Assalam-o-Alaikum! Speak or type in Urdu, Hindi, or English. Say things like 'Yaad rakhna mera naam Ali hai', 'Open YouTube', 'Set alarm for 7:00 AM', or 'Create a futuristic cyber city picture'.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                msgs.takeLast(30).forEach { msg ->
                                    val isUser = msg.role == "user"
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (isUser) Color(0xAA0C345E) else DeepPanel)
                                            .border(
                                                1.dp,
                                                if (isUser) HudBlue.copy(alpha = 0.6f) else HudCyan.copy(alpha = 0.45f),
                                                RoundedCornerShape(10.dp)
                                            )
                                            .padding(10.dp)
                                    ) {
                                        Text(
                                            text = if (isUser) "YOU" else "JANI AI",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isUser) NeonIce else HudCyan
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = msg.text,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = TextPrimary
                                        )
                                        if (!msg.actionTaken.isNullOrBlank()) {
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                text = "Action: ${msg.actionTaken}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = PulseGreen
                                            )
                                        }
                                        if (msg.hasGeneratedImage) {
                                            Spacer(Modifier.height(4.dp))
                                            TextButton(onClick = onOpenImageStudio) {
                                                Text("View in AI Image Studio →", color = HudCyan)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (isProcessing) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = HudCyan, strokeWidth = 2.dp)
                        Text("JANI AI is thinking...", color = NeonIce, style = MaterialTheme.typography.labelMedium)
                    }
                }
            } else {
                Text(
                    text = "Permanent Memories synced exclusively to Gmail: $userEmail",
                    style = MaterialTheme.typography.labelSmall,
                    color = PulseGreen
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = newMemoryText,
                    onValueChange = { newMemoryText = it },
                    label = { Text("Add permanent memory") },
                    placeholder = { Text("e.g. My office starts at 9 AM") },
                    colors = hudFieldColors(),
                    modifier = Modifier.fillMaxWidth().testTag("manual_memory_input")
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MemoryCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat.label) }
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = {
                        if (newMemoryText.isNotBlank()) {
                            onAddManualMemory(newMemoryText, selectedCategory)
                            newMemoryText = ""
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = HudCyan, contentColor = VoidBlack),
                    modifier = Modifier.testTag("save_memory_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save to Gmail Memory")
                }

                Spacer(Modifier.height(10.dp))
                when (memoriesState) {
                    is UiState.Loading -> CircularProgressIndicator(color = HudCyan, modifier = Modifier.size(24.dp))
                    is UiState.Error -> Text(memoriesState.message, color = DangerRed)
                    is UiState.Success -> {
                        if (memoriesState.data.isEmpty()) {
                            Text(
                                text = "No memories stored for $userEmail yet.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextMuted
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                memoriesState.data.forEach { mem ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(DeepPanel)
                                            .border(1.dp, HudCyanDim, RoundedCornerShape(8.dp))
                                            .padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = mem.category.uppercase(),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = HudCyan
                                            )
                                            Text(
                                                text = mem.content,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = TextPrimary
                                            )
                                        }
                                        IconButton(onClick = { onDeleteMemory(mem.id) }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete Memory", tint = DangerRed)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SystemControlPanel(
    micGranted: Boolean,
    notifGranted: Boolean,
    locationGranted: Boolean,
    accessibilityConnected: Boolean,
    serviceRunning: Boolean,
    installedApps: List<InstalledAppInfo>,
    onRequestMic: () -> Unit,
    onRequestNotif: () -> Unit,
    onRequestLocation: () -> Unit,
    onOpenSettingsPanel: (String) -> Unit,
    onGlobalAction: (String) -> Unit,
    onQuickDeviceAction: (DeviceActionType, String) -> Unit = { _, _ -> },
    onLaunchApp: (InstalledAppInfo) -> Unit,
    onToggleService: (Boolean) -> Unit,
    onRefreshApps: () -> Unit,
) {
    var appFilter by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HoloPanel(title = "Permissions & System Readiness") {
            PermissionRow("Microphone (Voice Control)", micGranted, "Grant", onRequestMic)
            PermissionRow("Notifications (Always-Active HUD)", notifGranted, "Grant", onRequestNotif)
            PermissionRow("Location (Local Weather)", locationGranted, "Grant", onRequestLocation)
            PermissionRow(
                "Accessibility (Device Navigation)",
                accessibilityConnected,
                if (accessibilityConnected) "Active" else "Enable",
                { onOpenSettingsPanel("accessibility") }
            )

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Always-Active Background Mode", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    Text(
                        text = if (serviceRunning) "Running persistently until stopped" else "Tap to keep JANI active in notification bar",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
                Switch(
                    checked = serviceRunning,
                    onCheckedChange = onToggleService,
                    colors = SwitchDefaults.colors(checkedThumbColor = VoidBlack, checkedTrackColor = HudCyan)
                )
            }
        }

        HoloPanel(title = "Device Controls & Assistant Tools") {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ControlChip(Icons.Default.FlashlightOn, "Torch On/Off") { onQuickDeviceAction(DeviceActionType.TOGGLE_FLASHLIGHT, "toggle") }
                ControlChip(Icons.Default.CameraAlt, "Camera") { onQuickDeviceAction(DeviceActionType.OPEN_CAMERA, "photo") }
                ControlChip(Icons.Default.Timer, "Timer 1m") { onQuickDeviceAction(DeviceActionType.SET_TIMER, "60|JANI Timer") }
                ControlChip(Icons.Default.VolumeUp, "Vol +") { onQuickDeviceAction(DeviceActionType.VOLUME_CONTROL, "up") }
                ControlChip(Icons.Default.PlayArrow, "Play/Pause") { onQuickDeviceAction(DeviceActionType.MEDIA_CONTROL, "play_pause") }
                ControlChip(Icons.Default.Wifi, "Mobile Data / Wi-Fi") { onOpenSettingsPanel("internet") }
                ControlChip(Icons.Default.Bluetooth, "Bluetooth") { onOpenSettingsPanel("bluetooth") }
                ControlChip(Icons.Default.Settings, "All Settings") { onOpenSettingsPanel("settings") }
                ControlChip(Icons.Default.Home, "Home") { onGlobalAction("HOME") }
                ControlChip(Icons.AutoMirrored.Filled.ArrowBack, "Back") { onGlobalAction("BACK") }
                ControlChip(Icons.Default.ViewCarousel, "Recents") { onGlobalAction("RECENTS") }
                ControlChip(Icons.Default.Notifications, "Notifications") { onGlobalAction("NOTIFICATIONS") }
                ControlChip(Icons.Default.Lock, "Lock Screen") { onGlobalAction("LOCK_SCREEN") }
            }
        }

        HoloPanel(title = "Launch Installed Apps (${installedApps.size})") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = appFilter,
                    onValueChange = { appFilter = it },
                    label = { Text("Filter apps") },
                    singleLine = true,
                    colors = hudFieldColors(),
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onRefreshApps) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh Apps", tint = HudCyan)
                }
            }
            Spacer(Modifier.height(8.dp))
            val filtered = installedApps.filter {
                appFilter.isBlank() || it.label.contains(appFilter, ignoreCase = true)
            }.take(30)
            if (filtered.isEmpty()) {
                Text("No matching launchable apps found.", color = TextMuted)
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    filtered.forEach { app ->
                        ControlChip(Icons.Default.Apps, app.label) { onLaunchApp(app) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = if (granted) Icons.Default.CheckCircle else Icons.Default.Warning,
                contentDescription = null,
                tint = if (granted) PulseGreen else WarningAmber,
                modifier = Modifier.size(18.dp)
            )
            Text(title, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
        }
        OutlinedButton(
            onClick = onAction,
            enabled = !granted || title.contains("Accessibility"),
            shape = RoundedCornerShape(8.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp)
        ) {
            Text(
                text = if (granted && !title.contains("Accessibility")) "Granted" else actionLabel,
                style = MaterialTheme.typography.labelSmall,
                color = if (granted) PulseGreen else HudCyan
            )
        }
    }
}

@Composable
private fun ControlChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(GlassPanelLight)
            .border(1.dp, HudCyanDim, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, contentDescription = null, tint = HudCyan, modifier = Modifier.size(16.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun FileManagerPanel(
    pickedFiles: List<PickedFileItem>,
    onFilePicked: (Uri) -> Unit,
    onOpenFile: (PickedFileItem) -> Unit,
    onAskAboutFile: (PickedFileItem) -> Unit,
) {
    val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(onFilePicked)
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(onFilePicked)
    }

    HoloPanel(title = "Secure Android File & Media Vault") {
        Text(
            text = "Browse documents, PDFs, or media safely using Android's system file and photo pickers (no invasive storage permissions needed).",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { docPicker.launch(arrayOf("*/*")) },
                colors = ButtonDefaults.buttonColors(containerColor = HudCyan, contentColor = VoidBlack),
                modifier = Modifier.weight(1f).testTag("pick_document_button")
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Browse Files")
            }
            OutlinedButton(
                onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                modifier = Modifier.weight(1f).testTag("pick_photo_button")
            ) {
                Icon(Icons.Default.PhotoLibrary, contentDescription = null, tint = HudCyan, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Pick Photo", color = HudCyan)
            }
        }
        Spacer(Modifier.height(12.dp))
        if (pickedFiles.isEmpty()) {
            Text("No files opened in this session yet.", color = TextMuted)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                pickedFiles.forEach { file ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(DeepPanel)
                            .border(1.dp, HudCyanDim, RoundedCornerShape(8.dp))
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(file.name, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${file.sizeLabel} • ${file.mimeType}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                        }
                        Row {
                            TextButton(onClick = { onOpenFile(file) }) {
                                Text("Open", color = HudCyan)
                            }
                            TextButton(onClick = { onAskAboutFile(file) }) {
                                Text("Ask AI", color = PulseGreen)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiToolsPanel(
    imageGenState: ImageGenUiState,
    toolUiState: ToolUiState,
    onGenerateImage: (String) -> Unit,
    onRunTool: (String, String) -> Unit,
) {
    val context = LocalContext.current
    var imagePrompt by remember { mutableStateOf("") }
    var toolInput by remember { mutableStateOf("") }
    var selectedTool by remember { mutableStateOf("blueprint") }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HoloPanel(title = "JANI Instant Image & Structure Studio") {
            Text(
                text = "Describe any picture, architecture diagram, or project concept and JANI synthesizes it immediately.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = imagePrompt,
                onValueChange = { imagePrompt = it },
                label = { Text("Image or structure prompt") },
                placeholder = { Text("e.g. Futuristic smart city architecture with solar towers") },
                colors = hudFieldColors(),
                modifier = Modifier.fillMaxWidth().testTag("image_prompt_input")
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "Futuristic cyber house blueprint",
                    "Holographic AI command center",
                    "Modern solar mosque architecture",
                    "Neon sci-fi sports car concept"
                ).forEach { preset ->
                    FilterChip(
                        selected = imagePrompt == preset,
                        onClick = { imagePrompt = preset },
                        label = { Text(preset) }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { onGenerateImage(imagePrompt) },
                enabled = imagePrompt.isNotBlank() && imageGenState !is ImageGenUiState.Loading,
                colors = ButtonDefaults.buttonColors(containerColor = HudCyan, contentColor = VoidBlack),
                modifier = Modifier.fillMaxWidth().testTag("generate_image_button")
            ) {
                Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("SYNTHESIZE IMAGE")
            }

            Spacer(Modifier.height(10.dp))
            when (imageGenState) {
                is ImageGenUiState.Idle -> {
                    Text("Ready to generate high-resolution AI visuals.", color = TextMuted)
                }
                is ImageGenUiState.Loading -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(DeepPanel)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = HudCyan)
                        Spacer(Modifier.height(10.dp))
                        Text("Generating image with Gemini (30-60s)...", color = NeonIce)
                    }
                }
                is ImageGenUiState.Error -> {
                    Text("Error: ${imageGenState.message}", color = DangerRed)
                }
                is ImageGenUiState.Success -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Image(
                            bitmap = imageGenState.bitmap.asImageBitmap(),
                            contentDescription = imageGenState.prompt,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(260.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.dp, HudCyan, RoundedCornerShape(10.dp))
                        )
                        Button(
                            onClick = { saveBitmapToGallery(context, imageGenState.bitmap) },
                            colors = ButtonDefaults.buttonColors(containerColor = PulseGreen, contentColor = VoidBlack),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Save to Gallery")
                        }
                    }
                }
            }
        }

        HoloPanel(title = "Neural Utility Engine (Translate • Summarize • Blueprint)") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = selectedTool == "blueprint", onClick = { selectedTool = "blueprint" }, label = { Text("Project / Code") })
                FilterChip(selected = selectedTool == "translate", onClick = { selectedTool = "translate" }, label = { Text("Urdu/Hindi/Eng") })
                FilterChip(selected = selectedTool == "summarize", onClick = { selectedTool = "summarize" }, label = { Text("Summarize") })
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = toolInput,
                onValueChange = { toolInput = it },
                label = { Text("Enter topic or text") },
                colors = hudFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { onRunTool(selectedTool, toolInput) },
                enabled = toolInput.isNotBlank() && toolUiState !is ToolUiState.Loading,
                colors = ButtonDefaults.buttonColors(containerColor = HudBlue, contentColor = TextPrimary),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("RUN NEURAL TOOL")
            }
            Spacer(Modifier.height(8.dp))
            when (toolUiState) {
                is ToolUiState.Idle -> {}
                is ToolUiState.Loading -> CircularProgressIndicator(color = HudCyan, modifier = Modifier.size(22.dp))
                is ToolUiState.Streaming -> Text(toolUiState.text, color = TextPrimary, style = MaterialTheme.typography.bodyMedium)
                is ToolUiState.Success -> Text(toolUiState.text, color = TextPrimary, style = MaterialTheme.typography.bodyMedium)
                is ToolUiState.Error -> Text(toolUiState.message, color = DangerRed)
            }
        }
    }
}

private fun saveBitmapToGallery(context: Context, bitmap: Bitmap) {
    try {
        val filename = "JANI_AI_${System.currentTimeMillis()}.png"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/JaniAI")
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri != null) {
            val out: OutputStream? = context.contentResolver.openOutputStream(uri)
            out?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            Toast.makeText(context, "Saved to Pictures/JaniAI", Toast.LENGTH_SHORT).show()
        }
    } catch (e: Exception) {
        Toast.makeText(context, "Save failed: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsPanel(
    userEmail: String,
    userDisplayName: String,
    userPhotoUrl: String?,
    settings: JaniSettingsState,
    apiKeyTestState: ApiKeyTestState = ApiKeyTestState.Idle,
    voiceVerifyState: VoiceVerifyUiState = VoiceVerifyUiState.Idle,
    onSaveApiKey: (String) -> Unit,
    onTestApiKey: (String) -> Unit = {},
    onToggleAutoSpeak: (Boolean) -> Unit,
    onToggleLockScreen: (Boolean) -> Unit,
    onTogglePersistentService: (Boolean) -> Unit,
    onToggleWakeWordOnly: (Boolean) -> Unit = {},
    onToggleVoiceVerification: (Boolean) -> Unit = {},
    onToggleSmartNoiseFilter: (Boolean) -> Unit = {},
    onStartVoiceEnrollment: () -> Unit = {},
    onTestVoiceMatch: () -> Unit = {},
    onClearOwnerVoice: () -> Unit = {},
    onDismissVoiceVerify: () -> Unit = {},
    onSelectVoiceGender: (String) -> Unit = {},
    onSelectLanguage: (String) -> Unit,
    onSignOut: () -> Unit,
) {
    var apiKeyDraft by remember(settings.customApiKey) { mutableStateOf(settings.customApiKey) }
    var revealKey by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HoloPanel(title = "Gmail Account & Isolated Memory") {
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
                    if (!userPhotoUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = userPhotoUrl,
                            contentDescription = "Google Profile Photo",
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .border(1.5.dp, HudCyan, CircleShape)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(DeepPanel)
                                .border(1.5.dp, HudCyan, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(userDisplayName.take(1).uppercase(), color = NeonIce, fontWeight = FontWeight.Bold)
                        }
                    }
                    Column {
                        Text(userDisplayName, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Text(userEmail, style = MaterialTheme.typography.bodyMedium, color = HudCyan)
                    }
                }
                OutlinedButton(
                    onClick = onSignOut,
                    modifier = Modifier.testTag("sign_out_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, tint = DangerRed, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Switch Gmail", color = DangerRed)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Signing into a different Gmail creates a completely fresh JANI memory vault. Signing back into this Gmail restores all saved memories and chats.",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary
            )
        }

        HoloPanel(title = "Voice Verify Lock & Clean Brain") {
            val isBusy = voiceVerifyState is VoiceVerifyUiState.RecordingStep ||
                voiceVerifyState is VoiceVerifyUiState.Processing
            val statusColor = when {
                settings.ownerVoiceEnrolled && settings.voiceVerificationEnabled -> PulseGreen
                settings.ownerVoiceEnrolled -> HudCyan
                else -> WarningAmber
            }
            val statusText = when {
                settings.ownerVoiceEnrolled && settings.voiceVerificationEnabled ->
                    "VERIFIED OWNER LOCK ACTIVE — Sirf aapki aawaz accept hogi"
                settings.ownerVoiceEnrolled ->
                    "VOICE ENROLLED (LOCK OFF) — Toggle switch ON karein"
                else ->
                    "VOICE NOT VERIFIED YET — Apni aawaz enroll karein"
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(DeepPanel)
                    .border(1.dp, statusColor.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = statusColor, modifier = Modifier.size(18.dp))
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelMedium,
                    color = statusColor,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(Modifier.height(6.dp))
            SettingToggleRow(
                label = "Verify My Voice Only (Owner Lock)",
                checked = settings.voiceVerificationEnabled,
                onCheckedChange = onToggleVoiceVerification
            )
            SettingToggleRow(
                label = "Clean Brain (Ignore Noise & Side Talk)",
                checked = settings.smartNoiseFilterEnabled,
                onCheckedChange = onToggleSmartNoiseFilter
            )
            Text(
                text = "Clean Brain pankha/TV shor aur paas logon ki aapas ki baatein ignore karta hai. Owner Lock on karne par sirf aapki verified aawaz ka jawab milta hai.",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary
            )

            when (voiceVerifyState) {
                is VoiceVerifyUiState.Idle -> {}
                is VoiceVerifyUiState.RecordingStep -> {
                    Spacer(Modifier.height(8.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(DeepPanel)
                            .border(1.5.dp, HudCyan, RoundedCornerShape(10.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = PulseGreen, strokeWidth = 2.5.dp)
                            Text(
                                text = "Recording Sample ${voiceVerifyState.step}/${voiceVerifyState.totalSteps} — Ab bolein:",
                                style = MaterialTheme.typography.labelLarge,
                                color = PulseGreen,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = voiceVerifyState.phraseToSpeak,
                            style = MaterialTheme.typography.titleMedium,
                            color = NeonIce,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                is VoiceVerifyUiState.Processing -> {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = HudCyan, strokeWidth = 2.dp)
                        Text(voiceVerifyState.label, color = NeonIce, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                is VoiceVerifyUiState.Success -> {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(PulseGreen.copy(alpha = 0.12f))
                            .border(1.dp, PulseGreen, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = voiceVerifyState.message,
                            color = PulseGreen,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onDismissVoiceVerify) {
                            Text("OK", color = NeonIce)
                        }
                    }
                }
                is VoiceVerifyUiState.Error -> {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(DangerRed.copy(alpha = 0.14f))
                            .border(1.dp, DangerRed, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = voiceVerifyState.message,
                            color = DangerRed,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onDismissVoiceVerify) {
                            Text("OK", color = TextPrimary)
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onStartVoiceEnrollment,
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = HudCyan, contentColor = VoidBlack),
                    modifier = Modifier.weight(1f).testTag("enroll_voice_button")
                ) {
                    Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (settings.ownerVoiceEnrolled) "Re-Enroll Voice" else "Verify & Enroll Voice")
                }
                if (settings.ownerVoiceEnrolled) {
                    OutlinedButton(
                        onClick = onTestVoiceMatch,
                        enabled = !isBusy,
                        modifier = Modifier.testTag("test_voice_button")
                    ) {
                        Text("Test Voice", color = HudCyan)
                    }
                }
            }
            if (settings.ownerVoiceEnrolled) {
                TextButton(
                    onClick = onClearOwnerVoice,
                    enabled = !isBusy,
                    modifier = Modifier.testTag("clear_voice_button")
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, tint = DangerRed, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Remove Enrolled Voiceprint", color = DangerRed)
                }
            }
        }

        HoloPanel(title = "Gemini AI Connection & Free API Key") {
            Text(
                text = if (settings.customApiKey.isBlank()) {
                    "Active Mode: Built-in Firebase AI Logic. Paste a free Google AI Studio key below for direct APK usage."
                } else {
                    "Active Mode: Free Google AI Studio API Key (auto-selects working Gemini Flash models)."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = PulseGreen
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = apiKeyDraft,
                onValueChange = { apiKeyDraft = it },
                label = { Text("Free Gemini API Key (aistudio.google.com)") },
                placeholder = { Text("Paste AIza... key here") },
                singleLine = true,
                visualTransformation = if (revealKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { revealKey = !revealKey }) {
                        Icon(Icons.Default.Key, contentDescription = "Toggle API Key Visibility", tint = HudCyan)
                    }
                },
                colors = hudFieldColors(),
                modifier = Modifier.fillMaxWidth().testTag("api_key_input")
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onSaveApiKey(apiKeyDraft) },
                    enabled = apiKeyTestState !is ApiKeyTestState.Testing,
                    colors = ButtonDefaults.buttonColors(containerColor = HudCyan, contentColor = VoidBlack),
                    modifier = Modifier.weight(1f).testTag("save_api_key_button")
                ) {
                    Text("Save & Verify")
                }
                OutlinedButton(
                    onClick = { onTestApiKey(apiKeyDraft) },
                    enabled = apiKeyDraft.isNotBlank() && apiKeyTestState !is ApiKeyTestState.Testing,
                    modifier = Modifier.weight(1f).testTag("test_api_key_button")
                ) {
                    Text("Test Key", color = HudCyan)
                }
            }
            if (settings.customApiKey.isNotBlank() || apiKeyDraft.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                TextButton(
                    onClick = {
                        apiKeyDraft = ""
                        onSaveApiKey("")
                    }
                ) {
                    Text("Clear Key & Use Built-in AI", color = TextSecondary)
                }
            }
            when (apiKeyTestState) {
                is ApiKeyTestState.Idle -> {}
                is ApiKeyTestState.Testing -> {
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = HudCyan, strokeWidth = 2.dp)
                        Text("Checking available free Gemini models...", color = NeonIce, style = MaterialTheme.typography.labelMedium)
                    }
                }
                is ApiKeyTestState.Success -> {
                    Spacer(Modifier.height(6.dp))
                    Text(apiKeyTestState.message, color = PulseGreen, style = MaterialTheme.typography.labelMedium)
                }
                is ApiKeyTestState.Error -> {
                    Spacer(Modifier.height(6.dp))
                    Text(apiKeyTestState.message, color = DangerRed, style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        HoloPanel(title = "Voice, Lock Screen & Language") {
            SettingToggleRow("Auto-Speak Replies (TTS)", settings.voiceAutoSpeak, onToggleAutoSpeak)
            SettingToggleRow("Lock Screen Quick Reply Mode", settings.lockScreenMode, onToggleLockScreen)
            SettingToggleRow("Always-Active Background Listening", settings.persistentServiceEnabled, onTogglePersistentService)
            SettingToggleRow("Require 'Jani Suno' Wake Word Only", settings.wakeWordOnly, onToggleWakeWordOnly)
            Text(
                text = "Silent zero-beep 24/7 mic: Saying 'Suno' or 'Jani suno' activates JANI and replies 'Ji sir, kya kaam hai?'. Say 'Stop' anytime to pause speech without turning off the mic.",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary
            )
            Spacer(Modifier.height(8.dp))
            Text("Voice Persona (Say 'Female voice' or 'Male voice')", style = MaterialTheme.typography.bodyMedium, color = NeonIce)
            Spacer(Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("male" to "Male Voice", "female" to "Female Voice").forEach { (code, label) ->
                    FilterChip(
                        selected = settings.voiceGender.equals(code, ignoreCase = true),
                        onClick = { onSelectVoiceGender(code) },
                        label = { Text(label) }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("Language Engine", style = MaterialTheme.typography.bodyMedium, color = NeonIce)
            Spacer(Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("auto" to "Auto (Ur/Hi/En)", "ur" to "Urdu", "hi" to "Hindi", "en" to "English").forEach { (code, label) ->
                    FilterChip(
                        selected = settings.preferredLanguage == code,
                        onClick = { onSelectLanguage(code) },
                        label = { Text(label) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = VoidBlack, checkedTrackColor = HudCyan)
        )
    }
}

@Composable
fun AboutPanel() {
    HoloPanel(title = "JANI AI – PROJECT VISION") {
        Text(
            text = "\"Not just an AI chatbot. A personal intelligent assistant with memory, voice, intelligence and a futuristic holographic interface.\"",
            style = MaterialTheme.typography.titleMedium,
            color = NeonIce
        )
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AboutLine(Icons.Default.Memory, "Gmail-Scoped Persistent Memory synced in real time via Cloud Firestore.")
            AboutLine(Icons.Default.AutoAwesome, "Gemini Intelligence + Instant Image & Structure Synthesis.")
            AboutLine(Icons.Default.Shield, "Honest Capabilities: Never fabricates system actions; uses real Android Intents & Accessibility.")
            AboutLine(Icons.Default.Settings, "Modular Architecture: Voice, System Control, File Manager, AI Tools, Settings.")
        }
    }
}

@Composable
private fun AboutLine(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, contentDescription = null, tint = HudCyan, modifier = Modifier.size(18.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
    }
}

@Composable
fun CommandInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = { Text("Type or speak Urdu / Hindi / English command...") },
            singleLine = true,
            colors = hudFieldColors(),
            modifier = Modifier.weight(1f).testTag("command_text_input")
        )
        IconButton(
            onClick = onSend,
            enabled = enabled && value.isNotBlank(),
            modifier = Modifier
                .size(50.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (enabled && value.isNotBlank()) HudCyan else DeepPanel)
                .testTag("send_command_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Send,
                contentDescription = "Send Command",
                tint = if (enabled && value.isNotBlank()) VoidBlack else TextMuted
            )
        }
    }
}
