
package com.example.cybersos

import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.example.cybersos.security.manual.withBackendUnavailable

class AnalysisApiTest {

    @Test
    fun analyzeUrlSendsRequestAndParsesPhishingResponse() {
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
                      "url": "http://suspicious-example.test",
                      "predicted_class": "phishing",
                      "model_score": 0.95,
                      "warning": "Potential phishing indicators detected.",
                      "disclaimer": "Do not enter credentials or financial information."
                    }
                    """.trimIndent()
                )
            }
        )

        val result = api.analyzeUrl("  http://suspicious-example.test  ")

        assertEquals("/api/analyze-url/", requestedPath)
        assertEquals("http://suspicious-example.test", JSONObject(requestedBody!!).getString("url"))
        assertEquals("phishing", result.predictedClass)
        assertEquals(0.95, result.modelScore, 0.001)
        assertTrue(result.warning.contains("phishing"))
    }

    @Test
    fun analyzeUrlParsesLegitimateResponseAndRejectsInvalidInput() {
        val api = AnalysisApi(
            baseUrl = "http://localhost:5000",
            transport = AnalysisTransport { _, _ ->
                ApiHttpResponse(
                    200,
                    """
                    {
                      "success": true,
                      "url": "https://example.com",
                      "predicted_class": "legitimate",
                      "model_score": 0.85,
                      "warning": "No phishing indicators were detected.",
                      "disclaimer": "This is not a safety guarantee."
                    }
                    """.trimIndent()
                )
            }
        )

        assertEquals("legitimate", api.analyzeUrl("https://example.com").predictedClass)

        val emptyInput = try {
            api.analyzeUrl("  ")
            throw AssertionError("Expected empty URL rejection.")
        } catch (expected: IllegalArgumentException) {
            expected
        }
        assertTrue(emptyInput.message!!.contains("empty"))
    }

    @Test
    fun analyzeUrlRejectsMalformedAndBackendErrorResponses() {
        val malformedApi = AnalysisApi(
            baseUrl = "http://localhost:5000",
            transport = AnalysisTransport { _, _ -> ApiHttpResponse(200, "{not json}") }
        )
        val malformed = try {
            malformedApi.analyzeUrl("https://example.com")
            throw AssertionError("Expected malformed URL response failure.")
        } catch (expected: InvalidAnalysisResponseException) {
            expected
        }
        assertTrue(malformed.message!!.contains("JSON"))

        val backendApi = AnalysisApi(
            baseUrl = "http://localhost:5000",
            transport = AnalysisTransport { _, _ ->
                ApiHttpResponse(503, """{"success":false,"message":"URL analysis is temporarily unavailable."}""")
            }
        )
        val backendError = try {
            backendApi.analyzeUrl("https://example.com")
            throw AssertionError("Expected backend URL error.")
        } catch (expected: BackendApiException) {
            expected
        }
        assertEquals(503, backendError.responseCode)
        assertTrue(backendError.message!!.contains("temporarily unavailable"))
    }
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
    fun analyzeMarathiSendsUnicodeMessageAndParsesModelFields() {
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
                      "language": "Marathi",
                      "prediction": "SPAM",
                      "classification_type": "binary_spam_detection",
                      "risk_level": "MEDIUM",
                      "reasons": [],
                      "recommended_action": "Verify this request independently.",
                      "model_name": "marathi_advanced_v3",
                      "message": "The experimental Marathi model classified this message as SPAM.",
                      "received_text": "तुमचे खाते बंद होईल."
                    }
                    """.trimIndent()
                )
            }
        )

        val result = api.analyzeMarathi("  तुमचे खाते बंद होईल.  ")

        assertEquals("/api/predict-marathi", requestedPath)
        assertEquals("तुमचे खाते बंद होईल.", JSONObject(requestedBody!!).getString("message"))
        assertEquals("SPAM", result.prediction)
        assertEquals("MEDIUM", result.riskLevel)
        assertEquals("binary_spam_detection", result.classificationType)
        assertEquals("marathi_advanced_v3", result.modelName)
        assertEquals("Verify this request independently.", result.recommendedAction)
        assertEquals("तुमचे खाते बंद होईल.", result.receivedText)
    }

    @Test
    fun analyzeMarathiRejectsMalformedResponseAndEmptyInput() {
        val api = AnalysisApi(
            baseUrl = "http://localhost:5000",
            transport = AnalysisTransport { _, _ ->
                ApiHttpResponse(
                    200,
                    """{"success":true,"language":"Marathi","prediction":"SCAM"}"""
                )
            }
        )

        val emptyInput = try {
            api.analyzeMarathi("  ")
            throw AssertionError("Expected empty input rejection.")
        } catch (expected: IllegalArgumentException) {
            expected
        }
        assertTrue(emptyInput.message!!.contains("empty"))

        val invalidResponse = try {
            api.analyzeMarathi("संदेश")
            throw AssertionError("Expected invalid Marathi response rejection.")
        } catch (expected: InvalidAnalysisResponseException) {
            expected
        }
        assertTrue(invalidResponse.message!!.isNotBlank())
    }

    @Test
    fun backendValidationErrorUsesErrorField() {
        listOf(
            """{"status":"error","error":"Message cannot be empty."}""",
            """{"status":"error","message":"Message cannot be empty."}"""
        ).forEach { body ->
            val api = AnalysisApi(
                baseUrl = "http://localhost:5000",
                transport = AnalysisTransport { _, _ ->
                    ApiHttpResponse(400, body)
                }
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
            transport = AnalysisTransport { _, _ ->
                throw IOException("offline")
            }
        )

        val exception = try {
            api.analyzeHybrid("valid request", "86f7301a-5493-4891-b6f4-bdb5b87d390a")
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

        val result = api.analyzeQr(
            "  upi://pay?pa=merchant@upi  ",
            "upi"
        )

        assertEquals("/api/qr/analyze", requestedPath)

        val request = JSONObject(requestedBody!!)

        assertEquals(
            "  upi://pay?pa=merchant@upi  ",
            request.getString("payload")
        )
        assertEquals("UPI", request.getString("payload_type"))
        assertTrue(result.success)
        assertEquals("UPI", result.payloadType)
        assertEquals("MEDIUM", result.riskLevel)
        assertEquals(58, result.riskScore)
        assertEquals("REVIEW", result.classification)
        assertEquals(
            listOf("Recipient cannot be independently verified"),
            result.reasons
        )
        assertEquals(
            "Check the payment details before proceeding.",
            result.recommendation
        )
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
                    assertEquals(
                        type,
                        JSONObject(body).getString("payload_type")
                    )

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

            assertEquals(
                type,
                api.analyzeQr(payload, type).payloadType
            )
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
                transport = AnalysisTransport { _, _ ->
                    ApiHttpResponse(200, responseBody)
                }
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
                transport = AnalysisTransport { _, _ ->
                    ApiHttpResponse(200, responseBody)
                }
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
            transport = AnalysisTransport { _, _ ->
                throw IOException("offline")
            }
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
    fun analyzeUrlSendsExpectedRequestAndParsesBackendPrediction() {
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
                      "url": "https://example.test/login",
                      "predicted_class": "phishing",
                      "model_score": 0.92,
                      "warning": "The URL may be unsafe.",
                      "disclaimer": "Model output is not definitive."
                    }
                    """.trimIndent()
                )
            }
        )

        val result = api.analyzeUrl(" https://example.test/login ")

        assertEquals("/api/analyze-url/", requestedPath)
        assertEquals(
            "https://example.test/login",
            JSONObject(requestedBody!!).getString("url")
        )
        assertEquals("phishing", result.predictedClass)
        assertEquals(0.92, result.modelScore, 0.001)
    }

    @Test
    fun backendFailureReturnsExplicitLocalFallback() {
        val api = AnalysisApi(
            baseUrl = "http://localhost:5000",
            transport = AnalysisTransport { _, _ ->
                ApiHttpResponse(503, """{"error":"offline"}""")
            }
        )

        val outcome = runBackendWithLocalFallback(
            backendCall = {
                api.analyzeUrl("https://example.test")
            },
            localFallback = { failure ->
                "local:${failure.kind}:${failure.statusCode}"
            }
        )

        assertTrue(outcome is BackendAttempt.LocalFallback)

        val fallback = outcome as BackendAttempt.LocalFallback

        assertEquals(
            "local:${BackendFailureKind.HTTP}:503",
            fallback.value
        )
        assertEquals(503, fallback.failure.statusCode)
    }

    @Test
    fun missingQrEndpointFallsBackAndLabelsUnavailableBackend() {
        val api = AnalysisApi(
            baseUrl = "http://localhost:5000",
            transport = AnalysisTransport { _, _ ->
                ApiHttpResponse(404, """{"error":"Not Found"}""")
            }
        )

        val payload = "Please share your OTP."

        val outcome = runBackendWithLocalFallback(
            backendCall = {
                api.analyzeQr(payload, "TEXT")
            },
            localFallback = { failure ->
                com.example.cybersos.QrContentAnalyzer.analyze(payload)
                    .withBackendUnavailable(failure)
            }
        )

        assertTrue(outcome is BackendAttempt.LocalFallback)

        val fallback = outcome as BackendAttempt.LocalFallback

        assertEquals(BackendFailureKind.HTTP, fallback.failure.kind)
        assertEquals(404, fallback.failure.statusCode)

        assertNotNull(
            fallback.value.suspiciousIndicators.firstOrNull {
                it.contains(
                    "Backend QR analysis is unavailable (HTTP 404)"
                )
            }
        )

        assertFalse(fallback.value.suspiciousIndicators.isEmpty())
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
                    """
                    {
                      "success": true,
                      "prediction": "spam",
                      "status": "suspicious",
                      "risk_level": "high",
                      "user_message": "Suspicious.",
                      "recommendation": "Do not share OTP."
                    }
                    """.trimIndent()
                )
            }
        )

        val result = api.analyze("Suspicious KYC message")

        assertEquals("/api/analyze-sms/", requestedPath)
        assertEquals("HIGH", result.riskLevel)
        assertEquals("Suspicious.", result.assessment)
        assertEquals("Do not share OTP.", result.recommendedAction)
    }

    @Test
    fun analyzeHybridUsesHybridEndpointAndKeepsBackendRiskAuthoritative() {
        val requestId = "86f7301a-5493-4891-b6f4-bdb5b87d390a"
        val api = AnalysisApi(
            baseUrl = "http://localhost:5000",
            transport = hybridTransport(
                expectedMessage = "Your appointment with Dr. Sharma is confirmed for tomorrow at 10:30 AM. Please arrive 10 minutes early.",
                expectedRequestId = requestId,
                responseBody = """
                    {
                      "prediction": "Legitimate",
                      "risk_level": "LOW",
                      "classification_type": "legitimate",
                      "model_name": "hybrid-v1",
                      "model_scores": {"legitimate": 0.98, "scam": 0.02},
                      "secondary_prediction": "spam",
                      "secondary_spam_score": 0.99,
                      "reasons": ["No scam indicators found."],
                      "recommended_action": "Continue with normal caution."
                    }
                """.trimIndent()
            )
        )

        val result = api.analyzeHybrid(
            "Your appointment with Dr. Sharma is confirmed for tomorrow at 10:30 AM. Please arrive 10 minutes early.",
            requestId
        )

        assertEquals("/api/analyze-hybrid", AnalysisApi.HYBRID_ANALYSIS_PATH)
        assertEquals("Legitimate", result.prediction)
        assertEquals("LOW", result.riskLevel)
        assertEquals("Legitimate", result.assessment)
        assertEquals("legitimate", result.classificationType)
        assertEquals("hybrid-v1", result.modelName)
        assertEquals(0.98, result.modelScores!!["legitimate"]!!, 0.0)
        assertEquals(0.99, result.secondarySpamScore!!, 0.0)
        assertEquals(requestId, result.requestId)
        assertEquals(requestId, result.responseRequestId)
        assertEquals(200, result.httpStatusCode)
    }

    @Test
    fun analyzeHybridMapsBothScamExamplesToBackendHighRisk() {
        val examples = listOf(
            "URGENT! Your bank account will be blocked today. Verify your KYC immediately using this link to avoid suspension." to
                "Scam / Fraud",
            "Congratulations! You have won a free iPhone. Click this link immediately and pay the delivery fee to claim your prize." to
                "Scam / Fraud"
        )

        examples.forEachIndexed { index, (message, prediction) ->
            val requestId = "86f7301a-5493-4891-b6f4-bdb5b87d390${index + 1}"
            val api = AnalysisApi(
                baseUrl = "http://localhost:5000",
                transport = hybridTransport(
                    expectedMessage = message,
                    expectedRequestId = requestId,
                    responseBody = """
                        {
                          "prediction": "$prediction",
                          "risk_level": "HIGH",
                          "classification_type": "fraud",
                          "model_name": "hybrid-v1",
                          "model_scores": {"legitimate": 0.01, "scam": 0.99},
                          "secondary_prediction": "spam",
                          "secondary_spam_score": 0.99,
                          "reasons": ["Urgency and an unverified link."],
                          "recommended_action": "Do not follow the link."
                        }
                    """.trimIndent()
                )
            )

            val result = api.analyzeHybrid(message, requestId)

            assertEquals(prediction, result.prediction)
            assertEquals("HIGH", result.riskLevel)
        }
    }

    @Test
    fun analyzeHybridRejectsMissingRiskOrMismatchedRequestId() {
        val requestId = "86f7301a-5493-4891-b6f4-bdb5b87d390a"
        val missingRiskApi = AnalysisApi(
            baseUrl = "http://localhost:5000",
            transport = hybridTransport(
                expectedMessage = "message",
                expectedRequestId = requestId,
                responseBody = """{"prediction":"Legitimate"}"""
            )
        )
        val missingRiskError = try {
            missingRiskApi.analyzeHybrid("message", requestId)
            throw AssertionError("Expected missing risk level to be rejected.")
        } catch (expected: InvalidAnalysisResponseException) {
            expected
        }
        assertTrue(missingRiskError.message!!.contains("risk_level"))

        val invalidRiskApi = AnalysisApi(
            baseUrl = "http://localhost:5000",
            transport = hybridTransport(
                expectedMessage = "message",
                expectedRequestId = requestId,
                responseBody = """{"prediction":"Legitimate","risk_level":"UNKNOWN"}"""
            )
        )
        val invalidRiskError = try {
            invalidRiskApi.analyzeHybrid("message", requestId)
            throw AssertionError("Expected invalid risk level to be rejected.")
        } catch (expected: InvalidAnalysisResponseException) {
            expected
        }
        assertTrue(invalidRiskError.message!!.contains("risk level"))

        val noEchoApi = AnalysisApi(
            baseUrl = "http://localhost:5000",
            transport = object : AnalysisTransport {
                override fun post(path: String, body: String): ApiHttpResponse =
                    throw AssertionError("Hybrid requests must include a request ID.")

                override fun post(
                    path: String,
                    body: String,
                    requestId: String
                ): ApiHttpResponse = ApiHttpResponse(
                    200,
                    """{"prediction":"Legitimate","risk_level":"LOW"}"""
                )
            }
        )
        val noEchoResult = noEchoApi.analyzeHybrid("message", requestId)
        assertEquals(requestId, noEchoResult.requestId)
        assertEquals(null, noEchoResult.responseRequestId)

        val mismatchedIdApi = AnalysisApi(
            baseUrl = "http://localhost:5000",
            transport = object : AnalysisTransport {
                override fun post(path: String, body: String): ApiHttpResponse =
                    throw AssertionError("Hybrid requests must include a request ID.")

                override fun post(
                    path: String,
                    body: String,
                    requestId: String
                ): ApiHttpResponse = ApiHttpResponse(
                    200,
                    """{"prediction":"Legitimate","risk_level":"LOW"}""",
                    "00000000-0000-0000-0000-000000000000"
                )
            }
        )
        val requestIdError = try {
            mismatchedIdApi.analyzeHybrid("message", requestId)
            throw AssertionError("Expected mismatched request ID to be rejected.")
        } catch (expected: InvalidAnalysisResponseException) {
            expected
        }
        assertTrue(requestIdError.message!!.contains("request ID"))
    }

    private fun hybridTransport(
        expectedMessage: String,
        expectedRequestId: String,
        responseBody: String
    ): AnalysisTransport = object : AnalysisTransport {
        override fun post(path: String, body: String): ApiHttpResponse =
            throw AssertionError("Hybrid requests must include a request ID.")

        override fun post(path: String, body: String, requestId: String): ApiHttpResponse {
            assertEquals("/api/analyze-hybrid", path)
            assertEquals(expectedMessage, JSONObject(body).getString("message"))
            assertEquals(expectedRequestId, requestId)
            return ApiHttpResponse(200, responseBody, requestId)
        }
    }
}
