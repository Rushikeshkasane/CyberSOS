package com.example.cybersos

import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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

        assertEquals("/analyze", requestedPath)
        assertTrue(requestedBody!!.contains(""""message":"Hello""""))
        assertEquals("LOW", result.riskLevel)
        assertEquals("Few signals.", result.assessment)
        assertEquals("Stay cautious.", result.recommendedAction)
        assertEquals("Hello", result.receivedText)
        assertTrue(result.reasons.isEmpty())
    }

    @Test
    fun analyzeHybridSendsRequestAndMapsModelMetadata() {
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
                      "status": "success",
                      "analysis_status": "Hybrid analysis",
                      "analysis_source": "hybrid",
                      "message": "The primary model classified this message as Scam / Fraud.",
                      "risk_level": "HIGH",
                      "prediction": "Scam / Fraud",
                      "classification_type": "three_class_scam_detection",
                      "model_name": "three_class_model.joblib",
                      "secondary_status": "available",
                      "reasons": ["Urgency language"],
                      "recommended_action": "Verify through an official channel.",
                      "received_text": "Urgent OTP request"
                    }
                    """.trimIndent()
                )
            }
        )

        val result = api.analyzeHybrid("  Urgent OTP request  ")

        assertEquals("/api/analyze-hybrid", requestedPath)
        assertEquals("Urgent OTP request", JSONObject(requestedBody!!).getString("message"))
        assertEquals("HIGH", result.riskLevel)
        assertEquals("Scam / Fraud", result.prediction)
        assertEquals("three_class_scam_detection", result.classificationType)
        assertEquals("three_class_model.joblib", result.modelName)
        assertEquals("hybrid", result.analysisSource)
        assertEquals("Urgent OTP request", result.receivedText)
    }

    @Test
    fun hybridLegitimateAndMediumAndMissingRiskCases() {
        val legitimate = AnalysisResponseParser.parse(
            """
            {
              "status": "success",
              "prediction": "Legitimate",
              "risk_level": "LOW",
              "classification_type": "three_class_scam_detection",
              "model_name": "three_class_model.joblib",
              "reasons": ["Primary three-class model prediction: Legitimate."],
              "recommended_action": "No strong warning was found."
            }
            """.trimIndent(),
            "submitted"
        )
        assertEquals("Legitimate", legitimate.prediction)
        assertEquals("LOW", legitimate.riskLevel)

        val medium = AnalysisResponseParser.parse(
            """
            {
              "status": "success",
              "prediction": "General Spam",
              "risk_level": "MEDIUM",
              "classification_type": "three_class_scam_detection",
              "model_name": "three_class_model.joblib",
              "reasons": ["Spam indicators detected."]
            }
            """.trimIndent(),
            "submitted"
        )
        assertEquals("General Spam", medium.prediction)
        assertEquals("MEDIUM", medium.riskLevel)

        val disagreement = AnalysisResponseParser.parse(
            """
            {
              "status": "success",
              "prediction": "Legitimate",
              "risk_level": "LOW",
              "secondary_prediction": "spam",
              "secondary_spam_score": 0.80
            }
            """.trimIndent(),
            "submitted"
        )
        assertEquals("LOW", disagreement.riskLevel)
        assertEquals("spam", disagreement.secondaryPrediction)
        assertEquals(0.80, disagreement.secondarySpamScore!!, 0.001)

        try {
            AnalysisResponseParser.parse(
                """{"status":"success","prediction":"Legitimate"}""",
                "submitted"
            )
            throw AssertionError("Expected missing risk_level failure.")
        } catch (expected: InvalidAnalysisResponseException) {
            assertTrue(expected.message!!.contains("risk_level"))
        }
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
}
