package com.example.cybersos.security.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityEngineTest {
    private val engine = SecurityEngine()

    @Test
    fun suspiciousTextIsFlaggedWithoutIncludingItsContentInReasons() {
        val input = ThreatInput(
            content = "Urgent: verify your account now and share your OTP.",
            sourceType = ThreatSourceType.MESSAGE
        )

        val result = engine.analyze(input)

        assertEquals(ThreatLevel.SUSPICIOUS, result.threatLevel)
        assertEquals(AnalysisStatus.ANALYZED, result.analysisStatus)
        assertTrue(result.reasons.isNotEmpty())
        assertTrue(result.reasons.none { it.contains("share your OTP", ignoreCase = true) })
    }

    @Test
    fun ordinaryTextRemainsUnknownWhenRulesFindNoEvidence() {
        val result = engine.analyze(
            ThreatInput("See you at lunch.", ThreatSourceType.MESSAGE)
        )

        assertEquals(ThreatLevel.UNKNOWN, result.threatLevel)
        assertEquals(AnalysisStatus.ANALYZED, result.analysisStatus)
        assertTrue(result.reasons.any { it.contains("inconclusive") })
    }

    @Test
    fun emptyInputIsUnknownRatherThanSafe() {
        val result = engine.analyze(
            ThreatInput("  ", ThreatSourceType.MESSAGE)
        )

        assertEquals(ThreatLevel.UNKNOWN, result.threatLevel)
        assertEquals(AnalysisStatus.UNAVAILABLE, result.analysisStatus)
    }

    @Test
    fun unsupportedSourceIsUnknownRatherThanSafe() {
        val result = engine.analyze(
            ThreatInput("Caller information", ThreatSourceType.CALL)
        )

        assertEquals(ThreatLevel.UNKNOWN, result.threatLevel)
        assertEquals(AnalysisStatus.UNAVAILABLE, result.analysisStatus)
    }

    @Test
    fun registeredCompatibleAnalyzerReceivesTheInput() {
        var wasCalled = false
        val registeredEngine = SecurityEngine(emptyList())
        registeredEngine.registerAnalyzer(object : ThreatAnalyzer {
            override val supportedSourceTypes = setOf(ThreatSourceType.CALL)

            override fun analyze(input: ThreatInput): ThreatResult {
                wasCalled = true
                return ThreatResult(
                    threatLevel = ThreatLevel.SUSPICIOUS,
                    reasons = listOf("Configured test finding."),
                    recommendedAction = "Verify independently.",
                    sourceType = input.sourceType,
                    analysisStatus = AnalysisStatus.ANALYZED
                )
            }
        })

        val result = registeredEngine.analyze(
            ThreatInput("Caller information", ThreatSourceType.CALL)
        )

        assertTrue(wasCalled)
        assertEquals(ThreatLevel.SUSPICIOUS, result.threatLevel)
    }

    @Test
    fun analyzerFailureIsReturnedAsAnErrorResult() {
        val failingEngine = SecurityEngine(
            listOf(object : ThreatAnalyzer {
                override val supportedSourceTypes = setOf(ThreatSourceType.MESSAGE)

                override fun analyze(input: ThreatInput): ThreatResult {
                    error("simulated analyzer failure")
                }
            })
        )

        val result = failingEngine.analyze(
            ThreatInput("content", ThreatSourceType.MESSAGE)
        )

        assertEquals(ThreatLevel.UNKNOWN, result.threatLevel)
        assertEquals(AnalysisStatus.ERROR, result.analysisStatus)
    }

    @Test
    fun unavailableSafeResultIsNormalizedToUnknown() {
        val unavailableEngine = SecurityEngine(
            listOf(object : ThreatAnalyzer {
                override val supportedSourceTypes = setOf(ThreatSourceType.MESSAGE)

                override fun analyze(input: ThreatInput) = ThreatResult(
                    threatLevel = ThreatLevel.SAFE,
                    reasons = emptyList(),
                    recommendedAction = "Unavailable",
                    sourceType = input.sourceType,
                    analysisStatus = AnalysisStatus.UNAVAILABLE
                )
            })
        )

        val result = unavailableEngine.analyze(
            ThreatInput("content", ThreatSourceType.MESSAGE)
        )

        assertEquals(ThreatLevel.UNKNOWN, result.threatLevel)
        assertEquals(AnalysisStatus.UNAVAILABLE, result.analysisStatus)
    }
}
