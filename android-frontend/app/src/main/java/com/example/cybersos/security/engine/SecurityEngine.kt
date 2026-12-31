package com.example.cybersos.security.engine

class SecurityEngine(
    analyzers: List<ThreatAnalyzer> = listOf(LocalRuleAnalyzer())
) {
    private val registeredAnalyzers = analyzers.toMutableList()

    @Synchronized
    fun registerAnalyzer(analyzer: ThreatAnalyzer) {
        if (analyzer !in registeredAnalyzers) {
            registeredAnalyzers.add(analyzer)
        }
    }

    fun analyze(input: ThreatInput): ThreatResult {
        if (input.content.isBlank()) {
            return unknownResult(
                input = input,
                status = AnalysisStatus.UNAVAILABLE,
                reason = "No content was provided for analysis."
            )
        }

        val compatibleAnalyzers = synchronized(this) {
            registeredAnalyzers.filter {
                input.sourceType in it.supportedSourceTypes
            }
        }
        if (compatibleAnalyzers.isEmpty()) {
            return unknownResult(
                input = input,
                status = AnalysisStatus.UNAVAILABLE,
                reason = "No analyzer supports this content type yet."
            )
        }

        val results = compatibleAnalyzers.map { analyzer ->
            try {
                normalize(analyzer.analyze(input), input)
            } catch (_: Exception) {
                unknownResult(
                    input = input,
                    status = AnalysisStatus.ERROR,
                    reason = "A local analyzer could not complete."
                )
            }
        }

        return combineResults(input, results)
    }

    private fun normalize(result: ThreatResult, input: ThreatInput): ThreatResult {
        val normalizedLevel = if (
            result.analysisStatus != AnalysisStatus.ANALYZED &&
            result.threatLevel == ThreatLevel.SAFE
        ) {
            ThreatLevel.UNKNOWN
        } else {
            result.threatLevel
        }

        return result.copy(
            threatLevel = normalizedLevel,
            sourceType = input.sourceType
        )
    }

    private fun combineResults(
        input: ThreatInput,
        results: List<ThreatResult>
    ): ThreatResult {
        val positiveResults = results
            .filter {
                it.threatLevel == ThreatLevel.MALICIOUS ||
                    it.threatLevel == ThreatLevel.SUSPICIOUS
            }
            .sortedByDescending { severity(it.threatLevel) }

        if (positiveResults.isNotEmpty()) {
            val strongestResult = positiveResults.first()
            val hasIncompleteAnalysis = results.any {
                it.analysisStatus != AnalysisStatus.ANALYZED
            }
            return strongestResult.copy(
                reasons = results.flatMap { it.reasons }.distinct(),
                sourceType = input.sourceType,
                analysisStatus = if (hasIncompleteAnalysis) {
                    AnalysisStatus.PARTIAL
                } else {
                    AnalysisStatus.ANALYZED
                }
            )
        }

        if (results.all {
                it.threatLevel == ThreatLevel.SAFE &&
                    it.analysisStatus == AnalysisStatus.ANALYZED
            }
        ) {
            return results.first().copy(
                reasons = results.flatMap { it.reasons }.distinct(),
                sourceType = input.sourceType
            )
        }

        val status = when {
            results.all { it.analysisStatus == AnalysisStatus.ERROR } ->
                AnalysisStatus.ERROR
            results.all { it.analysisStatus == AnalysisStatus.UNAVAILABLE } ->
                AnalysisStatus.UNAVAILABLE
            results.all { it.analysisStatus == AnalysisStatus.ANALYZED } ->
                AnalysisStatus.ANALYZED
            else -> AnalysisStatus.PARTIAL
        }
        val reasons = results.flatMap { it.reasons }.distinct().ifEmpty {
            listOf("No analyzer could establish a reliable result.")
        }

        return ThreatResult(
            threatLevel = ThreatLevel.UNKNOWN,
            reasons = reasons,
            recommendedAction = UNKNOWN_RECOMMENDATION,
            sourceType = input.sourceType,
            analysisStatus = status
        )
    }

    private fun unknownResult(
        input: ThreatInput,
        status: AnalysisStatus,
        reason: String
    ) = ThreatResult(
        threatLevel = ThreatLevel.UNKNOWN,
        reasons = listOf(reason),
        recommendedAction = UNKNOWN_RECOMMENDATION,
        sourceType = input.sourceType,
        analysisStatus = status
    )

    private fun severity(level: ThreatLevel): Int = when (level) {
        ThreatLevel.MALICIOUS -> 2
        ThreatLevel.SUSPICIOUS -> 1
        ThreatLevel.SAFE, ThreatLevel.UNKNOWN -> 0
    }

    companion object {
        private const val UNKNOWN_RECOMMENDATION =
            "Do not rely on this analysis. Verify the content independently before acting."

        val shared: SecurityEngine by lazy { SecurityEngine() }
    }
}
