package com.example

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.core.configureAppCheck
import com.example.data.ai.JaniAiRepository
import com.example.data.firestore.JaniRepository
import com.example.data.prefs.JaniPreferences
import com.example.data.system.DeviceActionExecutor
import com.example.data.system.DeviceTelemetryProvider
import com.example.service.JaniAssistantService
import com.example.ui.JaniViewModel
import com.example.ui.auth.AuthScreen
import com.example.ui.dashboard.JaniDashboardScreen
import com.example.ui.theme.JaniAiTheme
import com.example.voice.JaniVoiceEngine
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure App Check with launch intent before any UI or Firebase operations
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        val openVoiceFromNotification = intent?.action == JaniAssistantService.ACTION_OPEN_VOICE

        setContent {
            JaniAiTheme {
                JaniAppRoot(
                    initialOpenVoice = openVoiceFromNotification,
                    onLockScreenPreferenceChanged = { enabled ->
                        applyLockScreenMode(enabled)
                    }
                )
            }
        }
    }

    private fun applyLockScreenMode(enabled: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(enabled)
            setTurnScreenOn(enabled)
        } else {
            @Suppress("DEPRECATION")
            if (enabled) {
                window.addFlags(
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                )
            } else {
                window.clearFlags(
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                )
            }
        }
    }
}

@Composable
private fun JaniAppRoot(
    initialOpenVoice: Boolean,
    onLockScreenPreferenceChanged: (Boolean) -> Unit,
) {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = { currentUser = Firebase.auth.currentUser })
    } else {
        val uid = user.uid
        val email = user.email ?: "user@gmail.com"
        val displayName = user.displayName ?: email.substringBefore("@")
        val photoUrl = user.photoUrl?.toString()

        key(uid) {
            val viewModel: JaniViewModel = viewModel(
                key = uid,
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) {
                            "APPLICATION_KEY missing from CreationExtras"
                        }
                        val dbId = app.getString(R.string.firestore_database_id)
                        val db = FirebaseFirestore.getInstance(dbId)
                        JaniViewModel(
                            repository = JaniRepository(db),
                            aiRepository = JaniAiRepository(),
                            preferences = JaniPreferences(app),
                            telemetryProvider = DeviceTelemetryProvider(app),
                            actionExecutor = DeviceActionExecutor(app),
                            voiceEngine = JaniVoiceEngine(app),
                            currentUserId = uid,
                            userEmail = email,
                            userDisplayName = displayName,
                            userPhotoUrl = photoUrl,
                        )
                    }
                }
            )
            JaniDashboardScreen(
                viewModel = viewModel,
                initialOpenVoice = initialOpenVoice,
                onLockScreenPreferenceChanged = onLockScreenPreferenceChanged,
            )
        }
    }
}
