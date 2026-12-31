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

        assertEquals(
            NotificationProcessingOutcome.Analyzed(
                ThreatLevel.SUSPICIOUS,
                AnalysisStatus.ANALYZED
            ),
            outcome
        )
        assertEquals(listOf(ThreatLevel.SUSPICIOUS), warnings)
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

        assertEquals(
            NotificationProcessingOutcome.Analyzed(
                ThreatLevel.UNKNOWN,
                AnalysisStatus.ANALYZED
            ),
            outcome
        )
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
            warningSink = {}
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
            warningSink = {},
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
            warningSink = warnings::add
        )
    }

    private fun event(
        packageName: String = sourcePackage,
        key: String = "notification-key",
        title: String? = null,
        text: String? = null,
        bigText: String? = null,
        category: String? = Notification.CATEGORY_MESSAGE
    ) = NotificationEvent(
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
