package com.example.cybersos.security.engine

interface ThreatAnalyzer {
    val supportedSourceTypes: Set<ThreatSourceType>

    fun analyze(input: ThreatInput): ThreatResult
}
