package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

// Now just a dummy for compatibility if we still have it in DB, but actually we will use EncryptedSharedPreferences
@Entity(tableName = "config")
data class ConfigEntity(
    @PrimaryKey val id: Int = 1,
    val loginUrl: String = "",
    val username: String = "",
    val password: String = "",
    val includeTimestamp: Boolean = false,
    val timestampFieldName: String = "a",
    val isServiceEnabled: Boolean = false,
    val targetGatewayIp: String = "",
    val captivePortalOnly: Boolean = false,
    val sessionKeepAliveEnabled: Boolean = false
)

@Entity(tableName = "post_fields")
data class PostFieldEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val key: String,
    val value: String
)

@Entity(tableName = "logs")
data class LogEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val timestamp: Long,
    val success: Boolean,
    val responseSnippet: String
)
