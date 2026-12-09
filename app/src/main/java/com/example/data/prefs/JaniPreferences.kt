package com.example.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.janiDataStore by preferencesDataStore(name = "jani_ai_prefs")

data class JaniSettingsState(
    val customApiKey: String = "",
    val persistentServiceEnabled: Boolean = false,
    val voiceAutoSpeak: Boolean = true,
    val lockScreenMode: Boolean = true,
    val preferredLanguage: String = "auto",
    val wakeWordOnly: Boolean = false,
    val voiceGender: String = "male",
    val voiceVerificationEnabled: Boolean = false,
    val ownerVoiceProfile: String = "",
    val smartNoiseFilterEnabled: Boolean = true,
) {
    val ownerVoiceEnrolled: Boolean
        get() = ownerVoiceProfile.isNotBlank()
}

class JaniPreferences(private val context: Context) {
    private object Keys {
        val CUSTOM_API_KEY = stringPreferencesKey("custom_api_key")
        val PERSISTENT_SERVICE = booleanPreferencesKey("persistent_service")
        val VOICE_AUTO_SPEAK = booleanPreferencesKey("voice_auto_speak")
        val LOCK_SCREEN_MODE = booleanPreferencesKey("lock_screen_mode")
        val PREFERRED_LANGUAGE = stringPreferencesKey("preferred_language")
        val WAKE_WORD_ONLY = booleanPreferencesKey("wake_word_only")
        val VOICE_GENDER = stringPreferencesKey("voice_gender")
        val VOICE_VERIFICATION_ENABLED = booleanPreferencesKey("voice_verification_enabled")
        val OWNER_VOICE_PROFILE = stringPreferencesKey("owner_voice_profile")
        val SMART_NOISE_FILTER = booleanPreferencesKey("smart_noise_filter")
    }

    val settingsFlow: Flow<JaniSettingsState> = context.janiDataStore.data.map { prefs ->
        JaniSettingsState(
            customApiKey = prefs[Keys.CUSTOM_API_KEY] ?: "",
            persistentServiceEnabled = prefs[Keys.PERSISTENT_SERVICE] ?: false,
            voiceAutoSpeak = prefs[Keys.VOICE_AUTO_SPEAK] ?: true,
            lockScreenMode = prefs[Keys.LOCK_SCREEN_MODE] ?: true,
            preferredLanguage = prefs[Keys.PREFERRED_LANGUAGE] ?: "auto",
            wakeWordOnly = prefs[Keys.WAKE_WORD_ONLY] ?: false,
            voiceGender = prefs[Keys.VOICE_GENDER] ?: "male",
            voiceVerificationEnabled = prefs[Keys.VOICE_VERIFICATION_ENABLED] ?: false,
            ownerVoiceProfile = prefs[Keys.OWNER_VOICE_PROFILE] ?: "",
            smartNoiseFilterEnabled = prefs[Keys.SMART_NOISE_FILTER] ?: true,
        )
    }

    suspend fun setCustomApiKey(apiKey: String) {
        val cleaned = apiKey.trim().trim('"', '\'', '`').replace(Regex("\\s+"), "")
        context.janiDataStore.edit { it[Keys.CUSTOM_API_KEY] = cleaned }
    }

    suspend fun setPersistentServiceEnabled(enabled: Boolean) {
        context.janiDataStore.edit { it[Keys.PERSISTENT_SERVICE] = enabled }
    }

    suspend fun setVoiceAutoSpeak(enabled: Boolean) {
        context.janiDataStore.edit { it[Keys.VOICE_AUTO_SPEAK] = enabled }
    }

    suspend fun setLockScreenMode(enabled: Boolean) {
        context.janiDataStore.edit { it[Keys.LOCK_SCREEN_MODE] = enabled }
    }

    suspend fun setPreferredLanguage(lang: String) {
        context.janiDataStore.edit { it[Keys.PREFERRED_LANGUAGE] = lang }
    }

    suspend fun setWakeWordOnly(enabled: Boolean) {
        context.janiDataStore.edit { it[Keys.WAKE_WORD_ONLY] = enabled }
    }

    suspend fun setVoiceGender(gender: String) {
        val normalized = if (gender.equals("female", ignoreCase = true)) "female" else "male"
        context.janiDataStore.edit { it[Keys.VOICE_GENDER] = normalized }
    }

    suspend fun setVoiceVerificationEnabled(enabled: Boolean) {
        context.janiDataStore.edit { it[Keys.VOICE_VERIFICATION_ENABLED] = enabled }
    }

    suspend fun setOwnerVoiceProfile(serializedProfile: String, enableLock: Boolean = true) {
        context.janiDataStore.edit {
            it[Keys.OWNER_VOICE_PROFILE] = serializedProfile
            if (serializedProfile.isNotBlank() && enableLock) {
                it[Keys.VOICE_VERIFICATION_ENABLED] = true
            }
        }
    }

    suspend fun clearOwnerVoiceProfile() {
        context.janiDataStore.edit {
            it[Keys.OWNER_VOICE_PROFILE] = ""
            it[Keys.VOICE_VERIFICATION_ENABLED] = false
        }
    }

    suspend fun setSmartNoiseFilterEnabled(enabled: Boolean) {
        context.janiDataStore.edit { it[Keys.SMART_NOISE_FILTER] = enabled }
    }
}
