package com.example

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.data.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class WifiForegroundService : Service() {
    companion object {
        const val CHANNEL_ID = "WifiForegroundServiceChannel"
        const val TAG = "WifiForegroundService"
    }

    private lateinit var connectivityManager: ConnectivityManager
    private lateinit var settingsManager: SettingsManager
    private lateinit var db: AppDatabase

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            super.onAvailable(network)
            Log.d(TAG, "Network available, handling connection")
            CoroutineScope(Dispatchers.IO).launch {
                handleWifiConnected(network)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        settingsManager = SettingsManager.getInstance(this)
        db = AppDatabase.getDatabase(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("WiFi Auto Login")
            .setContentText("Monitoring WiFi connections...")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
            
        // Use FOREGROUND_SERVICE_CONNECTED_DEVICE if requested, but let's stick to standard startForeground for older APIs, and it works without type on Android 13-
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(1, notification)
        }

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        try {
            connectivityManager.registerNetworkCallback(request, networkCallback)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register network callback", e)
        }

        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to unregister network callback", e)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val serviceChannel = NotificationChannel(
                CHANNEL_ID,
                "WiFi Login Service Channel",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(serviceChannel)
        }
    }

    private suspend fun handleWifiConnected(network: Network) {
        val config = settingsManager.loadConfig()
        if (!config.isServiceEnabled || config.loginUrl.isBlank()) return

        val fields = db.postFieldDao().getAllFieldsSync()

        delay(3000)

        val client = OkHttpClient.Builder()
            .socketFactory(network.socketFactory)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()

        val formBuilder = FormBody.Builder()
        if (config.username.isNotBlank()) formBuilder.add("username", config.username)
        if (config.password.isNotBlank()) formBuilder.add("password", config.password)
        fields.forEach { formBuilder.add(it.key, it.value) }
        if (config.includeTimestamp && config.timestampFieldName.isNotBlank()) {
            formBuilder.add(config.timestampFieldName, System.currentTimeMillis().toString())
        }

        var urlString = config.loginUrl
        if (!urlString.startsWith("http://") && !urlString.startsWith("https://")) {
            urlString = "http://$urlString"
        }
        val request = try {
            Request.Builder().url(urlString).post(formBuilder.build()).build()
        } catch (e: Exception) {
            Log.e(TAG, "Invalid URL", e)
            return
        }

        try {
            client.newCall(request).execute().use { response ->
                val responseBody = response.body?.string() ?: ""
                val isSuccess = response.isSuccessful
                
                var logBody = responseBody.take(150)
                if (config.password.isNotBlank()) {
                    logBody = logBody.replace(config.password, "••••••")
                }
                
                db.logDao().insertLog(com.example.data.LogEntity(
                    timestamp = System.currentTimeMillis(),
                    success = isSuccess,
                    responseSnippet = "Code: ${response.code}\n" + logBody
                ))
                db.logDao().cleanupOldLogs()

                showStatusNotification(
                    if (isSuccess) "Login successful" else "Login failed",
                    "Code: ${response.code}"
                )
            }
        } catch (e: Exception) {
            Log.d(TAG, "Host unreachable or timeout: ${e.message}")
        }
    }

    private fun showStatusNotification(title: String, message: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(message)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .build()
        manager.notify(System.currentTimeMillis().toInt(), notification)
    }
}
