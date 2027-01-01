package com.example.cybersos

import org.junit.Assert.assertEquals
import org.junit.Test

class BackendApiTest {
    @Test
    fun sharedBackendUrlComesFromBuildConfig() {
        val expected = BuildConfig.API_BASE_URL.trim().let { url ->
            if (url.endsWith('/')) url else "$url/"
        }
        assertEquals(expected, BackendApi.baseUrl)
        assertEquals(
            "${expected.trimEnd('/')}/api/analyze-hybrid",
            BackendApi.endpoint(AnalysisApi.HYBRID_ANALYSIS_PATH)
        )
    }
}
