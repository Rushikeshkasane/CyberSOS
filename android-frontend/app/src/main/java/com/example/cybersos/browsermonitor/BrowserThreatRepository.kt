package com.example.cybersos.browsermonitor

import android.content.Context
import android.database.sqlite.SQLiteException
import android.util.Log
import com.example.cybersos.urlscanner.repository.UrlHistoryDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

class BrowserThreatRepository private constructor(context: Context) {
    private val dao = UrlHistoryDatabase.getInstance(context).browserDomainThreatDao()

    /**
     * Persists a domain analysis result. Repeated queries for the same domain within
     * [DEDUP_WINDOW_MS] increment hitCount and refresh timestamp instead of flooding history.
     */
    suspend fun recordAnalysis(result: DomainAnalysisResult): BrowserDomainThreatEntity? =
        withContext(Dispatchers.IO) {
            try {
                val existing = dao.findRecentByDomain(
                    domain = result.domain,
                    sinceMillis = result.timestampMillis - DEDUP_WINDOW_MS
                )
                if (existing != null) {
                    val updated = existing.copy(
                        timestampMillis = result.timestampMillis,
                        hitCount = existing.hitCount + 1,
                        riskLevel = result.riskLevel.name,
                        evidenceStrength = result.evidenceStrength.name,
                        score = result.score,
                        reasonsJson = BrowserDomainThreatEntity.fromAnalysis(existing.id, result).reasonsJson,
                        recommendedAction = result.recommendedAction
                    )
                    dao.update(updated)
                    updated
                } else {
                    val entity = BrowserDomainThreatEntity.fromAnalysis(
                        id = UUID.randomUUID().toString(),
                        result = result
                    )
                    dao.insert(entity)
                    entity
                }
            } catch (error: SQLiteException) {
                Log.e(TAG, "Failed to persist domain threat record", error)
                null
            }
        }

    suspend fun getAll(): List<BrowserDomainThreatEntity> = withContext(Dispatchers.IO) {
        dao.getAllNewestFirst()
    }

    suspend fun getRecent(limit: Int = 5): List<BrowserDomainThreatEntity> =
        withContext(Dispatchers.IO) {
            dao.getRecent(limit)
        }

    suspend fun getById(id: String): BrowserDomainThreatEntity? = withContext(Dispatchers.IO) {
        dao.getById(id)
    }

    suspend fun getStats(): BrowserThreatStats = withContext(Dispatchers.IO) {
        BrowserThreatStats(
            totalAnalyzed = dao.countAll(),
            suspiciousCount = dao.countByRiskLevel(DomainRiskLevel.SUSPICIOUS.name),
            highRiskCount = dao.countByRiskLevel(DomainRiskLevel.HIGH_RISK.name)
        )
    }

    suspend fun deleteById(id: String): Int = withContext(Dispatchers.IO) {
        dao.deleteById(id)
    }

    suspend fun clearAll(): Int = withContext(Dispatchers.IO) {
        dao.clearAll()
    }

    companion object {
        private const val TAG = "BrowserThreatRepo"
        private const val DEDUP_WINDOW_MS = 5 * 60 * 1000L

        @Volatile
        private var instance: BrowserThreatRepository? = null

        fun getInstance(context: Context): BrowserThreatRepository =
            instance ?: synchronized(this) {
                instance ?: BrowserThreatRepository(context.applicationContext)
                    .also { instance = it }
            }
    }
}
