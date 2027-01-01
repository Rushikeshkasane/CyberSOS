package com.example.cybersos.urlscanner.repository

import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.cybersos.urlscanner.model.UrlAnalysisResult
import com.example.cybersos.urlscanner.model.UrlHistoryEntry
import com.example.cybersos.urlscanner.model.UrlHistoryFilter
import com.example.cybersos.urlscanner.model.UrlRiskLevel
import org.json.JSONException
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

data class UrlHistoryState(
    val entries: List<UrlHistoryEntry> = emptyList(),
    val isLoading: Boolean = true,
    val hasError: Boolean = false
)

fun interface UrlHistoryObserver {
    fun onHistoryStateChanged(state: UrlHistoryState)
}

class UrlScanHistoryRepository private constructor(context: Context) {
    private val dao = UrlHistoryDatabase.getInstance(context).historyDao()
    private val databaseExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val observers = CopyOnWriteArraySet<UrlHistoryObserver>()

    @Volatile
    private var currentState = UrlHistoryState()

    fun addObserver(observer: UrlHistoryObserver) {
        observers.add(observer)
        mainHandler.post {
            if (observers.contains(observer)) observer.onHistoryStateChanged(currentState)
        }
    }

    fun removeObserver(observer: UrlHistoryObserver) {
        observers.remove(observer)
    }

    fun refresh() {
        publish(currentState.copy(isLoading = true, hasError = false))
        executeDatabaseOperation("load URL scan history") {
            publishLoadedEntries()
        }
    }

    fun addAnalysis(
        eventId: String,
        analysis: UrlAnalysisResult,
        scannedAtMillis: Long,
        onError: (Exception) -> Unit = {}
    ) {
        executeDatabaseOperation("save URL scan", onError) {
            dao.insert(UrlHistoryEntity.fromAnalysis(eventId, analysis, scannedAtMillis))
            publishLoadedEntries()
        }
    }

    fun delete(entryId: String) {
        executeDatabaseOperation("delete URL scan") {
            dao.delete(entryId)
            publishLoadedEntries()
        }
    }

    fun clearAll(
        onComplete: () -> Unit = {},
        onError: (Exception) -> Unit = {}
    ) {
        executeDatabaseOperation(
            operation = "clear URL scan history",
            onError = onError,
            onSuccess = onComplete
        ) {
            dao.clearAll()
            publishLoadedEntries()
        }
    }

    private fun publishLoadedEntries() {
        val entries = dao.getAllNewestFirst().map(UrlHistoryEntity::toHistoryEntry)
        publish(UrlHistoryState(entries = entries, isLoading = false))
    }

    private fun executeDatabaseOperation(
        operation: String,
        onError: (Exception) -> Unit = {},
        onSuccess: () -> Unit = {},
        action: () -> Unit
    ) {
        databaseExecutor.execute {
            try {
                action()
                mainHandler.post(onSuccess)
            } catch (error: SQLiteException) {
                reportDatabaseError(operation, error, onError)
            } catch (error: IllegalStateException) {
                reportDatabaseError(operation, error, onError)
            } catch (error: IllegalArgumentException) {
                reportDatabaseError(operation, error, onError)
            } catch (error: JSONException) {
                reportDatabaseError(operation, error, onError)
            }
        }
    }

    private fun reportDatabaseError(
        operation: String,
        error: Exception,
        onError: (Exception) -> Unit
    ) {
        Log.e(TAG, "Failed to $operation", error)
        mainHandler.post {
            val failedState = currentState.copy(isLoading = false, hasError = true)
            currentState = failedState
            notifyObservers(failedState)
            onError(error)
        }
    }

    private fun publish(state: UrlHistoryState) {
        mainHandler.post {
            currentState = state
            notifyObservers(state)
        }
    }

    private fun notifyObservers(state: UrlHistoryState) {
        observers.forEach { it.onHistoryStateChanged(state) }
    }

    companion object {
        private const val TAG = "UrlScanHistoryRepo"

        @Volatile
        private var instance: UrlScanHistoryRepository? = null

        fun getInstance(context: Context): UrlScanHistoryRepository =
            instance ?: synchronized(this) {
                instance ?: UrlScanHistoryRepository(context.applicationContext)
                    .also { instance = it }
            }
    }
}

fun filterUrlHistory(
    entries: List<UrlHistoryEntry>,
    query: String,
    filter: UrlHistoryFilter
): List<UrlHistoryEntry> {
    val normalizedQuery = query.trim().lowercase(Locale.ROOT)
    return entries.filter { entry ->
        val analysis = entry.analysis
        val matchesQuery = normalizedQuery.isEmpty() ||
            analysis.originalUrl.lowercase(Locale.ROOT).contains(normalizedQuery) ||
            analysis.domain.lowercase(Locale.ROOT).contains(normalizedQuery) ||
            analysis.hostname.lowercase(Locale.ROOT).contains(normalizedQuery) ||
            analysis.backendPrediction.orEmpty().lowercase(Locale.ROOT).contains(normalizedQuery) ||
            analysis.riskAssessment.level.name.lowercase(Locale.ROOT).contains(normalizedQuery)
        val matchesRisk = when (filter) {
            UrlHistoryFilter.ALL -> true
            UrlHistoryFilter.LOW -> analysis.riskAssessment.level == UrlRiskLevel.LOW
            UrlHistoryFilter.MEDIUM -> analysis.riskAssessment.level == UrlRiskLevel.MEDIUM
            UrlHistoryFilter.HIGH -> analysis.riskAssessment.level == UrlRiskLevel.HIGH
            UrlHistoryFilter.UNKNOWN -> analysis.riskAssessment.level == UrlRiskLevel.UNKNOWN
        }
        matchesQuery && matchesRisk
    }
}
