package com.example.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.AutoLoginTileService
import com.example.SettingsManager
import com.example.WifiLoginManager
import com.example.WifiNetworkHelper
import com.example.WifiNetworkStatus
import com.example.data.AppRepository
import com.example.data.ConfigEntity
import com.example.data.PostFieldEntity
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(
    private val appContext: Context,
    private val repository: AppRepository,
    private val settingsManager: SettingsManager
) : ViewModel() {

    val config: StateFlow<ConfigEntity> = settingsManager.configState

    private val wifiRefreshTrigger = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    val wifiStatus: StateFlow<WifiNetworkStatus> = merge(
        WifiNetworkHelper.observeWifiState(appContext),
        wifiRefreshTrigger.map { WifiNetworkHelper.snapshotStatus(appContext) }
    ).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = WifiNetworkHelper.snapshotStatus(appContext)
    )

    private val _isBatteryOptimizationIgnored = MutableStateFlow(
        WifiNetworkHelper.isBatteryOptimizationIgnored(appContext)
    )
    val isBatteryOptimizationIgnored: StateFlow<Boolean> = _isBatteryOptimizationIgnored.asStateFlow()

    val postFields: StateFlow<List<PostFieldEntity>> = repository.postFields
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val recentLogs = repository.recentLogs
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    fun refreshSystemStatus() {
        wifiRefreshTrigger.tryEmit(Unit)
        _isBatteryOptimizationIgnored.value = WifiNetworkHelper.isBatteryOptimizationIgnored(appContext)
    }

    fun saveConfig(newConfig: ConfigEntity) {
        val prev = settingsManager.configState.value
        settingsManager.saveConfig(newConfig)
        if (prev.targetGatewayIp != newConfig.targetGatewayIp || prev.captivePortalOnly != newConfig.captivePortalOnly) {
            AutoLoginTileService.requestTileStateUpdate(appContext)
        }
    }

    fun setTargetGatewayIp(gatewayIp: String) {
        val updated = config.value.copy(targetGatewayIp = gatewayIp)
        settingsManager.saveConfig(updated)
        AutoLoginTileService.requestTileStateUpdate(appContext)
    }

    fun setCaptivePortalOnly(enabled: Boolean) {
        val updated = config.value.copy(captivePortalOnly = enabled)
        settingsManager.saveConfig(updated)
        AutoLoginTileService.requestTileStateUpdate(appContext)
    }

    fun setSessionKeepAlive(enabled: Boolean) {
        val updated = config.value.copy(sessionKeepAliveEnabled = enabled)
        settingsManager.saveConfig(updated)
    }

    fun addPostField(key: String, value: String) {
        viewModelScope.launch {
            repository.insertPostField(key.trim(), value.trim())
        }
    }

    fun deletePostField(id: Int) {
        viewModelScope.launch {
            repository.deletePostField(id)
        }
    }

    fun testLoginNow(onResult: (String) -> Unit) {
        val currentConfig = config.value
        val fields = postFields.value

        viewModelScope.launch {
            val result = WifiLoginManager.performLogin(
                context = appContext,
                config = currentConfig,
                fields = fields
            )
            repository.addLog(result.success, result.logSnippet)
            onResult(result.dialogSummary)
        }
    }

    fun logoutNow(onResult: (String) -> Unit) {
        val currentConfig = config.value
        val fields = postFields.value

        viewModelScope.launch {
            val result = WifiLoginManager.performLogin(
                context = appContext,
                config = currentConfig,
                fields = fields,
                modeOverride = "193",
                logPrefix = "Manual Logout"
            )
            repository.addLog(result.success, result.logSnippet)
            onResult(result.dialogSummary)
        }
    }
}
