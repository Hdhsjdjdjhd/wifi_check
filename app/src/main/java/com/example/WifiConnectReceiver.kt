package com.example

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

// Leftover from previous implementation, keeping it around if needed, but the active logic is in WifiForegroundService
class WifiConnectReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_WIFI_CONNECTED = "com.example.ACTION_WIFI_CONNECTED"
    }
    override fun onReceive(context: Context, intent: Intent) {}
}
