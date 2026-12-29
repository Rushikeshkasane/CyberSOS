package com.example.cybersos

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalysisApiTest {
    @Test
    fun parsesAnalysisFieldsAndIgnoresUnknownFields() {
        val result = AnalysisResponseParser.parse(
            """
            {
              "status": "success",
              "analysis_status": "Ready",
              "analysis_source": "hybrid",
              "message": "Verify this request independently.",
              "risk_level": "medium",
              "reasons": ["Unexpected payment request"],
              "recommended_action": "Contact the organization directly.",
              "received_text": "Please pay now.",
              "future_field": {"ignored": true}
            }
            """.trimIndent(),
            "submitted text"
        )

        assertEquals("MEDIUM", result.riskLevel)
        assertEquals("Verify this request independently.", result.assessment)
        assertEquals(listOf("Unexpected payment request"), result.reasons)
        assertEquals("Contact the organization directly.", result.recommendedAction)
        assertEquals("Please pay now.", result.receivedText)
        assertEquals("Ready", result.analysisStatus)
        assertEquals("hybrid", result.analysisSource)
    }

    @Test
    fun analyzeMapsResponseAndSendsExpectedJsonRequest() {
        var requestedPath: String? = null
        var requestedBody: String? = null
        val api = AnalysisApi(
            baseUrl = "http://localhost:5000",
            transport = AnalysisTransport { path, body ->
                requestedPath = path
                requestedBody = body
                ApiHttpResponse(
                    200,
                    """{"risk_level":"LOW","message":"Few signals.","recommended_action":"Stay cautious."}"""
                )
            }
        )

        val result = api.analyze("  Hello  ")

        assertEquals("/analyze", requestedPath)
        assertTrue(requestedBody!!.contains(""""message":"Hello""""))
        assertEquals("LOW", result.riskLevel)
        assertEquals("Few signals.", result.assessment)
        assertEquals("Stay cautious.", result.recommendedAction)
        assertEquals("Hello", result.receivedText)
        assertTrue(result.reasons.isEmpty())
    }

    @Test
    fun backendValidationErrorUsesErrorField() {
        listOf(
            """{"status":"error","error":"Message cannot be empty."}""",
            """{"status":"error","message":"Message cannot be empty."}"""
        ).forEach { body ->
            val api = AnalysisApi(
                baseUrl = "http://localhost:5000",
                transport = AnalysisTransport { _, _ -> ApiHttpResponse(400, body) }
            )

            val exception = try {
                api.analyze("valid request")
                throw AssertionError("Expected backend validation failure.")
            } catch (expected: BackendApiException) {
                expected
            }

            assertEquals(400, exception.responseCode)
            assertEquals("Message cannot be empty.", exception.message)
        }
    }

    @Test
    fun rejectsMalformedJsonResponse() {
        val exception = try {
            AnalysisResponseParser.parse("{not json}", "submitted text")
            throw AssertionError("Expected malformed response failure.")
        } catch (expected: InvalidAnalysisResponseException) {
            expected
        }

        assertTrue(exception.message!!.contains("JSON"))
    }

    @Test
    fun networkFailureIsPropagatedForUserFacingHandling() {
        val api = AnalysisApi(
            baseUrl = "http://localhost:5000",
            transport = AnalysisTransport { _, _ -> throw IOException("offline") }
        )

        val exception = try {
            api.analyze("valid request")
            throw AssertionError("Expected network failure.")
        } catch (expected: IOException) {
            expected
        }

        assertEquals("offline", exception.message)
    }
}
