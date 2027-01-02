package com.example.cybersos.security.automatic

import android.app.Notification
import com.example.cybersos.security.engine.AnalysisStatus
import com.example.cybersos.security.engine.LocalRuleAnalyzer
import com.example.cybersos.security.engine.SecurityEngine
import com.example.cybersos.security.engine.ThreatAnalyzer
import com.example.cybersos.security.engine.ThreatInput
import com.example.cybersos.security.engine.ThreatLevel
import com.example.cybersos.security.engine.ThreatResult
import com.example.cybersos.security.engine.ThreatSourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationDetectionProcessorTest {
    private val ownPackage = "com.example.cybersos"
    private val sourcePackage = "com.example.chat"

    @Test
    fun disabledDetectionDoesNotAnalyzeOrWarn() {
        var analyzerCalls = 0
        val warnings = mutableListOf<ThreatLevel>()
        val processor = processor(analyzerCalls = { analyzerCalls++ }, warnings = warnings)

        val outcome = processor.process(
            event(text = "Urgent account verification required."),
            detectionEnabled = false,
            notificationAccessGranted = true
        )

        assertEquals(
            NotificationProcessingOutcome.Ignored(NotificationIgnoreReason.DISABLED),
            outcome
        )
        assertEquals(0, analyzerCalls)
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun missingNotificationAccessDoesNotAnalyze() {
        var analyzerCalls = 0
        val processor = processor(analyzerCalls = { analyzerCalls++ })

        val outcome = processor.process(
            event(text = "Urgent account verification required."),
            detectionEnabled = true,
            notificationAccessGranted = false
        )

        assertEquals(
            NotificationProcessingOutcome.Ignored(
                NotificationIgnoreReason.PERMISSION_NOT_GRANTED
            ),
            outcome
        )
        assertEquals(0, analyzerCalls)
    }

    @Test
    fun suspiciousNotificationIsAnalyzedLocallyAndWarns() {
        val warnings = mutableListOf<ThreatLevel>()
        val processor = processor(warnings = warnings)

        val outcome = processor.process(
            event(
                title = "Urgent account verification",
                text = "Verify your account immediately."
            ),
            detectionEnabled = true,
            notificationAccessGranted = true
        )

        assertTrue(outcome is NotificationProcessingOutcome.Analyzed)
        assertEquals(ThreatLevel.SUSPICIOUS, (outcome as NotificationProcessingOutcome.Analyzed).threatResult.threatLevel)
        assertEquals(listOf(ThreatLevel.SUSPICIOUS), warnings)
    }

    @Test
    fun gmailSuspiciousEmailNotificationProducesSuspicious() {
        val warnings = mutableListOf<ThreatLevel>()
        val processor = processor(warnings = warnings)

        val outcome = processor.process(
            NotificationEvent(
                eventId = "test-event-1",
                packageName = "com.google.android.gm",
                notificationKey = "gmail-key-1",
                title = "Urgent Bank Account Verification",
                text = "URGENT: Your bank account is blocked. Verify your account immediately.",
                bigText = null,
                category = Notification.CATEGORY_EMAIL,
                flags = 0,
                postedAtMillis = 1234L
            ),
            detectionEnabled = true,
            notificationAccessGranted = true
        )

        assertTrue(outcome is NotificationProcessingOutcome.Analyzed)
        assertEquals(ThreatLevel.SUSPICIOUS, (outcome as NotificationProcessingOutcome.Analyzed).threatResult.threatLevel)
        assertEquals(listOf(ThreatLevel.SUSPICIOUS), warnings)
    }

    @Test
    fun gmailNormalEmailNotificationProducesUnknown() {
        val warnings = mutableListOf<ThreatLevel>()
        val processor = processor(warnings = warnings)

        val outcome = processor.process(
            NotificationEvent(
                eventId = "test-event-2",
                packageName = "com.google.android.gm",
                notificationKey = "gmail-key-2",
                title = "College Project Meeting",
                text = "Hello, our project meeting is scheduled for tomorrow at 10 AM. Please bring your documentation.",
                bigText = null,
                category = Notification.CATEGORY_EMAIL,
                flags = 0,
                postedAtMillis = 1234L
            ),
            detectionEnabled = true,
            notificationAccessGranted = true
        )

        assertTrue(outcome is NotificationProcessingOutcome.Analyzed)
        assertEquals(ThreatLevel.UNKNOWN, (outcome as NotificationProcessingOutcome.Analyzed).threatResult.threatLevel)
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun unsupportedNotificationSourceRemainsRejected() {
        val processor = processor()
        val outcome = processor.process(
            NotificationEvent(
                eventId = "test-event-3",
                packageName = "com.example.music",
                notificationKey = "music-key",
                title = "Now Playing",
                text = "Song title",
                bigText = null,
                category = Notification.CATEGORY_TRANSPORT,
                flags = 0,
                postedAtMillis = 1234L
            ),
            detectionEnabled = true,
            notificationAccessGranted = true
        )

        assertEquals(
            NotificationProcessingOutcome.Ignored(NotificationIgnoreReason.SOURCE_NOT_ALLOWED),
            outcome
        )
    }

    @Test
    fun normalCollegeConversationDoesNotTriggerWarning() {
        val warnings = mutableListOf<ThreatLevel>()
        val processor = processor(warnings = warnings)

        val outcome = processor.process(
            event(
                title = "Friend",
                text = "Hey! Are you coming to college tomorrow? We have a project meeting at 10 AM."
            ),
            detectionEnabled = true,
            notificationAccessGranted = true
        )

        assertTrue(outcome is NotificationProcessingOutcome.Analyzed)
        assertEquals(ThreatLevel.UNKNOWN, (outcome as NotificationProcessingOutcome.Analyzed).threatResult.threatLevel)
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun olderSuspiciousMessageFollowedByNormalLatestMessageDoesNotTriggerWarning() {
        val warnings = mutableListOf<ThreatLevel>()
        val processor = processor(warnings = warnings)

        val outcome = processor.process(
            NotificationEvent(
                eventId = "test-event-4",
                packageName = sourcePackage,
                notificationKey = "key",
                title = "Contact",
                text = "Hey! Are you coming to college tomorrow?",
                bigText = "Transfer money immediately to avoid account suspension.\nHey! Are you coming to college tomorrow?",
                category = Notification.CATEGORY_MESSAGE,
                flags = 0,
                postedAtMillis = 1234L
            ),
            detectionEnabled = true,
            notificationAccessGranted = true
        )

        assertTrue(outcome is NotificationProcessingOutcome.Analyzed)
        assertEquals(ThreatLevel.UNKNOWN, (outcome as NotificationProcessingOutcome.Analyzed).threatResult.threatLevel)
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun ordinaryNotificationRemainsUnknownAndDoesNotWarn() {
        val warnings = mutableListOf<ThreatLevel>()
        val processor = processor(warnings = warnings)

        val outcome = processor.process(
            event(title = "Lunch", text = "See you at noon."),
            detectionEnabled = true,
            notificationAccessGranted = true
        )

        assertTrue(outcome is NotificationProcessingOutcome.Analyzed)
        assertEquals(ThreatLevel.UNKNOWN, (outcome as NotificationProcessingOutcome.Analyzed).threatResult.threatLevel)
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun sensitiveAuthenticationContentIsExcludedBeforeAnalysis() {
        var analyzerCalls = 0
        val processor = processor(analyzerCalls = { analyzerCalls++ })
        val sensitiveEvents = listOf(
            event(key = "otp", text = "Please share your OTP."),
            event(key = "password", text = "Enter your password."),
            event(key = "pin", text = "Your PIN is 4829."),
            event(key = "auth-code", text = "Your authentication code is 482910."),
            event(key = "one-time", text = "Your one-time passcode is 482910.")
        )

        sensitiveEvents.forEach { event ->
            assertEquals(
                NotificationProcessingOutcome.Ignored(
                    NotificationIgnoreReason.SENSITIVE_CONTENT
                ),
                processor.process(event, detectionEnabled = true, notificationAccessGranted = true)
            )
        }
        assertEquals(0, analyzerCalls)
    }

    @Test
    fun emptyNotificationIsIgnored() {
        var analyzerCalls = 0
        val processor = processor(analyzerCalls = { analyzerCalls++ })

        val outcome = processor.process(
            event(title = "  ", text = null),
            detectionEnabled = true,
            notificationAccessGranted = true
        )

        assertEquals(
            NotificationProcessingOutcome.Ignored(NotificationIgnoreReason.EMPTY),
            outcome
        )
        assertEquals(0, analyzerCalls)
    }

    @Test
    fun ownAppNotificationIsExcluded() {
        var analyzerCalls = 0
        val processor = processor(analyzerCalls = { analyzerCalls++ })

        val outcome = processor.process(
            event(
                packageName = ownPackage,
                title = "Urgent account verification",
                text = "Verify your account immediately."
            ),
            detectionEnabled = true,
            notificationAccessGranted = true
        )

        assertEquals(
            NotificationProcessingOutcome.Ignored(NotificationIgnoreReason.OWN_APP),
            outcome
        )
        assertEquals(0, analyzerCalls)
    }

    @Test
    fun duplicateNotificationIsAnalyzedAndWarnedOnlyOnce() {
        var analyzerCalls = 0
        val warnings = mutableListOf<ThreatLevel>()
        val processor = processor(
            analyzerCalls = { analyzerCalls++ },
            warnings = warnings
        )
        val event = event(
            key = "same-key",
            title = "Urgent account verification",
            text = "Verify your account immediately."
        )

        val first = processor.process(event, true, true, nowMillis = 10_000L)
        val second = processor.process(event, true, true, nowMillis = 10_001L)

        assertTrue(first is NotificationProcessingOutcome.Analyzed)
        assertEquals(
            NotificationProcessingOutcome.Ignored(NotificationIgnoreReason.DUPLICATE),
            second
        )
        assertEquals(1, analyzerCalls)
        assertEquals(listOf(ThreatLevel.SUSPICIOUS), warnings)
    }

    @Test
    fun eligibleNotificationUsesOnlyConfiguredLocalAnalyzer() {
        var analyzedInput: ThreatInput? = null
        val localOnlyAnalyzer = object : ThreatAnalyzer {
            override val supportedSourceTypes = setOf(ThreatSourceType.NOTIFICATION)

            override fun analyze(input: ThreatInput): ThreatResult {
                analyzedInput = input
                return ThreatResult(
                    threatLevel = ThreatLevel.UNKNOWN,
                    reasons = listOf("Insufficient local evidence."),
                    recommendedAction = "Verify independently.",
                    sourceType = input.sourceType,
                    analysisStatus = AnalysisStatus.ANALYZED
                )
            }
        }
        val processor = NotificationDetectionProcessor(
            ownPackageName = ownPackage,
            automaticDetectionManager = AutomaticDetectionManager(
                SecurityEngine(listOf(localOnlyAnalyzer))
            ),
            warningSink = { _, _, _ -> }
        )

        val outcome = processor.process(
            event(text = "A notification for local analysis."),
            detectionEnabled = true,
            notificationAccessGranted = true
        )

        assertTrue(outcome is NotificationProcessingOutcome.Analyzed)
        assertEquals(ThreatSourceType.NOTIFICATION, analyzedInput?.sourceType)
        assertEquals("A notification for local analysis.", analyzedInput?.content)
    }

    @Test
    fun sourcePolicyRestrictsCategoriesAndOptionalPackageAllowlist() {
        val processor = NotificationDetectionProcessor(
            ownPackageName = ownPackage,
            automaticDetectionManager = AutomaticDetectionManager(
                SecurityEngine(listOf(LocalRuleAnalyzer()))
            ),
            warningSink = { _, _, _ -> },
            sourcePolicy = NotificationSourcePolicy(
                allowedPackageNames = setOf("com.allowed.chat")
            )
        )

        val outcome = processor.process(
            event(packageName = sourcePackage, text = "Message body."),
            detectionEnabled = true,
            notificationAccessGranted = true
        )

        assertEquals(
            NotificationProcessingOutcome.Ignored(
                NotificationIgnoreReason.SOURCE_NOT_ALLOWED
            ),
            outcome
        )
    }

    private fun processor(
        analyzerCalls: () -> Unit = {},
        warnings: MutableList<ThreatLevel> = mutableListOf()
    ): NotificationDetectionProcessor {
        val analyzer = object : ThreatAnalyzer by LocalRuleAnalyzer() {
            override fun analyze(input: ThreatInput): ThreatResult {
                analyzerCalls()
                return LocalRuleAnalyzer().analyze(input)
            }
        }
        return NotificationDetectionProcessor(
            ownPackageName = ownPackage,
            automaticDetectionManager = AutomaticDetectionManager(
                SecurityEngine(listOf(analyzer))
            ),
            warningSink = { _, _, result -> warnings.add(result.threatLevel) }
        )
    }

    private fun event(
        eventId: String = "test-event-id",
        packageName: String = sourcePackage,
        key: String = "notification-key",
        title: String? = null,
        text: String? = null,
        bigText: String? = null,
        category: String? = Notification.CATEGORY_MESSAGE
    ) = NotificationEvent(
        eventId = eventId,
        packageName = packageName,
        notificationKey = key,
        title = title,
        text = text,
        bigText = bigText,
        category = category,
        flags = 0,
        postedAtMillis = 1234L
    )
}
