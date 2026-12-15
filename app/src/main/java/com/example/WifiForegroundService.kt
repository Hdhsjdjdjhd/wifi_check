package com.example

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.data.AppDatabase
import com.example.data.LogEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class WifiForegroundService : Service() {
    companion object {
        const val CHANNEL_ID = "WifiForegroundServiceChannel"
        const val TAG = "WifiForegroundService"
        private const val FOREGROUND_NOTIFICATION_ID = 1
        private const val KEEP_ALIVE_INTERVAL_MS = 5 * 60 * 1000L
        private const val FALLBACK_PORTAL_URL = "http://connectivitycheck.gstatic.com/generate_204"
    }

    private lateinit var connectivityManager: ConnectivityManager
    private lateinit var settingsManager: SettingsManager
    private lateinit var db: AppDatabase

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val handledNetworks = ConcurrentHashMap.newKeySet<Long>()
    private val pendingJobs = ConcurrentHashMap<Long, Job>()
    private val keepAliveJobs = ConcurrentHashMap<Long, Job>()
    private val matchedNetworks = ConcurrentHashMap<Long, Network>()
    private val networkCaps = ConcurrentHashMap<Long, NetworkCapabilities>()
    private val networkLinks = ConcurrentHashMap<Long, LinkProperties>()

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var isCallbackRegistered = false

    override fun onCreate() {
        super.onCreate()
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        settingsManager = SettingsManager.getInstance(this)
        db = AppDatabase.getDatabase(this)
        createNotificationChannel()

        serviceScope.launch {
            settingsManager.configState
                .map {
                    Triple(
                        WifiNetworkHelper.normalizeGatewayIp(it.targetGatewayIp),
                        it.captivePortalOnly,
                        it.sessionKeepAliveEnabled
                    )
                }
                .distinctUntilChanged()
                .collect { (targetGateway, captivePortalOnly, keepAliveEnabled) ->
                    updateForegroundNotification(targetGateway, captivePortalOnly, keepAliveEnabled)
                    if (!keepAliveEnabled) {
                        stopAllKeepAlives()
                    } else {
                        matchedNetworks.forEach { (key, net) ->
                            if (!keepAliveJobs.containsKey(key)) {
                                startKeepAliveLoop(net)
                            }
                        }
                    }
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val config = settingsManager.loadConfig()
        val targetGateway = WifiNetworkHelper.normalizeGatewayIp(config.targetGatewayIp)
        val notification = buildForegroundNotification(
            targetGateway,
            config.captivePortalOnly,
            config.sessionKeepAliveEnabled
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                FOREGROUND_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(FOREGROUND_NOTIFICATION_ID, notification)
        }

        if (!isCallbackRegistered) {
            registerWifiCallback()
        }

        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterWifiCallback()
        pendingJobs.values.forEach { it.cancel() }
        pendingJobs.clear()
        stopAllKeepAlives()
        matchedNetworks.clear()
        handledNetworks.clear()
        networkCaps.clear()
        networkLinks.clear()
        serviceScope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun registerWifiCallback() {
        if (isCallbackRegistered) {
            unregisterWifiCallback()
        }
        handledNetworks.clear()
        matchedNetworks.clear()
        networkCaps.clear()
        networkLinks.clear()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val key = network.networkHandle
                Log.d(TAG, "Wi-Fi available (handle=$key)")
                connectivityManager.getNetworkCapabilities(network)?.let { networkCaps[key] = it }
                connectivityManager.getLinkProperties(network)?.let { networkLinks[key] = it }
                evaluateAndTriggerLogin(network)
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                val key = network.networkHandle
                networkCaps[key] = networkCapabilities
                if (!networkLinks.containsKey(key)) {
                    connectivityManager.getLinkProperties(network)?.let { networkLinks[key] = it }
                }
                evaluateAndTriggerLogin(network)
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                val key = network.networkHandle
                networkLinks[key] = linkProperties
                if (!networkCaps.containsKey(key)) {
                    connectivityManager.getNetworkCapabilities(network)?.let { networkCaps[key] = it }
                }
                evaluateAndTriggerLogin(network)
            }

            override fun onLost(network: Network) {
                val key = network.networkHandle
                Log.d(TAG, "Wi-Fi lost (handle=$key)")
                handledNetworks.remove(key)
                matchedNetworks.remove(key)
                networkCaps.remove(key)
                networkLinks.remove(key)
                pendingJobs.remove(key)?.cancel()
                keepAliveJobs.remove(key)?.cancel()
            }
        }

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()

        try {
            connectivityManager.registerNetworkCallback(request, callback)
            networkCallback = callback
            isCallbackRegistered = true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register network callback", e)
        }
    }

    private fun unregisterWifiCallback() {
        val callback = networkCallback
        if (isCallbackRegistered && callback != null) {
            try {
                connectivityManager.unregisterNetworkCallback(callback)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to unregister network callback", e)
            }
        }
        isCallbackRegistered = false
        networkCallback = null
    }

    private fun stopAllKeepAlives() {
        keepAliveJobs.values.forEach { it.cancel() }
        keepAliveJobs.clear()
    }

    private fun evaluateAndTriggerLogin(network: Network) {
        val key = network.networkHandle
        if (handledNetworks.contains(key)) return

        val config = settingsManager.loadConfig()
        if (!config.isServiceEnabled || config.loginUrl.isBlank()) return

        val caps = networkCaps[key] ?: connectivityManager.getNetworkCapabilities(network)
        val links = networkLinks[key] ?: connectivityManager.getLinkProperties(network)

        val currentGateway = WifiNetworkHelper.getGatewayIp(links)
        val targetGateway = WifiNetworkHelper.normalizeGatewayIp(config.targetGatewayIp)

        // 1. Check Target Router Gateway IP(s) / subnet prefix (if configured)
        if (targetGateway.isNotEmpty()) {
            if (currentGateway == null) {
                // Wait for onLinkPropertiesChanged to deliver the gateway IP
                return
            }
            if (!WifiNetworkHelper.isGatewayMatch(currentGateway, targetGateway)) {
                if (handledNetworks.add(key)) {
                    val reason = "Skipped: Gateway $currentGateway does not match target ($targetGateway)"
                    Log.d(TAG, reason)
                    logSkippedReason(reason)
                }
                return
            }
        }

        // 2. Check Captive Portal requirement (if enabled)
        if (config.captivePortalOnly) {
            if (!WifiNetworkHelper.isCaptivePortal(caps)) {
                if (WifiNetworkHelper.isValidated(caps)) {
                    if (handledNetworks.add(key)) {
                        val gatewaySuffix = if (!currentGateway.isNullOrBlank()) " (Gateway: $currentGateway)" else ""
                        val reason = "Skipped: Wi-Fi already has internet, no captive portal$gatewaySuffix"
                        Log.d(TAG, reason)
                        logSkippedReason(reason)
                    }
                }
                return
            }
        }

        if (!handledNetworks.add(key)) return
        matchedNetworks[key] = network

        pendingJobs[key]?.cancel()
        pendingJobs[key] = serviceScope.launch {
            handleWifiConnected(network, currentGateway)
            pendingJobs.remove(key)
            if (settingsManager.loadConfig().sessionKeepAliveEnabled && matchedNetworks.containsKey(key)) {
                startKeepAliveLoop(network)
            }
        }
    }

    private fun logSkippedReason(reason: String) {
        serviceScope.launch {
            try {
                db.logDao().insertLog(
                    LogEntity(
                        timestamp = System.currentTimeMillis(),
                        success = true,
                        responseSnippet = reason
                    )
                )
                db.logDao().cleanupOldLogs()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to log skipped event", e)
            }
        }
    }

    private fun startKeepAliveLoop(network: Network) {
        val key = network.networkHandle
        keepAliveJobs[key]?.cancel()
        keepAliveJobs[key] = serviceScope.launch {
            while (isActive && matchedNetworks.containsKey(key)) {
                delay(KEEP_ALIVE_INTERVAL_MS)
                val config = settingsManager.loadConfig()
                if (!config.isServiceEnabled || !config.sessionKeepAliveEnabled || config.loginUrl.isBlank()) {
                    break
                }
                val isAlive = WifiLoginManager.checkSessionAlive(network)
                if (!isAlive) {
                    Log.d(TAG, "Session keep-alive check failed; re-authenticating on Wi-Fi")
                    val currentGateway = WifiNetworkHelper.getGatewayIp(
                        networkLinks[key] ?: connectivityManager.getLinkProperties(network)
                    )
                    val fields = db.postFieldDao().getAllFieldsSync()
                    val result = WifiLoginManager.performLogin(
                        context = this@WifiForegroundService,
                        config = config,
                        fields = fields,
                        network = network,
                        gatewayIp = currentGateway,
                        logPrefix = "Keep-Alive Re-login"
                    )
                    db.logDao().insertLog(
                        LogEntity(
                            timestamp = System.currentTimeMillis(),
                            success = result.success,
                            responseSnippet = result.logSnippet
                        )
                    )
                    db.logDao().cleanupOldLogs()

                    val notifTitle = if (result.success) {
                        "Session restored"
                    } else {
                        "Session re-login failed"
                    }
                    showStatusNotification(
                        title = notifTitle,
                        message = result.statusSummary,
                        isFailure = !result.success,
                        portalUrl = config.loginUrl
                    )
                }
            }
            keepAliveJobs.remove(key)
        }
    }

    private suspend fun handleWifiConnected(network: Network, gatewayIp: String?) {
        val config = settingsManager.loadConfig()
        if (!config.isServiceEnabled || config.loginUrl.isBlank()) return

        val fields = db.postFieldDao().getAllFieldsSync()

        // Allow DHCP/portal routing to settle briefly before firing the POST
        delay(1200)

        val result = WifiLoginManager.performLogin(
            context = this,
            config = config,
            fields = fields,
            network = network,
            gatewayIp = gatewayIp
        )

        db.logDao().insertLog(
            LogEntity(
                timestamp = System.currentTimeMillis(),
                success = result.success,
                responseSnippet = result.logSnippet
            )
        )
        db.logDao().cleanupOldLogs()

        val notifTitle = if (result.success) {
            if (!gatewayIp.isNullOrBlank()) "Login successful ($gatewayIp)" else "Login successful"
        } else {
            if (!gatewayIp.isNullOrBlank()) "Login failed ($gatewayIp)" else "Login failed"
        }
        showStatusNotification(
            title = notifTitle,
            message = result.statusSummary,
            isFailure = !result.success,
            portalUrl = config.loginUrl
        )
    }

    private fun buildForegroundNotification(
        targetGateway: String,
        captivePortalOnly: Boolean,
        keepAliveEnabled: Boolean
    ): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val baseText = when {
            targetGateway.isNotEmpty() && captivePortalOnly ->
                getString(R.string.notification_monitoring_gateway_portal, targetGateway)
            targetGateway.isNotEmpty() ->
                getString(R.string.notification_monitoring_gateway, targetGateway)
            captivePortalOnly ->
                getString(R.string.notification_monitoring_portal)
            else ->
                getString(R.string.notification_monitoring_any)
        }
        val contentText = if (keepAliveEnabled) "$baseText • Keep-Alive" else baseText

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(contentText)
            .setSmallIcon(R.drawable.ic_qs_tile)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateForegroundNotification(
        targetGateway: String,
        captivePortalOnly: Boolean,
        keepAliveEnabled: Boolean
    ) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(
            FOREGROUND_NOTIFICATION_ID,
            buildForegroundNotification(targetGateway, captivePortalOnly, keepAliveEnabled)
        )
    }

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

    private fun showStatusNotification(
        title: String,
        message: String,
        isFailure: Boolean,
        portalUrl: String
    ) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notifId = System.currentTimeMillis().toInt()
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_qs_tile)
            .setContentTitle(title)
            .setContentText(message)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)

        if (isFailure) {
            val resolvedUrl = WifiLoginManager.normalizePortalUrl(portalUrl).ifEmpty { FALLBACK_PORTAL_URL }
            val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(resolvedUrl)).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            val openPortalIntent = PendingIntent.getActivity(
                this,
                notifId,
                browserIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(
                0,
                getString(R.string.notification_action_open_portal),
                openPortalIntent
            )
        }

        manager.notify(notifId, builder.build())
    }
}
