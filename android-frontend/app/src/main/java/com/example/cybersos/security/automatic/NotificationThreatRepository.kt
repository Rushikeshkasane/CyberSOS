package com.example.cybersos.security.automatic

import android.content.Context
import com.example.cybersos.security.engine.ThreatResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

internal data class NotificationThreatRecord(
    val id: String,
    val packageName: String,
    val threatResult: ThreatResult,
    val timestampMillis: Long
)

internal class NotificationThreatRepository private constructor(context: Context) {
    private val dao = NotificationThreatDatabase.getInstance(context).threatDao()

    suspend fun getAllThreats(): List<NotificationThreatRecord> = withContext(Dispatchers.IO) {
        dao.getAllNewestFirst().map { entity ->
            NotificationThreatRecord(
                id = entity.id,
                packageName = entity.packageName,
                threatResult = entity.toThreatResult(),
                timestampMillis = entity.timestampMillis
            )
        }
    }

    suspend fun getThreatById(id: String): NotificationThreatRecord? = withContext(Dispatchers.IO) {
        dao.getById(id)?.let { entity ->
            NotificationThreatRecord(
                id = entity.id,
                packageName = entity.packageName,
                threatResult = entity.toThreatResult(),
                timestampMillis = entity.timestampMillis
            )
        }
    }

    suspend fun saveThreat(packageName: String, result: ThreatResult, timestampMillis: Long = System.currentTimeMillis()): String = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        saveThreatWithId(id, packageName, result, timestampMillis)
    }

    suspend fun saveThreatWithId(id: String, packageName: String, result: ThreatResult, timestampMillis: Long = System.currentTimeMillis()): String = withContext(Dispatchers.IO) {
        val entity = NotificationThreatEntity.fromThreatResult(id, packageName, result, timestampMillis)
        dao.insert(entity)
        id
    }

    suspend fun deleteThreat(id: String) = withContext(Dispatchers.IO) {
        dao.delete(id)
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        dao.clearAll()
    }

    companion object {
        @Volatile
        private var instance: NotificationThreatRepository? = null

        fun getInstance(context: Context): NotificationThreatRepository =
            instance ?: synchronized(this) {
                instance ?: NotificationThreatRepository(context.applicationContext)
                    .also { instance = it }
            }
    }
}
