package com.example.cybersos.security.manual

import com.example.cybersos.AnalysisResult
import com.example.cybersos.BackendFailure
import com.example.cybersos.BackendFailureKind
import com.example.cybersos.QrContentAnalyzer
import com.example.cybersos.UrlAnalysisApiResponse
import com.example.cybersos.security.engine.AnalysisStatus
import com.example.cybersos.security.engine.SecurityEngine
import com.example.cybersos.security.engine.ThreatLevel
import com.example.cybersos.urlscanner.analyzer.UrlContentAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualDetectionIntegrationTest {
    private val manualDetectionManager = ManualDetectionManager(SecurityEngine())

    @Test
    fun messageFlowKeepsBackendResultAndAttachesLocalFinding() {
        val backendResult = AnalysisResult(
            riskLevel = "LOW",
            assessment = "Backend analysis completed.",
            reasons = emptyList(),
            recommendedAction = "Verify unexpected requests.",
            receivedText = "Please share your OTP.",
            analysisStatus = "success",
            analysisSource = "backend"
        )
        val localResult = manualDetectionManager.analyzeMessage(
            "Please share your OTP."
        )

        val mappedResult = backendResult.withLocalThreatResult(localResult)

        assertEquals(ThreatLevel.SUSPICIOUS, mappedResult.localThreatResult?.threatLevel)
        assertEquals(AnalysisStatus.ANALYZED, mappedResult.localThreatResult?.analysisStatus)
        assertEquals("LOW", mappedResult.riskLevel)
        assertEquals("backend", mappedResult.analysisSource)
    }

    @Test
    fun urlFlowLabelsInconclusiveLocalAnalysisWithoutChangingUrlRisk() {
        val url = "https://example.com/page"
        val featureResult = UrlContentAnalyzer.analyze(url)
        val localResult = manualDetectionManager.analyzeUrl(url)

        val mappedResult = featureResult.withLocalThreatResult(localResult)

        assertEquals(ThreatLevel.UNKNOWN, localResult.threatLevel)
        assertEquals(AnalysisStatus.ANALYZED, localResult.analysisStatus)
        assertEquals(featureResult.riskAssessment.level, mappedResult.riskAssessment.level)
        assertEquals(featureResult.riskAssessment.score, mappedResult.riskAssessment.score)
        assertTrue(
            mappedResult.riskAssessment.reasons.any {
                it.description.contains("CLSE local rule analysis: UNKNOWN")
            }
        )
    }

    @Test
    fun qrFlowAddsLocalFindingWithoutChangingQrRisk() {
        val content = "Urgent account verification. Please share your OTP."
        val featureResult = QrContentAnalyzer.analyze(content)
        val localResult = manualDetectionManager.analyzeQrContent(content)

        val mappedResult = featureResult.withLocalThreatResult(localResult)

        assertEquals(ThreatLevel.SUSPICIOUS, localResult.threatLevel)
        assertEquals(featureResult.riskAssessment.level, mappedResult.riskAssessment.level)
        assertEquals(featureResult.riskAssessment.score, mappedResult.riskAssessment.score)
        assertTrue(
            mappedResult.suspiciousIndicators.any {
                it.contains("CLSE local rule analysis: SUSPICIOUS")
            }
        )
    }

    @Test
    fun messageOfflineFallbackKeepsSuspiciousLocalFindingDistinct() {
        val message = "Please share your OTP."
        val localResult = manualDetectionManager.analyzeMessage(message)

        val fallback = localResult.toMessageFallback(
            submittedMessage = message,
            failure = BackendFailure(BackendFailureKind.NETWORK)
        )

        assertEquals("MEDIUM", fallback.riskLevel)
        assertEquals("CLSE local rules", fallback.analysisSource)
        assertTrue(fallback.analysisStatus!!.startsWith("Local fallback"))
        assertEquals(ThreatLevel.SUSPICIOUS, fallback.localThreatResult?.threatLevel)
        assertTrue(fallback.reasons.single().contains("could not be reached"))
    }

    @Test
    fun inconclusiveMessageFallbackRemainsUnknown() {
        val localResult = manualDetectionManager.analyzeMessage("Hello, how are you?")

        val fallback = localResult.toMessageFallback(
            submittedMessage = "Hello, how are you?",
            failure = BackendFailure(BackendFailureKind.HTTP, statusCode = 503)
        )

        assertEquals(ThreatLevel.UNKNOWN, localResult.threatLevel)
        assertEquals("UNKNOWN", fallback.riskLevel)
        assertEquals(AnalysisStatus.ANALYZED, fallback.localThreatResult?.analysisStatus)
    }

    @Test
    fun backendUrlPredictionIsSupplementalAndPreservesLocalRisk() {
        val url = "https://example.com/page"
        val local = UrlContentAnalyzer.analyze(url).withLocalThreatResult(
            manualDetectionManager.analyzeUrl(url)
        )

        val mapped = local.withBackendUrlResult(
            UrlAnalysisApiResponse(
                submittedUrl = url,
                predictedClass = "phishing",
                modelScore = 0.91,
                warning = "Potential phishing.",
                disclaimer = "Verify independently."
            )
        )

        assertEquals(local.riskAssessment.level, mapped.riskAssessment.level)
        assertEquals(local.riskAssessment.score, mapped.riskAssessment.score)
        assertTrue(mapped.indicators.any { it.startsWith("Backend URL ML: PHISHING") })
        assertTrue(mapped.riskAssessment.reasons.any {
            it.description.startsWith("CLSE local rule analysis:")
        })
    }

    @Test
    fun urlBackendFailureKeepsLocalRiskAndLabelsFallback() {
        val url = "https://example.com/page"
        val local = UrlContentAnalyzer.analyze(url).withLocalThreatResult(
            manualDetectionManager.analyzeUrl(url)
        )

        val fallback = local.withBackendUnavailable(
            BackendFailure(BackendFailureKind.NETWORK)
        )

        assertEquals(local.riskAssessment.level, fallback.riskAssessment.level)
        assertEquals(local.riskAssessment.score, fallback.riskAssessment.score)
        assertTrue(fallback.indicators.any {
            it.startsWith("Backend URL analysis could not be reached")
        })
    }
}

