package com.example.cybersos

import java.io.IOException
import org.json.JSONObject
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

        assertEquals("/api/analyze-sms/", requestedPath)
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

    @Test
    fun networkFailureMessagesIdentifyConnectionAndTimeoutProblems() {
        val endpoint = "http://localhost:5000/api/analyze-sms/"

        val connectionFailure = networkFailureMessage(
            endpoint,
            java.net.ConnectException("Connection refused")
        )
        assertTrue(connectionFailure.contains("Backend is unreachable"))
        assertTrue(connectionFailure.contains(endpoint))

        val timeoutFailure = networkFailureMessage(
            endpoint,
            java.net.SocketTimeoutException("Read timed out")
        )
        assertTrue(timeoutFailure.contains("timed out"))
        assertTrue(timeoutFailure.contains(endpoint))
    }

    @Test
    fun healthCheckUsesGetAndRejectsUnhealthyResponses() {
        var requestedPath: String? = null
        val transport = object : AnalysisTransport {
            override fun post(path: String, body: String): ApiHttpResponse {
                throw AssertionError("Health checks must use GET.")
            }

            override fun get(path: String): ApiHttpResponse {
                requestedPath = path
                return ApiHttpResponse(200, """{"status":"healthy"}""")
            }
        }

        AnalysisApi("http://localhost:5000", transport).checkHealth()

        assertEquals("/api/health", requestedPath)

        val runningBackendTransport = object : AnalysisTransport {
            override fun post(path: String, body: String): ApiHttpResponse =
                throw AssertionError("Health checks must use GET.")

            override fun get(path: String): ApiHttpResponse =
                ApiHttpResponse(200, """{"status":"ok"}""")
        }
        AnalysisApi("http://localhost:5000", runningBackendTransport).checkHealth()

        val invalidTransport = object : AnalysisTransport {
            override fun post(path: String, body: String): ApiHttpResponse =
                throw AssertionError("Health checks must use GET.")

            override fun get(path: String): ApiHttpResponse =
                ApiHttpResponse(200, """{"status":"degraded"}""")
        }
        val error = try {
            AnalysisApi("http://localhost:5000", invalidTransport).checkHealth()
            throw AssertionError("Expected an unhealthy response to be rejected.")
        } catch (expected: InvalidAnalysisResponseException) {
            expected
        }
        assertTrue(error.message!!.contains("healthy"))
    }

    @Test
    fun healthCheckSurfacesHttpErrors() {
        val transport = object : AnalysisTransport {
            override fun post(path: String, body: String): ApiHttpResponse =
                throw AssertionError("Health checks must use GET.")

            override fun get(path: String): ApiHttpResponse =
                ApiHttpResponse(503, """{"message":"Maintenance"}""")
        }

        val error = try {
            AnalysisApi("http://localhost:5000", transport).checkHealth()
            throw AssertionError("Expected the HTTP error to be surfaced.")
        } catch (expected: BackendApiException) {
            expected
        }
        assertEquals(503, error.responseCode)
    }

    @Test
    fun analyzeQrSendsPayloadAndTypeAndMapsTheCompleteResponse() {
        var requestedPath: String? = null
        var requestedBody: String? = null
        val api = AnalysisApi(
            baseUrl = "http://localhost:5000",
            transport = AnalysisTransport { path, body ->
                requestedPath = path
                requestedBody = body
                ApiHttpResponse(
                    200,
                    """
                    {
                      "success": true,
                      "payload_type": "UPI",
                      "risk_level": "medium",
                      "risk_score": 58,
                      "findings": [
                        {
                          "code": "unverified_recipient",
                          "severity": "medium",
                          "description": "Recipient cannot be independently verified"
                        }
                      ],
                      "explanation": "REVIEW",
                      "recommended_action": "Check the payment details before proceeding.",
                      "fraud_verdict": "not_assessed",
                      "safety": {}
                    }
                    """.trimIndent()
                )
            }
        )

        val result = api.analyzeQr("  upi://pay?pa=merchant@upi  ", "upi")

        assertEquals("/api/qr/analyze", requestedPath)
        val request = JSONObject(requestedBody!!)
        assertEquals("  upi://pay?pa=merchant@upi  ", request.getString("payload"))
        assertEquals("UPI", request.getString("payload_type"))
        assertTrue(result.success)
        assertEquals("UPI", result.payloadType)
        assertEquals("MEDIUM", result.riskLevel)
        assertEquals(58, result.riskScore)
        assertEquals("REVIEW", result.classification)
        assertEquals(listOf("Recipient cannot be independently verified"), result.reasons)
        assertEquals("Check the payment details before proceeding.", result.recommendation)
    }

    @Test
    fun analyzeQrAcceptsUrlAndPlainTextPayloads() {
        listOf(
            "URL" to "https://example.test/path",
            "TEXT" to "Meeting at 10:30"
        ).forEach { (type, payload) ->
            val api = AnalysisApi(
                baseUrl = "http://localhost:5000",
                transport = AnalysisTransport { path, body ->
                    assertEquals("/api/qr/analyze", path)
                    assertEquals(type, JSONObject(body).getString("payload_type"))
                    ApiHttpResponse(
                        200,
                        """
                        {
                          "success": true,
                          "payload_type": "$type",
                          "risk_level": "low",
                          "risk_score": 0,
                          "explanation": "REVIEW",
                          "findings": [],
                          "recommended_action": "Check the destination or payment details independently."
                        }
                        """.trimIndent()
                    )
                }
            )

            assertEquals(type, api.analyzeQr(payload, type).payloadType)
        }
    }

    @Test
    fun analyzeQrRejectsUnsuccessfulOrIncompleteResponses() {
        listOf(
            """{"success":false}""",
            """{"success":true,"payload_type":"URL","risk_level":"LOW","risk_score":0,"reasons":[],"recommendation":"Check independently."}"""
        ).forEach { responseBody ->
            val api = AnalysisApi(
                baseUrl = "http://localhost:5000",
                transport = AnalysisTransport { _, _ -> ApiHttpResponse(200, responseBody) }
            )

            val exception = try {
                api.analyzeQr("https://example.test", "URL")
                throw AssertionError("Expected malformed QR response failure.")
            } catch (expected: InvalidAnalysisResponseException) {
                expected
            }

            assertTrue(exception.message!!.isNotBlank())
        }
    }

    @Test
    fun analyzeQrRejectsInvalidRiskScoresAndReasonShapes() {
        listOf(
            """{"success":true,"payload_type":"TEXT","risk_level":"UNKNOWN","risk_score":10,"classification":"REVIEW","reasons":[],"recommendation":"Check independently."}""",
            """{"success":true,"payload_type":"TEXT","risk_level":"LOW","risk_score":101,"classification":"REVIEW","reasons":[],"recommendation":"Check independently."}""",
            """{"success":true,"payload_type":"TEXT","risk_level":"LOW","risk_score":10,"classification":"REVIEW","reasons":["",7],"recommendation":"Check independently."}"""
        ).forEach { responseBody ->
            val api = AnalysisApi(
                baseUrl = "http://localhost:5000",
                transport = AnalysisTransport { _, _ -> ApiHttpResponse(200, responseBody) }
            )

            val exception = try {
                api.analyzeQr("plain text payload", "TEXT")
                throw AssertionError("Expected malformed QR response failure.")
            } catch (expected: InvalidAnalysisResponseException) {
                expected
            }

            assertTrue(exception.message!!.isNotBlank())
        }
    }

    @Test
    fun analyzeQrRejectsInvalidRequestAndPropagatesNetworkFailure() {
        val api = AnalysisApi(
            baseUrl = "http://localhost:5000",
            transport = AnalysisTransport { _, _ -> throw IOException("offline") }
        )

        val invalidRequest = try {
            api.analyzeQr("payload", "UNKNOWN")
            throw AssertionError("Expected invalid payload type failure.")
        } catch (expected: IllegalArgumentException) {
            expected
        }
        assertTrue(invalidRequest.message!!.contains("Payload type"))

        val networkFailure = try {
            api.analyzeQr("payload", "TEXT")
            throw AssertionError("Expected network failure.")
        } catch (expected: IOException) {
            expected
        }
        assertEquals("offline", networkFailure.message)
    }

    @Test
    fun analyzeUrlSendsRequestAndParsesServerResponse() {
        var requestedPath: String? = null
        var requestedBody: String? = null
        val api = AnalysisApi(
            baseUrl = "http://localhost:5000",
            transport = AnalysisTransport { path, body ->
                requestedPath = path
                requestedBody = body
                ApiHttpResponse(
                    200,
                    """{"success":true,"url":"https://login.example.test","predicted_class":"phishing","model_score":0.92,"warning":"Potential phishing URL detected.","disclaimer":"Use caution."}"""
                )
            }
        )

        val result = api.analyzeUrl("https://login.example.test")

        assertEquals("/api/analyze-url/", requestedPath)
        assertTrue(requestedBody!!.contains("url"))
        assertTrue(requestedBody!!.contains("https://login.example.test"))
        assertEquals("phishing", result.predictedClass)
        assertEquals(0.92, result.modelScore, 0.001)
    }

    @Test
    fun analyzeSmsSendsDedicatedEndpoint() {
        var requestedPath: String? = null
        val api = AnalysisApi(
            baseUrl = "http://localhost:5000",
            transport = AnalysisTransport { path, _ ->
                requestedPath = path
                ApiHttpResponse(
                    200,
                    """{"success":true,"prediction":"spam","status":"suspicious","risk_level":"high","user_message":"Suspicious.","recommendation":"Do not share OTP."}"""
                )
            }
        )

        val result = api.analyze("Suspicious KYC message")

        assertEquals("/api/analyze-sms/", requestedPath)
        assertEquals("HIGH", result.riskLevel)
        assertEquals("Suspicious.", result.assessment)
        assertEquals("Do not share OTP.", result.recommendedAction)
    }
}
