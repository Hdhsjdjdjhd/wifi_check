package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.SettingsManager
import com.example.data.AppRepository
import com.example.data.ConfigEntity
import com.example.data.PostFieldEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class MainViewModel(private val repository: AppRepository, private val settingsManager: SettingsManager) : ViewModel() {

    val config: StateFlow<ConfigEntity> = settingsManager.configState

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

    fun saveConfig(newConfig: ConfigEntity) {
        settingsManager.saveConfig(newConfig)
    }

    fun addPostField(key: String, value: String) {
        viewModelScope.launch {
            repository.insertPostField(key, value)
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
        
        if (currentConfig.loginUrl.isBlank()) {
            onResult("Error: Login URL is empty")
            return
        }

        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val client = OkHttpClient.Builder()
                        .connectTimeout(5, TimeUnit.SECONDS)
                        .readTimeout(5, TimeUnit.SECONDS)
                        .writeTimeout(5, TimeUnit.SECONDS)
                        .build()

                    val formBuilder = FormBody.Builder()
                    if (currentConfig.username.isNotBlank()) formBuilder.add("username", currentConfig.username)
                    if (currentConfig.password.isNotBlank()) formBuilder.add("password", currentConfig.password)
                    fields.forEach { formBuilder.add(it.key, it.value) }
                    if (currentConfig.includeTimestamp && currentConfig.timestampFieldName.isNotBlank()) {
                        formBuilder.add(currentConfig.timestampFieldName, System.currentTimeMillis().toString())
                    }

                    var urlString = currentConfig.loginUrl
                    if (!urlString.startsWith("http://") && !urlString.startsWith("https://")) {
                        urlString = "http://$urlString"
                    }
                    val request = try {
                        Request.Builder().url(urlString).post(formBuilder.build()).build()
                    } catch (e: Exception) {
                        repository.addLog(false, "Invalid URL")
                        return@withContext "Error: Invalid URL"
                    }
                    client.newCall(request).execute().use { response ->
                        val responseBody = response.body?.string() ?: ""
                        val isSuccess = response.isSuccessful
                        
                        var logBody = responseBody.take(150)
                        if (currentConfig.password.isNotBlank()) {
                            logBody = logBody.replace(currentConfig.password, "••••••")
                        }
                        
                        var resultBody = responseBody.take(100)
                        if (currentConfig.password.isNotBlank()) {
                            resultBody = resultBody.replace(currentConfig.password, "••••••")
                        }

                        repository.addLog(isSuccess, "Code: ${response.code}\n" + logBody)
                        "Code: ${response.code}\nResponse: $resultBody"
                    }
                } catch (e: Exception) {
                    repository.addLog(false, "Exception: ${e.message}")
                    "Error: ${e.message}"
                }
            }
            onResult(result)
        }
    }
}
