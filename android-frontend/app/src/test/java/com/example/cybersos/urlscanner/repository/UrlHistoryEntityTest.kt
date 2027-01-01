package com.example.cybersos.urlscanner.repository

import com.example.cybersos.urlscanner.model.UrlAnalysisResult
import com.example.cybersos.urlscanner.model.UrlRiskAssessment
import com.example.cybersos.urlscanner.model.UrlRiskLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlHistoryEntityTest {
    @Test
    fun historyPreservesBackendPredictionAndModelDetails() {
        val analysis = UrlAnalysisResult(
            originalUrl = "https://example.com",
            normalizedUrl = "https://example.com",
            domain = "example.com",
            hostname = "example.com",
            scheme = "https",
            usesIpAddress = false,
            isKnownShortener = false,
            isPhishingPattern = false,
            isFakeGovernmentOrBank = false,
            indicators = listOf("Potential phishing URL detected."),
            riskAssessment = UrlRiskAssessment(
                score = 0,
                level = UrlRiskLevel.UNKNOWN,
                reasons = emptyList(),
                recommendations = emptyList(),
                isLimited = true
            ),
            backendPrediction = "phishing",
            modelScore = 0.92,
            backendWarning = "Potential phishing URL detected.",
            backendDisclaimer = "A legitimate prediction does not guarantee safety."
        )

        val restored = UrlHistoryEntity.fromAnalysis("event", analysis, 123L)
            .toHistoryEntry()
            .analysis

        assertEquals("phishing", restored.backendPrediction)
        assertEquals(0.92, restored.modelScore!!, 0.0)
        assertEquals("Potential phishing URL detected.", restored.backendWarning)
        assertEquals("A legitimate prediction does not guarantee safety.", restored.backendDisclaimer)
        assertEquals(UrlRiskLevel.UNKNOWN, restored.riskAssessment.level)
    }

    @Test
    fun malformedHistoryDoesNotGenerateAnOnDevicePrediction() {
        val entry = UrlHistoryEntity(
            id = "event",
            url = "https://example.com",
            domain = "",
            riskScore = 0,
            riskLevel = UrlRiskLevel.UNKNOWN.name,
            indicatorsJson = "[]",
            recommendationsJson = "[]",
            analysisJson = "{malformed",
            scannedAtMillis = 123L
        ).toHistoryEntry()

        assertNull(entry.analysis.backendPrediction)
        assertEquals(UrlRiskLevel.UNKNOWN, entry.analysis.riskAssessment.level)
        assertTrue(entry.analysis.riskAssessment.isLimited)
    }
}
