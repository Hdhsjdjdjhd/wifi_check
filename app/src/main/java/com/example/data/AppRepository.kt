package com.example.data

import kotlinx.coroutines.flow.Flow

class AppRepository(private val db: AppDatabase) {
    // Note: We might switch to SettingsManager for config
    val config: Flow<ConfigEntity?> = db.configDao().getConfig()
    val postFields: Flow<List<PostFieldEntity>> = db.postFieldDao().getAllFields()
    val recentLogs: Flow<List<LogEntity>> = db.logDao().getRecentLogs()

    suspend fun saveConfig(config: ConfigEntity) {
        db.configDao().saveConfig(config)
    }

    suspend fun insertPostField(key: String, value: String) {
        db.postFieldDao().insertField(PostFieldEntity(key = key, value = value))
    }

    suspend fun deletePostField(id: Int) {
        db.postFieldDao().deleteFieldById(id)
    }
    
    suspend fun addLog(success: Boolean, responseSnippet: String) {
        db.logDao().insertLog(LogEntity(timestamp = System.currentTimeMillis(), success = success, responseSnippet = responseSnippet))
        db.logDao().cleanupOldLogs()
    }
}
