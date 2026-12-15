package com.example

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast

class AutoLoginTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTileState(applicationContext, qsTile)
    }

    override fun onClick() {
        super.onClick()
        val context = this
        val settingsManager = SettingsManager.getInstance(context)
        val config = settingsManager.loadConfig()
        
        val newState = !config.isServiceEnabled
        
        settingsManager.saveConfig(config.copy(isServiceEnabled = newState))
        WifiLoginManager.setServiceEnabled(context, newState)
        
        updateTileState(context, qsTile)
    }

    companion object {
        fun updateTileState(context: Context, tile: Tile?) {
            if (tile == null) return
            val settingsManager = SettingsManager.getInstance(context)
            val config = settingsManager.loadConfig()
            
            if (config.isServiceEnabled) {
                tile.state = Tile.STATE_ACTIVE
                tile.label = "Auto Login: ON"
            } else {
                tile.state = Tile.STATE_INACTIVE
                tile.label = "Auto Login: OFF"
            }
            tile.icon = Icon.createWithResource(context, R.drawable.ic_qs_tile)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val targetGateway = WifiNetworkHelper.normalizeGatewayIp(config.targetGatewayIp)
                tile.subtitle = when {
                    config.isServiceEnabled && targetGateway.isNotEmpty() -> targetGateway
                    config.isServiceEnabled && config.captivePortalOnly -> "Captive Portal"
                    config.isServiceEnabled -> "Any Wi-Fi"
                    else -> "Inactive"
                }
            }
            tile.updateTile()
        }

        fun requestTileStateUpdate(context: Context) {
            val componentName = ComponentName(context, AutoLoginTileService::class.java)
            TileService.requestListeningState(context, componentName)
        }
    }
}
