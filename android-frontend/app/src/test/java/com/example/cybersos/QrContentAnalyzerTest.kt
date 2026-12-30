package com.example.cybersos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrContentAnalyzerTest {

    @Test
    fun classifiesHttpsUrlAndExtractsHostnameDomainAndScheme() {
        val result = QrContentAnalyzer.analyze("https://www.example.co.uk/path")

        assertEquals(QrContentType.URL, result.payloadType)
        assertEquals("www.example.co.uk", result.urls.single().hostname)
        assertEquals("example.co.uk", result.extractedDomain)
        assertEquals("https", result.urlScheme)
        assertTrue(result.suspiciousIndicators.isEmpty())
        assertEquals(0, result.riskAssessment.score)
        assertEquals(QrRiskLevel.LOW, result.riskAssessment.level)
    }

    @Test
    fun identifiesHttpIpHostsAndUrlKeywordsWithoutCallingThemMalicious() {
        val result = QrContentAnalyzer.analyze("http://192.0.2.10/verify-account")

        assertEquals(QrContentType.URL, result.payloadType)
        assertTrue(result.urls.single().usesIpAddress)
        assertTrue(result.suspiciousIndicators.any { it.contains("HTTP") })
        assertTrue(result.suspiciousIndicators.any { it.contains("IP address") })
        assertTrue(result.suspiciousIndicators.any { it.contains("\"verify\"") })
    }

    @Test
    fun plainHttpAloneDoesNotAutomaticallyProduceHighRisk() {
        val result = QrContentAnalyzer.analyze("http://example.com")

        assertEquals(QrRiskLevel.LOW, result.riskAssessment.level)
        assertEquals(10, result.riskAssessment.score)
        assertEquals(1, result.riskAssessment.reasons.size)
        assertTrue(
            result.riskAssessment.recommendations.any { it.contains("HTTPS destination") }
        )
    }

    @Test
    fun extractsAvailableUpiFieldsWithoutVerifyingTheRecipient() {
        val result = QrContentAnalyzer.analyze(
            "upi://pay?pa=merchant%40upi&pn=Cyber%20Store&am=25.50&cu=INR&tn=Order%20payment"
        )

        assertEquals(QrContentType.UPI, result.payloadType)
        assertEquals("merchant@upi", result.upiDetails?.payeeAddress)
        assertEquals("Cyber Store", result.upiDetails?.payeeName)
        assertEquals("25.50", result.upiDetails?.amount)
        assertEquals("INR", result.upiDetails?.currency)
        assertEquals("Order payment", result.upiDetails?.transactionNote)
        assertNull(result.extractedDomain)
        assertTrue(
            result.riskAssessment.recommendations.any { it.contains("encoded payee is unverified") }
        )
    }

    @Test
    fun missingPayeeAndInvalidAmountProduceMediumRiskReasons() {
        val result = QrContentAnalyzer.analyze("upi://pay?pn=Store&am=0&cu=INR")

        assertEquals(QrRiskLevel.MEDIUM, result.riskAssessment.level)
        assertTrue(result.suspiciousIndicators.any { it.contains("payee address (pa) is missing") })
        assertTrue(result.suspiciousIndicators.any { it.contains("not a positive numeric value") })
        assertTrue(result.riskAssessment.reasons.size >= 2)
    }

    @Test
    fun preservesPlainTextPayload() {
        val payload = "  Meeting at 10:30  "
        val result = QrContentAnalyzer.analyze(payload)

        assertEquals(QrContentType.TEXT, result.payloadType)
        assertEquals(payload, result.originalPayload)
        assertTrue(result.urls.isEmpty())
    }

    @Test
    fun findsEmbeddedUrlsAndPaymentOrSocialEngineeringLanguageInText() {
        val result = QrContentAnalyzer.analyze(
            "Urgent: verify your account, pay now at https://bit.ly/example " +
                "or email help@example.org"
        )

        assertEquals(QrContentType.TEXT, result.payloadType)
        assertEquals(1, result.urls.size)
        assertEquals("bit.ly", result.urls.single().hostname)
        assertTrue(result.urls.single().isKnownShortener)
        assertTrue(result.suspiciousIndicators.any { it.contains("verify") })
        assertTrue(result.suspiciousIndicators.any { it.contains("pay now") })
        assertTrue(result.suspiciousIndicators.any { it.contains("shortener") })
    }

    @Test
    fun unsupportedSchemesRemainOtherAndKeepTheirOriginalPayload() {
        val payload = "geo:37.421998,-122.084"
        val result = QrContentAnalyzer.analyze(payload)

        assertEquals(QrContentType.OTHER, result.payloadType)
        assertEquals(payload, result.originalPayload)
        assertTrue(result.urls.isEmpty())
        assertEquals(QrProcessingStatus.CLASSIFIED, result.processingStatus)
        assertEquals(QrRiskLevel.MEDIUM, result.riskAssessment.level)
        assertTrue(result.riskAssessment.isLimited)
        assertTrue(
            result.riskAssessment.recommendations.any { it.contains("Treat unsupported content") }
        )
    }

    @Test
    fun malformedUrlIsNotMisclassifiedAsOrdinaryText() {
        val result = QrContentAnalyzer.analyze("https://[")

        assertEquals(QrContentType.OTHER, result.payloadType)
        assertNotNull(result.originalPayload)
        assertFalse(result.originalPayload.isEmpty())
    }

    @Test
    fun emptyPayloadRemainsUnsupportedAndCarriesAWarning() {
        val result = QrContentAnalyzer.analyze("")

        assertEquals(QrContentType.OTHER, result.payloadType)
        assertEquals(QrRiskLevel.MEDIUM, result.riskAssessment.level)
        assertTrue(result.riskAssessment.isLimited)
        assertTrue(
            result.riskAssessment.recommendations.any { it.contains("Treat unsupported content") }
        )
    }

    @Test
    fun credentialRequestsProduceHighRiskWithAnExplicitReason() {
        val result = QrContentAnalyzer.analyze("Please share your OTP to receive the refund.")

        assertEquals(QrRiskLevel.HIGH, result.riskAssessment.level)
        assertTrue(result.riskAssessment.score in 60..100)
        assertTrue(
            result.riskAssessment.reasons.any {
                it.description.startsWith("Requests an OTP") && it.points > 0
            }
        )
        assertTrue(
            result.riskAssessment.recommendations.any { it.contains("Never share OTPs") }
        )
    }

    @Test
    fun negatedCredentialWarningsDoNotBecomeCredentialRequestFindings() {
        val result = QrContentAnalyzer.analyze("Never share your OTP with anyone.")

        assertFalse(result.suspiciousIndicators.any { it.startsWith("Requests an OTP") })
        assertEquals(QrRiskLevel.LOW, result.riskAssessment.level)
    }

    @Test
    fun misleadingBrandLikeDomainProducesMediumRiskReason() {
        val result = QrContentAnalyzer.analyze("https://paypal.com.example.net/login")

        assertTrue(
            result.suspiciousIndicators.any { it.contains("brand-like text") }
        )
        assertEquals(QrRiskLevel.MEDIUM, result.riskAssessment.level)
        assertTrue(result.riskAssessment.reasons.isNotEmpty())
    }
}
