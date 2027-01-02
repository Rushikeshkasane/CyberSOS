package com.example.cybersos.security.automatic

import android.app.Notification
import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.cybersos.QrScannerSettingsRepository
import com.example.cybersos.security.engine.LocalRuleAnalyzer
import com.example.cybersos.security.engine.SecurityEngine
import com.example.cybersos.security.engine.ThreatLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.util.UUID

class CyberSOSNotificationListener : NotificationListenerService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val processingMutex = Mutex()

    @Volatile
    private var automaticDetectionEnabled: Boolean = false

    private val repository by lazy {
        QrScannerSettingsRepository.getInstance(applicationContext)
    }

    private val threatRepository by lazy {
        NotificationThreatRepository.getInstance(applicationContext)
    }

    private val processor by lazy {
        NotificationDetectionProcessor(
            ownPackageName = packageName,
            automaticDetectionManager = AutomaticDetectionManager(
                SecurityEngine(listOf(LocalRuleAnalyzer()))
            ),
            warningSink = { eventId, pkg, result ->
                if (NotificationListenerAccess.canPostWarnings(applicationContext)) {
                    Log.i(TAG, "Threat warning triggered: level=${result.threatLevel}")
                    AutomaticThreatWarningNotifier.show(applicationContext, result, pkg, eventId)
                } else {
                    Log.w(TAG, "Threat warning triggered (level=${result.threatLevel}), but warning permission/posting is disabled.")
                }
            },
            sourcePolicy = NotificationSourcePolicy()
        )
    }

    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "CyberSOSNotificationListener created.")
        serviceScope.launch {
            try {
                repository.preferences.collect { prefs ->
                    automaticDetectionEnabled = prefs.automaticNotificationDetection
                    Log.d(TAG, "Preferences updated: automaticNotificationDetection=$automaticDetectionEnabled")
                }
            } catch (error: Exception) {
                Log.w(TAG, "Failed to collect preferences in listener (${error.javaClass.simpleName}): ${error.message}")
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "CyberSOSNotificationListener connected to NotificationManager.")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName
        val notification = sbn.notification
        val category = notification?.category
        val hasContent = notification?.extras?.let { extras ->
            extras.getCharSequence(Notification.EXTRA_TEXT) != null ||
                extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT) != null ||
                extras.containsKey(android.app.Notification.EXTRA_MESSAGES)
        } ?: false

        Log.d(
            TAG,
            "onNotificationPosted received: pkg=$pkg, category=$category, hasContent=$hasContent, enabled=$automaticDetectionEnabled"
        )

        serviceScope.launch {
            processingMutex.withLock {
                try {
                    if (!automaticDetectionEnabled) {
                        Log.d(TAG, "Notification ignored (pkg=$pkg): automaticNotificationDetection is disabled.")
                        return@withLock
                    }
                    if (!NotificationListenerAccess.isGranted(this@CyberSOSNotificationListener)) {
                        Log.d(TAG, "Notification ignored (pkg=$pkg): notification access not granted.")
                        return@withLock
                    }
                    if (pkg == packageName) {
                        Log.d(TAG, "Notification ignored (pkg=$pkg): own package.")
                        return@withLock
                    }

                    val event = sbn.toNotificationEvent()
                    val charCount = event.content().length
                    Log.d(TAG, "Notification parsed: pkg=$pkg, category=$category, charCount=$charCount")

                    val outcome = processor.process(
                        event = event,
                        detectionEnabled = true,
                        notificationAccessGranted = true
                    )

                    when (outcome) {
                        is NotificationProcessingOutcome.Analyzed -> {
                            val threatLevel = outcome.threatResult.threatLevel
                            Log.i(
                                TAG,
                                "Notification accepted & analyzed: pkg=$pkg, category=$category, charCount=$charCount, duplicate=false, threatLevel=$threatLevel"
                            )
                            if (threatLevel == ThreatLevel.SUSPICIOUS || threatLevel == ThreatLevel.MALICIOUS) {
                                threatRepository.saveThreatWithId(event.eventId, pkg, outcome.threatResult)
                                Log.i(TAG, "Saved threat record with id=${event.eventId} for pkg=$pkg, level=$threatLevel")
                            }
                        }
                        is NotificationProcessingOutcome.Ignored -> {
                            val reason = outcome.reason
                            val isDuplicate = reason == NotificationIgnoreReason.DUPLICATE
                            Log.d(
                                TAG,
                                "Notification rejected: pkg=$pkg, category=$category, charCount=$charCount, reason=$reason, duplicate=$isDuplicate"
                            )
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.e(
                        TAG,
                        "Notification processing failed for pkg=$pkg (${error.javaClass.simpleName}): ${error.message}",
                        error
                    )
                }
            }
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.w(TAG, "CyberSOSNotificationListener disconnected from NotificationManager.")
        serviceScope.launch {
            try {
                val preferences = repository.preferences.first()
                if (preferences.automaticNotificationDetection &&
                    NotificationListenerAccess.isGranted(this@CyberSOSNotificationListener)
                ) {
                    Log.i(TAG, "Requesting rebind for CyberSOSNotificationListener...")
                    requestRebind(
                        ComponentName(
                            this@CyberSOSNotificationListener,
                            CyberSOSNotificationListener::class.java
                        )
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(
                    TAG,
                    "Could not restore the notification listener (${error.javaClass.simpleName}): ${error.message}"
                )
            }
        }
    }

    override fun onDestroy() {
        Log.i(TAG, "CyberSOSNotificationListener destroyed.")
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun StatusBarNotification.toNotificationEvent(): NotificationEvent {
        val notification = notification
        val extras = notification.extras

        val title = extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()
        val text = extras?.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString()
        val bigText = extras?.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)?.toString()

        // 1. Extract the latest message from MessagingStyle EXTRA_MESSAGES (last item is newest)
        val latestMessagingText = run {
            val messages = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                extras?.getParcelableArray(android.app.Notification.EXTRA_MESSAGES, android.os.Parcelable::class.java)
            } else {
                @Suppress("DEPRECATION")
                extras?.getParcelableArray(android.app.Notification.EXTRA_MESSAGES)
            }
            messages?.lastOrNull { it is android.os.Bundle }?.let { parcelable ->
                (parcelable as android.os.Bundle).getCharSequence("text")?.toString()
            }
        }

        // Helper to check if text is a generic system summary (e.g. "2 new messages")
        fun isGenericSummary(str: String?): Boolean {
            if (str.isNullOrBlank()) return true
            val lower = str.lowercase(Locale.getDefault())
            return lower.contains("new message") ||
                lower.matches(Regex("""^\d+\s+new\s+messages?$""")) ||
                lower.matches(Regex("""^\d+\s+messages?$"""))
        }

        val isEmail = packageName == "com.google.android.gm" || notification.category == Notification.CATEGORY_EMAIL

        val analyzedText = if (isEmail) {
            // For Gmail / Email notifications: combine Subject (title) and Body Preview (bigText or text)
            val bodyPreview = bigText?.let { bt ->
                val lines = bt.lines().filter { it.isNotBlank() }
                if (lines.size > 1) lines.joinToString(separator = "\n") else bt
            } ?: text
            listOfNotNull(title, bodyPreview).joinToString(separator = "\n").trim()
        } else {
            // For messaging apps: process bigText safely or use latestMessagingText
            val processedBigText = bigText?.let { bt ->
                val lines = bt.lines().filter { it.isNotBlank() }
                if (lines.size > 1) {
                    val lastLine = lines.last().trim()
                    val match = Regex("""^([A-Za-z0-9_ +\-.]{1,30}):\s+(.+)""").find(lastLine)
                    if (match != null) {
                        val sender = match.groupValues[1]
                        val message = match.groupValues[2]
                        if (!sender.equals("http", true) &&
                            !sender.equals("https", true) &&
                            !sender.matches(Regex("""^\d{1,2}$""")) &&
                            !sender.contains(':')) {
                            message
                        } else {
                            lastLine
                        }
                    } else {
                        lastLine
                    }
                } else {
                    bt
                }
            }

            when {
                !latestMessagingText.isNullOrBlank() -> latestMessagingText
                !processedBigText.isNullOrBlank() && !isGenericSummary(processedBigText) -> processedBigText
                !text.isNullOrBlank() && !isGenericSummary(text) -> text
                else -> processedBigText ?: text
            }
        }

        val eventId = UUID.randomUUID().toString()

        return NotificationEvent(
            eventId = eventId,
            packageName = packageName,
            notificationKey = key,
            title = if (isEmail) title else null, // Include subject title for email, omit for chat apps
            text = analyzedText,
            bigText = null, // Omit bigText to prevent historical conversation backlog from being analyzed
            category = notification.category,
            flags = notification.flags,
            postedAtMillis = postTime
        )
    }

    private companion object {
        const val TAG = "CyberSOSListener"
    }
}
