package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class MemoryCategory(val raw: String, val label: String) {
    PREFERENCE("preference", "Preference"),
    FACT("fact", "Personal Fact"),
    TASK("task", "Task / Reminder"),
    CONTACT("contact", "Contact"),
    GENERAL("general", "General");

    companion object {
        fun fromRaw(value: String?): MemoryCategory =
            entries.firstOrNull { it.raw == value?.lowercase() } ?: GENERAL
    }
}

enum class ActivityCategory(val raw: String) {
    VOICE("voice"),
    SYSTEM("system"),
    AI("ai"),
    MEMORY("memory"),
    IMAGE("image"),
    AUTH("auth");

    companion object {
        fun fromRaw(value: String?): ActivityCategory =
            entries.firstOrNull { it.raw == value?.lowercase() } ?: AI
    }
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val email: String = "",
    val displayName: String = "",
    val preferredLanguage: String = "auto",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class MemoryItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val content: String = "",
    val category: String = MemoryCategory.GENERAL.raw,
    val source: String = "chat",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val role: String = "user",
    val text: String = "",
    val actionTaken: String? = null,
    val hasGeneratedImage: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class ActivityLog(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val category: String = ActivityCategory.AI.raw,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)
