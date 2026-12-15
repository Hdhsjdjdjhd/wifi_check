package com.example

import android.content.Context
import android.content.Intent
import android.os.Build
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import com.example.data.ConfigEntity
import com.example.data.PostFieldEntity
import com.example.data.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object WifiLoginManager {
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
                // Ignore background start exceptions
                e.printStackTrace()
            }
        } else {
            context.stopService(intent)
        }
    }

    suspend fun performLogin(context: Context, config: ConfigEntity, fields: List<PostFieldEntity> = emptyList()): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        try {
            val client = OkHttpClient.Builder()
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
            val request = Request.Builder().url(urlString).post(formBuilder.build()).build()

            client.newCall(request).execute().use { response ->
                val responseBody = response.body?.string() ?: ""
                val isSuccess = response.isSuccessful
                var logBody = responseBody.take(150)
                if (config.password.isNotBlank()) {
                    logBody = logBody.replace(config.password, "••••••")
                }
                Pair(isSuccess, "Code: ${response.code}\n" + logBody)
            }
        } catch (e: Exception) {
            Pair(false, "Error: ${e.message}")
        }
    }
}
