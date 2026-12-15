package com.example

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            try {
                val settingsManager = SettingsManager.getInstance(context)
                val config = settingsManager.loadConfig()
                if (config.isServiceEnabled) {
                    WifiLoginManager.setServiceEnabled(context, true)
                    Log.d("BootReceiver", "Restored WiFi Login Service")
                }
            } catch (e: Exception) {
                Log.e("BootReceiver", "Error restoring WiFi Login Service", e)
            }
        }
    }
}
