package com.example.cybersos.security.automatic

import android.app.Notification
import com.example.cybersos.security.engine.AnalysisStatus
import com.example.cybersos.security.engine.ThreatLevel
import java.security.MessageDigest

internal data class NotificationEvent(
    val packageName: String,
    val notificationKey: String,
    val title: String?,
    val text: String?,
    val bigText: String?,
    val category: String?,
    val flags: Int,
    val postedAtMillis: Long
) {
    fun content(): String = listOfNotNull(title, text, bigText)
        .joinToString(separator = "\n")
        .trim()
}

internal enum class NotificationIgnoreReason {
    DISABLED,
    PERMISSION_NOT_GRANTED,
    OWN_APP,
    EMPTY,
    SENSITIVE_CONTENT,
    SOURCE_NOT_ALLOWED,
    DUPLICATE
}

internal sealed interface NotificationProcessingOutcome {
    data class Analyzed(
        val resultThreatLevel: ThreatLevel,
        val resultStatus: AnalysisStatus
    ) : NotificationProcessingOutcome

    data class Ignored(val reason: NotificationIgnoreReason) : NotificationProcessingOutcome
}

internal data class NotificationSourcePolicy(
    val allowedCategories: Set<String> = DEFAULT_CATEGORIES,
    val allowedPackageNames: Set<String> = emptySet()
) {
    fun allows(event: NotificationEvent, ownPackageName: String): Boolean {
        if (event.packageName.isBlank() || event.packageName == ownPackageName) return false
        if (event.category !in allowedCategories) return false
        if (allowedPackageNames.isNotEmpty() &&
            event.packageName !in allowedPackageNames
        ) {
            return false
        }
        return (event.flags and Notification.FLAG_ONGOING_EVENT) == 0 &&
            (event.flags and Notification.FLAG_GROUP_SUMMARY) == 0
    }

    companion object {
        val DEFAULT_CATEGORIES = setOf(
            Notification.CATEGORY_MESSAGE,
            Notification.CATEGORY_EMAIL,
            Notification.CATEGORY_SOCIAL
        )
    }
}

internal object NotificationContentPrivacyFilter {
    private val sensitiveTerms = Regex(
        """\b(?:otps?|one[- ]time (?:passwords?|passcodes?|codes?)|passwords?|passcodes?|pins?|verification (?:codes?|numbers?)|authentication (?:codes?|numbers?)|security (?:codes?|numbers?))\b""",
        RegexOption.IGNORE_CASE
    )
    private val numericCode = Regex(
        """\b(?:code|passcode|pin)\b\D{0,20}\b\d{4,8}\b|\b\d{4,8}\b\D{0,20}\b(?:code|passcode|pin)\b""",
        RegexOption.IGNORE_CASE
    )

    fun containsSensitiveContent(content: String): Boolean =
        sensitiveTerms.containsMatchIn(content) || numericCode.containsMatchIn(content)
}

internal class NotificationDeduplicator(
    private val retentionMillis: Long = DEFAULT_RETENTION_MILLIS,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES
) {
    private val seen = LinkedHashMap<String, Long>(maxEntries, 0.75f, true)

    @Synchronized
    fun isDuplicate(event: NotificationEvent, content: String, nowMillis: Long): Boolean {
        val expiredKeys = seen.filterValues { timestamp ->
            nowMillis >= timestamp && nowMillis - timestamp > retentionMillis
        }.keys
        expiredKeys.forEach(seen::remove)

        val fingerprint = fingerprint(event.packageName, event.notificationKey, content)
        if (fingerprint in seen) return true

        seen[fingerprint] = nowMillis
        while (seen.size > maxEntries) {
            seen.remove(seen.entries.first().key)
        }
        return false
    }

    private fun fingerprint(packageName: String, key: String, content: String): String {
        val bytes = "$packageName\u0000$key\u0000$content".toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString(separator = "") { byte -> "%02x".format(byte) }
    }

    private companion object {
        const val DEFAULT_RETENTION_MILLIS = 5 * 60 * 1000L
        const val DEFAULT_MAX_ENTRIES = 256
    }
}

internal class NotificationDetectionProcessor(
    private val ownPackageName: String,
    private val automaticDetectionManager: AutomaticDetectionManager,
    private val warningSink: (ThreatLevel) -> Unit,
    private val sourcePolicy: NotificationSourcePolicy = NotificationSourcePolicy(),
    private val deduplicator: NotificationDeduplicator = NotificationDeduplicator()
) {
    fun process(
        event: NotificationEvent,
        detectionEnabled: Boolean,
        notificationAccessGranted: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    ): NotificationProcessingOutcome {
        if (!detectionEnabled) return ignored(NotificationIgnoreReason.DISABLED)
        if (!notificationAccessGranted) {
            return ignored(NotificationIgnoreReason.PERMISSION_NOT_GRANTED)
        }
        if (event.packageName == ownPackageName) return ignored(NotificationIgnoreReason.OWN_APP)

        val content = event.content()
        if (content.isBlank()) return ignored(NotificationIgnoreReason.EMPTY)
        if (NotificationContentPrivacyFilter.containsSensitiveContent(content)) {
            return ignored(NotificationIgnoreReason.SENSITIVE_CONTENT)
        }
        if (!sourcePolicy.allows(event, ownPackageName)) {
            return ignored(NotificationIgnoreReason.SOURCE_NOT_ALLOWED)
        }
        if (deduplicator.isDuplicate(event, content, nowMillis)) {
            return ignored(NotificationIgnoreReason.DUPLICATE)
        }

        val result = automaticDetectionManager.analyzeNotificationContent(
            content = content.take(MAX_ANALYZED_CONTENT_LENGTH),
            timestampMillis = event.postedAtMillis
        )
        if (result.threatLevel == ThreatLevel.SUSPICIOUS ||
            result.threatLevel == ThreatLevel.MALICIOUS
        ) {
            warningSink(result.threatLevel)
        }
        return NotificationProcessingOutcome.Analyzed(
            resultThreatLevel = result.threatLevel,
            resultStatus = result.analysisStatus
        )
    }

    private fun ignored(reason: NotificationIgnoreReason) =
        NotificationProcessingOutcome.Ignored(reason)

    private companion object {
        const val MAX_ANALYZED_CONTENT_LENGTH = 5000
    }
}
