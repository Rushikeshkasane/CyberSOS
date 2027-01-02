package com.example.cybersos.appscanner

import android.content.Context
import android.database.sqlite.SQLiteException
import android.util.Log
import com.example.cybersos.urlscanner.repository.UrlHistoryDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

class AppScanRepository private constructor(context: Context) {
    private val dao = UrlHistoryDatabase.getInstance(context).appScanDao()

    suspend fun saveResult(
        result: AppScanResult,
        recordId: String = UUID.randomUUID().toString()
    ): AppScanEntity? = withContext(Dispatchers.IO) {
        try {
            val entity = AppScanEntity.fromResult(recordId, result)
            dao.insert(entity)
            entity
        } catch (error: SQLiteException) {
            Log.e(TAG, "Failed to save app scan result", error)
            null
        }
    }

    suspend fun getAll(): List<AppScanEntity> = withContext(Dispatchers.IO) {
        dao.getAllNewestFirst()
    }

    suspend fun getById(id: String): AppScanEntity? = withContext(Dispatchers.IO) {
        dao.getById(id)
    }

    suspend fun deleteById(id: String): Int = withContext(Dispatchers.IO) {
        dao.deleteById(id)
    }

    suspend fun clearAll(): Int = withContext(Dispatchers.IO) {
        dao.clearAll()
    }

    companion object {
        private const val TAG = "AppScanRepository"

        @Volatile
        private var instance: AppScanRepository? = null

        fun getInstance(context: Context): AppScanRepository =
            instance ?: synchronized(this) {
                instance ?: AppScanRepository(context.applicationContext)
                    .also { instance = it }
            }
    }
}
