package com.example.cybersos.security.manual

import com.example.cybersos.AnalysisResult
import com.example.cybersos.BackendFailure
import com.example.cybersos.BackendFailureKind
import com.example.cybersos.QrContentAnalysis
import com.example.cybersos.QrRiskReason
import com.example.cybersos.UrlAnalysisApiResponse
import com.example.cybersos.security.engine.AnalysisStatus
import com.example.cybersos.security.engine.ThreatLevel
import com.example.cybersos.security.engine.ThreatResult
import com.example.cybersos.urlscanner.model.UrlAnalysisResult
import com.example.cybersos.urlscanner.model.UrlRiskReason
import java.util.Locale

internal fun AnalysisResult.withLocalThreatResult(result: ThreatResult): AnalysisResult =
    copy(localThreatResult = result)

internal fun ThreatResult.toMessageFallback(
    submittedMessage: String,
    failure: BackendFailure
): AnalysisResult = AnalysisResult(
    riskLevel = when {
        analysisStatus != AnalysisStatus.ANALYZED -> "UNKNOWN"
        threatLevel == ThreatLevel.MALICIOUS -> "HIGH"
        threatLevel == ThreatLevel.SUSPICIOUS -> "MEDIUM"
        threatLevel == ThreatLevel.SAFE -> "LOW"
        else -> "UNKNOWN"
    },
    assessment =
        "Backend message analysis is unavailable. This result uses local CLSE rules only.",
    reasons = listOf(failure.toDisplayReason("message analysis")),
    recommendedAction = recommendedAction,
    receivedText = submittedMessage,
    analysisStatus = "Local fallback (${failure.kind.name.lowercase(Locale.ROOT)})",
    analysisSource = "CLSE local rules",
    localThreatResult = this
)

internal fun UrlAnalysisResult.withLocalThreatResult(result: ThreatResult): UrlAnalysisResult {
    val reason = result.toLocalDisplayReason()
    return copy(
        indicators = (indicators + reason).distinct(),
        riskAssessment = riskAssessment.copy(
            reasons = (riskAssessment.reasons + UrlRiskReason(reason, 0))
                .distinctBy { it.description }
        )
    )
}

internal fun UrlAnalysisResult.withBackendUrlResult(
    result: UrlAnalysisApiResponse
): UrlAnalysisResult {
    val confidence = String.format(Locale.ROOT, "%.1f%%", result.modelScore * 100.0)
    val reason = "Backend URL ML: ${result.predictedClass.uppercase(Locale.ROOT)} " +
        "($confidence confidence). ${result.warning} ${result.disclaimer}"
    return copy(
        indicators = (indicators + reason).distinct(),
        riskAssessment = riskAssessment.copy(
            reasons = (riskAssessment.reasons + UrlRiskReason(reason, 0))
                .distinctBy { it.description }
        )
    )
}

internal fun UrlAnalysisResult.withBackendUnavailable(
    failure: BackendFailure
): UrlAnalysisResult {
    val reason = failure.toDisplayReason("URL analysis")
    return copy(
        indicators = (indicators + reason).distinct(),
        riskAssessment = riskAssessment.copy(
            reasons = (riskAssessment.reasons + UrlRiskReason(reason, 0))
                .distinctBy { it.description }
        )
    )
}

internal fun QrContentAnalysis.withLocalThreatResult(result: ThreatResult): QrContentAnalysis {
    val reason = result.toLocalDisplayReason()
    return copy(
        suspiciousIndicators = (suspiciousIndicators + reason).distinct(),
        riskAssessment = riskAssessment.copy(
            reasons = (riskAssessment.reasons + QrRiskReason(reason, 0))
                .distinctBy { it.description }
        )
    )
}

internal fun QrContentAnalysis.withBackendUnavailable(
    failure: BackendFailure
): QrContentAnalysis {
    val reason = failure.toDisplayReason("QR analysis")
    return copy(
        suspiciousIndicators = (suspiciousIndicators + reason).distinct(),
        riskAssessment = riskAssessment.copy(
            reasons = (riskAssessment.reasons + QrRiskReason(reason, 0))
                .distinctBy { it.description }
        )
    )
}

internal fun ThreatResult.toLocalDisplayReason(): String {
    val details = reasons.joinToString().ifBlank {
        "No additional local rule details are available."
    }
    return "CLSE local rule analysis: $threatLevel ($analysisStatus). $details"
}

private fun BackendFailure.toDisplayReason(endpoint: String): String = when (kind) {
    BackendFailureKind.NETWORK ->
        "Backend $endpoint could not be reached; showing local analysis."
    BackendFailureKind.HTTP -> {
        val status = statusCode?.let { " (HTTP $it)" }.orEmpty()
        "Backend $endpoint is unavailable$status; showing local analysis."
    }
    BackendFailureKind.INVALID_RESPONSE ->
        "Backend $endpoint returned an invalid response; showing local analysis."
}
