package com.example.cybersos.browsermonitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainThreatAnalyzerTest {

    @Test
    fun verifiedOfficialDomainReturnsSafeWithPositiveEvidence() {
        val result = DomainThreatAnalyzer.analyze("www.google.com", nowMillis = 1000L)
        assertEquals(DomainRiskLevel.SAFE, result.riskLevel)
        assertEquals(EvidenceStrength.STRONG, result.evidenceStrength)
        assertEquals(DomainAnalysisSource.LOCAL_RULE_BASED, result.analysisSource)
        assertEquals("www.google.com", result.domain)
        assertFalse(result.domain.contains("://"))
        assertTrue(result.reasons.isNotEmpty())
    }

    @Test
    fun ordinaryUnknownDomainReturnsUnknownNotSafe() {
        val result = DomainThreatAnalyzer.analyze("local-bakery-shop.org")
        assertEquals(DomainRiskLevel.UNKNOWN, result.riskLevel)
        assertEquals(EvidenceStrength.INSUFFICIENT, result.evidenceStrength)
        assertEquals(DomainAnalysisSource.LOCAL_RULE_BASED, result.analysisSource)
    }

    @Test
    fun lookalikeAndTyposquattingDomainsFlagHighRisk() {
        val homoglyph = DomainThreatAnalyzer.analyze("paypa1-security-login.xyz")
        assertEquals(DomainRiskLevel.HIGH_RISK, homoglyph.riskLevel)
        assertEquals(EvidenceStrength.STRONG, homoglyph.evidenceStrength)

        val typo = DomainThreatAnalyzer.analyze("goolge.com")
        assertTrue(
            typo.riskLevel == DomainRiskLevel.HIGH_RISK ||
                typo.riskLevel == DomainRiskLevel.SUSPICIOUS
        )

        val spoofSubdomain = DomainThreatAnalyzer.analyze("accounts-google-security.example")
        assertEquals("accounts-google-security.example", spoofSubdomain.domain)
        assertFalse(spoofSubdomain.domain.startsWith("http"))
        assertTrue(
            spoofSubdomain.riskLevel == DomainRiskLevel.HIGH_RISK ||
                spoofSubdomain.riskLevel == DomainRiskLevel.SUSPICIOUS
        )
    }

    @Test
    fun deceptiveBankingDomainOutsideOfficialSuffixFlagsHighRisk() {
        val result = DomainThreatAnalyzer.analyze("sbi-kyc-verify-account.xyz")
        assertEquals(DomainRiskLevel.HIGH_RISK, result.riskLevel)
        assertTrue(result.reasons.any { it.contains("sbi", ignoreCase = true) || it.contains("banking", ignoreCase = true) })
    }

    @Test
    fun urlShortenerAndRawIpAreSuspiciousNotAutomaticallyHighRisk() {
        val shortener = DomainThreatAnalyzer.analyze("bit.ly")
        assertEquals(DomainRiskLevel.SUSPICIOUS, shortener.riskLevel)

        val ipHost = DomainThreatAnalyzer.analyze("203.0.113.10")
        assertEquals(DomainRiskLevel.SUSPICIOUS, ipHost.riskLevel)
        assertEquals("203.0.113.10", ipHost.domain)
    }

    @Test
    fun singleAuthKeywordAloneDoesNotMarkDomainMalicious() {
        val result = DomainThreatAnalyzer.analyze("login.company.example")
        assertEquals(DomainRiskLevel.UNKNOWN, result.riskLevel)
    }

    @Test
    fun excessiveSubdomainsFlagSuspicious() {
        val result = DomainThreatAnalyzer.analyze("a.b.c.d.e.example.org")
        assertTrue(result.riskLevel == DomainRiskLevel.SUSPICIOUS || result.score >= 25)
    }

    @Test
    fun invalidOrFullUrlInputsReturnUnknown() {
        assertEquals(DomainRiskLevel.UNKNOWN, DomainThreatAnalyzer.analyze("").riskLevel)
        assertEquals(
            DomainRiskLevel.UNKNOWN,
            DomainThreatAnalyzer.analyze("https://example.com/path").riskLevel
        )
    }
}
