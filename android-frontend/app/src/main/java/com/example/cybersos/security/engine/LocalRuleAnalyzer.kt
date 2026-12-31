package com.example.cybersos.security.engine

data class ThreatRule(
    val reason: String,
    val pattern: Regex
)

class LocalRuleAnalyzer(
    rules: List<ThreatRule> = DEFAULT_RULES
) : ThreatAnalyzer {
    private val rules = rules.toList()

    override val supportedSourceTypes = setOf(
        ThreatSourceType.MESSAGE,
        ThreatSourceType.URL,
        ThreatSourceType.QR,
        ThreatSourceType.NOTIFICATION,
        ThreatSourceType.SCREENSHOT
    )

    override fun analyze(input: ThreatInput): ThreatResult {
        val matchedReasons = rules
            .filter { it.pattern.containsMatchIn(input.content) }
            .map { it.reason }

        return if (matchedReasons.isEmpty()) {
            ThreatResult(
                threatLevel = ThreatLevel.UNKNOWN,
                reasons = listOf("No configured suspicious pattern matched; the result is inconclusive."),
                recommendedAction = UNKNOWN_RECOMMENDATION,
                sourceType = input.sourceType,
                analysisStatus = AnalysisStatus.ANALYZED
            )
        } else {
            ThreatResult(
                threatLevel = ThreatLevel.SUSPICIOUS,
                reasons = matchedReasons,
                recommendedAction = SUSPICIOUS_RECOMMENDATION,
                sourceType = input.sourceType,
                analysisStatus = AnalysisStatus.ANALYZED
            )
        }
    }

    companion object {
        const val UNKNOWN_RECOMMENDATION =
            "No configured rule matched. This does not establish safety; verify requests independently."
        const val SUSPICIOUS_RECOMMENDATION =
            "Treat this content cautiously and verify the request through an official channel."

        val DEFAULT_RULES = listOf(
            ThreatRule(
                reason = "Urgent account verification language detected.",
                pattern = Regex(
                    """(?i)\b(?:urgent|immediately|act now)\b.{0,60}\b(?:account|verify|verification|confirm)\b|\b(?:account|verify|verification|confirm)\b.{0,60}\b(?:urgent|immediately|act now)\b"""
                )
            ),
            ThreatRule(
                reason = "A request to send or transfer money was detected.",
                pattern = Regex(
                    """(?i)\b(?:send|transfer|pay|payment|fee)\b.{0,60}\b(?:money|payment|fee|account|now|immediately)\b|\b(?:money|payment|fee)\b.{0,60}\b(?:send|transfer|pay|request)\b"""
                )
            ),
            ThreatRule(
                reason = "A request to disclose an OTP, PIN, or password was detected.",
                pattern = Regex(
                    """(?i)\b(?:share|send|provide|disclose|reveal|enter|tell|give)\b.{0,40}\b(?:otp|one[- ]time password|password|pin)\b"""
                )
            )
        )
    }
}
