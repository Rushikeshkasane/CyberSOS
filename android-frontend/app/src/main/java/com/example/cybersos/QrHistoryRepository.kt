package com.example.cybersos

import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONException
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

internal data class QrHistoryEntry(
    val id: String,
    val analysis: QrContentAnalysis,
    val scannedAtMillis: Long
)

internal enum class QrHistoryFilter {
    ALL,
    LOW,
    MEDIUM,
    HIGH
}

internal data class QrHistoryState(
    val entries: List<QrHistoryEntry> = emptyList(),
    val isLoading: Boolean = true,
    val hasError: Boolean = false
)

internal fun interface QrHistoryObserver {
    fun onHistoryStateChanged(state: QrHistoryState)
}

internal class QrScanHistoryRepository private constructor(context: Context) {
    private val dao = QrHistoryDatabase.getInstance(context).historyDao()
    private val databaseExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val observers = CopyOnWriteArraySet<QrHistoryObserver>()

    @Volatile
    private var currentState = QrHistoryState()

    fun addObserver(observer: QrHistoryObserver) {
        observers.add(observer)
        mainHandler.post {
            if (observers.contains(observer)) observer.onHistoryStateChanged(currentState)
        }
    }

    fun removeObserver(observer: QrHistoryObserver) {
        observers.remove(observer)
    }

    fun refresh() {
        publish(currentState.copy(isLoading = true, hasError = false))
        executeDatabaseOperation("load QR scan history") {
            publishLoadedEntries()
        }
    }

    fun addAnalysis(
        eventId: String,
        analysis: QrContentAnalysis,
        scannedAtMillis: Long,
        onError: (Exception) -> Unit = {}
    ) {
        executeDatabaseOperation("save QR scan", onError) {
            dao.insert(QrHistoryEntity.fromAnalysis(eventId, analysis, scannedAtMillis))
            publishLoadedEntries()
        }
    }

    fun delete(entryId: String) {
        executeDatabaseOperation("delete QR scan") {
            dao.delete(entryId)
            publishLoadedEntries()
        }
    }

    fun clearAll(
        onComplete: () -> Unit = {},
        onError: (Exception) -> Unit = {}
    ) {
        executeDatabaseOperation(
            operation = "clear QR scan history",
            onError = onError,
            onSuccess = onComplete
        ) {
            dao.clearAll()
            publishLoadedEntries()
        }
    }

    private fun publishLoadedEntries() {
        val entries = dao.getAllNewestFirst().map(QrHistoryEntity::toHistoryEntry)
        publish(QrHistoryState(entries = entries, isLoading = false))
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

    private fun publish(state: QrHistoryState) {
        mainHandler.post {
            currentState = state
            notifyObservers(state)
        }
    }

    private fun notifyObservers(state: QrHistoryState) {
        observers.forEach { it.onHistoryStateChanged(state) }
    }

    companion object {
        private const val TAG = "QrHistoryRepository"

        @Volatile
        private var instance: QrScanHistoryRepository? = null

        fun getInstance(context: Context): QrScanHistoryRepository =
            instance ?: synchronized(this) {
                instance ?: QrScanHistoryRepository(context.applicationContext)
                    .also { instance = it }
            }
    }
}

internal fun filterQrHistory(
    entries: List<QrHistoryEntry>,
    query: String,
    filter: QrHistoryFilter
): List<QrHistoryEntry> {
    val normalizedQuery = query.trim().lowercase(Locale.ROOT)
    return entries.filter { entry ->
        val analysis = entry.analysis
        val matchesQuery = normalizedQuery.isEmpty() ||
            analysis.originalPayload.lowercase(Locale.ROOT).contains(normalizedQuery) ||
            analysis.extractedDomain.orEmpty().lowercase(Locale.ROOT).contains(normalizedQuery) ||
            analysis.payloadType.name.lowercase(Locale.ROOT).contains(normalizedQuery) ||
            analysis.riskAssessment.level.name.lowercase(Locale.ROOT).contains(normalizedQuery)
        val matchesRisk = when (filter) {
            QrHistoryFilter.ALL -> true
            QrHistoryFilter.LOW -> analysis.riskAssessment.level == QrRiskLevel.LOW
            QrHistoryFilter.MEDIUM -> analysis.riskAssessment.level == QrRiskLevel.MEDIUM
            QrHistoryFilter.HIGH -> analysis.riskAssessment.level == QrRiskLevel.HIGH
        }
        matchesQuery && matchesRisk
    }
}
