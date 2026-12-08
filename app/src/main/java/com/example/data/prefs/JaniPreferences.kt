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
)

class JaniPreferences(private val context: Context) {
    private object Keys {
        val CUSTOM_API_KEY = stringPreferencesKey("custom_api_key")
        val PERSISTENT_SERVICE = booleanPreferencesKey("persistent_service")
        val VOICE_AUTO_SPEAK = booleanPreferencesKey("voice_auto_speak")
        val LOCK_SCREEN_MODE = booleanPreferencesKey("lock_screen_mode")
        val PREFERRED_LANGUAGE = stringPreferencesKey("preferred_language")
    }

    val settingsFlow: Flow<JaniSettingsState> = context.janiDataStore.data.map { prefs ->
        JaniSettingsState(
            customApiKey = prefs[Keys.CUSTOM_API_KEY] ?: "",
            persistentServiceEnabled = prefs[Keys.PERSISTENT_SERVICE] ?: false,
            voiceAutoSpeak = prefs[Keys.VOICE_AUTO_SPEAK] ?: true,
            lockScreenMode = prefs[Keys.LOCK_SCREEN_MODE] ?: true,
            preferredLanguage = prefs[Keys.PREFERRED_LANGUAGE] ?: "auto",
        )
    }

    suspend fun setCustomApiKey(apiKey: String) {
        context.janiDataStore.edit { it[Keys.CUSTOM_API_KEY] = apiKey.trim() }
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
}
