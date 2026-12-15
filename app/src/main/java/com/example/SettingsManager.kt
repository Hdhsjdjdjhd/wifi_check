package com.example

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.example.data.ConfigEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsManager private constructor(context: Context) {

    companion object {
        @Volatile
        private var instance: SettingsManager? = null

        fun getInstance(context: Context): SettingsManager {
            return instance ?: synchronized(this) {
                instance ?: SettingsManager(context.applicationContext).also { instance = it }
            }
        }
    }
    private val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()

    private val sharedPreferences = EncryptedSharedPreferences.create(
        context,
        "secure_prefs",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    private val _configState = MutableStateFlow(loadConfig())
    val configState: StateFlow<ConfigEntity> = _configState.asStateFlow()

    private val preferenceChangeListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        _configState.value = loadConfig()
    }

    init {
        sharedPreferences.registerOnSharedPreferenceChangeListener(preferenceChangeListener)
    }

    fun loadConfig(): ConfigEntity {
        return ConfigEntity(
            loginUrl = sharedPreferences.getString("loginUrl", "") ?: "",
            username = sharedPreferences.getString("username", "") ?: "",
            password = sharedPreferences.getString("password", "") ?: "",
            includeTimestamp = sharedPreferences.getBoolean("includeTimestamp", false),
            timestampFieldName = sharedPreferences.getString("timestampFieldName", "a") ?: "a",
            isServiceEnabled = sharedPreferences.getBoolean("isServiceEnabled", false),
            targetGatewayIp = sharedPreferences.getString("targetGatewayIp", "") ?: "",
            captivePortalOnly = sharedPreferences.getBoolean("captivePortalOnly", false),
            sessionKeepAliveEnabled = sharedPreferences.getBoolean("sessionKeepAliveEnabled", false)
        )
    }

    fun saveConfig(config: ConfigEntity) {
        sharedPreferences.edit()
            .putString("loginUrl", config.loginUrl)
            .putString("username", config.username)
            .putString("password", config.password)
            .putBoolean("includeTimestamp", config.includeTimestamp)
            .putString("timestampFieldName", config.timestampFieldName)
            .putBoolean("isServiceEnabled", config.isServiceEnabled)
            .putString("targetGatewayIp", config.targetGatewayIp)
            .putBoolean("captivePortalOnly", config.captivePortalOnly)
            .putBoolean("sessionKeepAliveEnabled", config.sessionKeepAliveEnabled)
            .apply()
        _configState.value = config
    }
}
