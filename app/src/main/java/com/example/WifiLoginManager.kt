package com.example

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.util.Log
import com.example.data.ConfigEntity
import com.example.data.PostFieldEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit

data class LoginResult(
    val success: Boolean,
    val httpCode: Int?,
    val statusSummary: String,
    val logSnippet: String,
    val rawBody: String,
    val dialogSummary: String
)

object WifiLoginManager {
    private const val TAG = "WifiLoginManager"
    private const val MAX_RETRY_ATTEMPTS = 3
    private const val GENERATE_204_URL = "http://connectivitycheck.gstatic.com/generate_204"

    private val STATUS_TAG_REGEX = Regex(
        "<status>\\s*(?:<!\\[CDATA\\[)?(.*?)(?:\\]\\]>)?\\s*</status>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val MESSAGE_TAG_REGEX = Regex(
        "<message>\\s*(?:<!\\[CDATA\\[)?(.*?)(?:\\]\\]>)?\\s*</message>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    private val FAILURE_STATUS_TOKENS = setOf(
        "LOGIN_FAILED",
        "FAILED",
        "FAIL",
        "ERROR",
        "DENIED",
        "INVALID"
    )

    private val FAILURE_BODY_PHRASES = listOf(
        "login_failed",
        "invalid user name",
        "invalid username",
        "invalid password",
        "invalid credentials",
        "maximum login limit",
        "max login limit",
        "data transfer has been exceeded",
        "account has expired",
        "authentication failed",
        "you could not be logged on"
    )

    val sharedHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    fun setServiceEnabled(context: Context, enabled: Boolean) {
        val intent = Intent(context, WifiForegroundService::class.java)
        if (enabled) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Unable to start foreground service from current state", e)
            }
        } else {
            context.stopService(intent)
        }
    }

    fun normalizePortalUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "http://$trimmed"
        }
    }

    fun buildWifiClient(network: Network, followRedirects: Boolean = true): OkHttpClient {
        return sharedHttpClient.newBuilder()
            .socketFactory(network.socketFactory)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    return network.getAllByName(hostname).toList()
                }
            })
            .followRedirects(followRedirects)
            .followSslRedirects(followRedirects)
            .build()
    }

    suspend fun checkSessionAlive(network: Network): Boolean = withContext(Dispatchers.IO) {
        try {
            val client = buildWifiClient(network, followRedirects = false)
            val request = Request.Builder()
                .url(GENERATE_204_URL)
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                response.code == 204
            }
        } catch (e: Exception) {
            Log.d(TAG, "Keep-alive connectivity check failed: ${e.message}")
            false
        }
    }

    suspend fun performLogin(
        context: Context,
        config: ConfigEntity,
        fields: List<PostFieldEntity> = emptyList(),
        network: Network? = null,
        modeOverride: String? = null,
        gatewayIp: String? = null,
        logPrefix: String? = null
    ): LoginResult = withContext(Dispatchers.IO) {
        val isLogout = modeOverride == "193"
        val normalizedUrl = normalizePortalUrl(config.loginUrl)
        if (normalizedUrl.isEmpty()) {
            return@withContext LoginResult(
                success = false,
                httpCode = null,
                statusSummary = "Login URL is empty",
                logSnippet = "Error: Login URL is empty",
                rawBody = "",
                dialogSummary = "Error: Login URL is empty"
            )
        }

        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val wifiNetwork = network ?: WifiNetworkHelper.findWifiNetwork(context)
        if (wifiNetwork == null) {
            val msg = "Wi-Fi is not connected. Connect to Wi-Fi and try again."
            return@withContext LoginResult(
                success = false,
                httpCode = null,
                statusSummary = "Wi-Fi not connected",
                logSnippet = "Error: $msg",
                rawBody = "",
                dialogSummary = "Error: $msg"
            )
        }

        val resolvedGateway = gatewayIp ?: connectivityManager?.let {
            WifiNetworkHelper.getGatewayIp(it.getLinkProperties(wifiNetwork))
        }

        val trimmedUsername = config.username.trim()
        val formBuilder = FormBody.Builder()
        if (trimmedUsername.isNotEmpty()) formBuilder.add("username", trimmedUsername)
        if (config.password.isNotBlank()) formBuilder.add("password", config.password)

        fields.forEach { field ->
            val key = field.key.trim()
            val value = field.value.trim()
            if (key.isNotEmpty()) {
                if (modeOverride != null && key.equals("mode", ignoreCase = true)) {
                    return@forEach
                }
                formBuilder.add(key, value)
            }
        }

        if (modeOverride != null) {
            formBuilder.add("mode", modeOverride)
        }

        val timestampKey = config.timestampFieldName.trim()
        if (config.includeTimestamp && timestampKey.isNotEmpty()) {
            formBuilder.add(timestampKey, System.currentTimeMillis().toString())
        }

        val request = try {
            Request.Builder()
                .url(normalizedUrl)
                .post(formBuilder.build())
                .build()
        } catch (e: Exception) {
            val msg = "Invalid URL: ${e.message ?: normalizedUrl}"
            return@withContext LoginResult(
                success = false,
                httpCode = null,
                statusSummary = "Invalid URL",
                logSnippet = "Error: $msg",
                rawBody = "",
                dialogSummary = "Error: Invalid URL"
            )
        }

        val client = buildWifiClient(wifiNetwork)
        var lastException: Exception? = null

        for (attempt in 1..MAX_RETRY_ATTEMPTS) {
            try {
                client.newCall(request).execute().use { response ->
                    val rawResponseBody = response.body?.string() ?: ""
                    val maskedBody = maskSecret(rawResponseBody, config.password)

                    val extractedStatus = extractXmlTag(STATUS_TAG_REGEX, maskedBody)
                    val extractedMessage = extractXmlTag(MESSAGE_TAG_REGEX, maskedBody)
                    val portalFailure = detectPortalFailure(extractedStatus, maskedBody)
                    val isSuccess = response.isSuccessful && !portalFailure

                    if (isSuccess && !isLogout && connectivityManager != null) {
                        try {
                            connectivityManager.reportNetworkConnectivity(wifiNetwork, true)
                        } catch (e: Exception) {
                            Log.w(TAG, "reportNetworkConnectivity failed: ${e.message}")
                        }
                    }

                    val statusSummary = when {
                        !extractedMessage.isNullOrBlank() -> extractedMessage
                        !extractedStatus.isNullOrBlank() -> extractedStatus
                        isSuccess && isLogout -> "Logged out (HTTP ${response.code})"
                        isSuccess -> "Success (HTTP ${response.code})"
                        else -> "HTTP ${response.code}"
                    }

                    val snippetLines = mutableListOf<String>()
                    if (!logPrefix.isNullOrBlank()) snippetLines.add(logPrefix)
                    if (!resolvedGateway.isNullOrBlank()) snippetLines.add("Gateway: $resolvedGateway")
                    snippetLines.add("Code: ${response.code}")
                    if (!extractedStatus.isNullOrBlank()) snippetLines.add("Status: $extractedStatus")
                    if (!extractedMessage.isNullOrBlank()) snippetLines.add("Message: $extractedMessage")
                    if (maskedBody.isNotBlank()) {
                        snippetLines.add(maskedBody.take(400))
                    }

                    val dialogSummary = buildString {
                        append(if (isLogout) "Logout " else "Login ")
                        append(if (isSuccess) "Succeeded" else "Failed")
                        append(" (Code: ${response.code})")
                        if (!extractedStatus.isNullOrBlank()) {
                            append("\nStatus: $extractedStatus")
                        }
                        if (!extractedMessage.isNullOrBlank()) {
                            append("\nMessage: $extractedMessage")
                        } else if (maskedBody.isNotBlank()) {
                            append("\nResponse: ${maskedBody.take(160)}")
                        }
                    }

                    return@withContext LoginResult(
                        success = isSuccess,
                        httpCode = response.code,
                        statusSummary = statusSummary,
                        logSnippet = snippetLines.joinToString("\n"),
                        rawBody = maskedBody,
                        dialogSummary = dialogSummary
                    )
                }
            } catch (e: IOException) {
                lastException = e
                Log.w(TAG, "Attempt $attempt/$MAX_RETRY_ATTEMPTS failed: ${e.message}")
                if (attempt < MAX_RETRY_ATTEMPTS) {
                    delay(600L * attempt)
                }
            } catch (e: Exception) {
                lastException = e
                break
            }
        }

        val errMsg = lastException?.message ?: "Network error"
        val snippetLines = mutableListOf<String>()
        if (!logPrefix.isNullOrBlank()) snippetLines.add(logPrefix)
        if (!resolvedGateway.isNullOrBlank()) snippetLines.add("Gateway: $resolvedGateway")
        snippetLines.add("Error: $errMsg")

        LoginResult(
            success = false,
            httpCode = null,
            statusSummary = errMsg,
            logSnippet = snippetLines.joinToString("\n"),
            rawBody = "",
            dialogSummary = "Error: $errMsg"
        )
    }

    private fun extractXmlTag(regex: Regex, body: String): String? {
        val raw = regex.find(body)?.groupValues?.getOrNull(1)?.trim()
        return raw?.takeIf { it.isNotEmpty() }
    }

    private fun detectPortalFailure(extractedStatus: String?, body: String): Boolean {
        if (!extractedStatus.isNullOrBlank()) {
            val upper = extractedStatus.uppercase()
            if (FAILURE_STATUS_TOKENS.any { upper == it || upper.contains("FAIL") || upper.contains("ERROR") }) {
                return true
            }
        }
        val lowerBody = body.lowercase()
        return FAILURE_BODY_PHRASES.any { phrase -> lowerBody.contains(phrase) }
    }

    private fun maskSecret(text: String, password: String): String {
        if (password.isBlank()) return text
        return text.replace(password, "••••••")
    }
}
