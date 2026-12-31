package com.example.cybersos.security.automatic

import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.cybersos.QrScannerSettingsRepository
import com.example.cybersos.security.engine.LocalRuleAnalyzer
import com.example.cybersos.security.engine.SecurityEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class CyberSOSNotificationListener : NotificationListenerService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val processingMutex = Mutex()

    private val repository by lazy {
        QrScannerSettingsRepository.getInstance(applicationContext)
    }

    private val processor by lazy {
        NotificationDetectionProcessor(
            ownPackageName = packageName,
            automaticDetectionManager = AutomaticDetectionManager(
                SecurityEngine(listOf(LocalRuleAnalyzer()))
            ),
            warningSink = { level ->
                AutomaticThreatWarningNotifier.show(applicationContext, level)
            },
            sourcePolicy = NotificationSourcePolicy()
        )
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        serviceScope.launch {
            processingMutex.withLock {
                try {
                    val preferences = repository.preferences.first()
                    if (!preferences.automaticNotificationDetection) return@withLock
                    if (!NotificationListenerAccess.isGranted(this@CyberSOSNotificationListener)) {
                        return@withLock
                    }
                    if (!NotificationListenerAccess.canPostWarnings(
                            this@CyberSOSNotificationListener
                        )
                    ) {
                        return@withLock
                    }
                    if (sbn.packageName == packageName) return@withLock
                    val event = sbn.toNotificationEvent()
                    processor.process(
                        event = event,
                        detectionEnabled = true,
                        notificationAccessGranted = true
                    )
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(
                        TAG,
                        "Notification processing failed (${error.javaClass.simpleName})."
                    )
                }
            }
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        serviceScope.launch {
            try {
                val preferences = repository.preferences.first()
                if (preferences.automaticNotificationDetection &&
                    NotificationListenerAccess.isGranted(this@CyberSOSNotificationListener)
                ) {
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
                    "Could not restore the notification listener (${error.javaClass.simpleName})."
                )
            }
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun StatusBarNotification.toNotificationEvent(): NotificationEvent {
        val notification = notification
        val extras = notification.extras
        return NotificationEvent(
            packageName = packageName,
            notificationKey = key,
            title = extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString(),
            text = extras?.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString(),
            bigText = extras?.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)?.toString(),
            category = notification.category,
            flags = notification.flags,
            postedAtMillis = postTime
        )
    }

    private companion object {
        const val TAG = "CyberSOSListener"
    }
}
