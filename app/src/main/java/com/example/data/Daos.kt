package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ConfigDao {
    @Query("SELECT * FROM config WHERE id = 1")
    fun getConfig(): Flow<ConfigEntity?>

    @Query("SELECT * FROM config WHERE id = 1")
    suspend fun getConfigSync(): ConfigEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveConfig(config: ConfigEntity)
}

@Dao
interface PostFieldDao {
    @Query("SELECT * FROM post_fields")
    fun getAllFields(): Flow<List<PostFieldEntity>>

    @Query("SELECT * FROM post_fields")
    suspend fun getAllFieldsSync(): List<PostFieldEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertField(field: PostFieldEntity)

    @Query("DELETE FROM post_fields WHERE id = :id")
    suspend fun deleteFieldById(id: Int)
}

@Dao
interface LogDao {
    @Query("SELECT * FROM logs ORDER BY timestamp DESC LIMIT 3")
    fun getRecentLogs(): Flow<List<LogEntity>>

    @Insert
    suspend fun insertLog(log: LogEntity)

    @Query("DELETE FROM logs WHERE id NOT IN (SELECT id FROM logs ORDER BY timestamp DESC LIMIT 3)")
    suspend fun cleanupOldLogs()
}
