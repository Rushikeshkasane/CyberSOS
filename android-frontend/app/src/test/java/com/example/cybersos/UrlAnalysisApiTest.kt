package com.example.cybersos

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlAnalysisApiTest {
    @Test
    fun analyzeUrlPostsUrlToBackendAndParsesModelResponse() {
        var requestedPath: String? = null
        var requestedBody: String? = null
        val api = AnalysisApi(
            baseUrl = "http://127.0.0.1:5000/",
            transport = AnalysisTransport { path, body ->
                requestedPath = path
                requestedBody = body
                ApiHttpResponse(
                    200,
                    """
                    {
                      "success": true,
                      "url": "https://example.com/login",
                      "predicted_class": "phishing",
                      "model_score": 0.92,
                      "warning": "Potential phishing URL detected. Do not open it.",
                      "disclaimer": "A legitimate prediction does not guarantee safety."
                    }
                    """.trimIndent()
                )
            }
        )

        val response = api.analyzeUrl(" https://example.com/login ")

        assertEquals("/api/analyze-url/", requestedPath)
        assertEquals(
            "https://example.com/login",
            JSONObject(requestedBody!!).getString("url")
        )
        assertEquals("phishing", response.predictedClass)
        assertEquals(0.92, response.modelScore, 0.0)
        assertEquals("Potential phishing URL detected. Do not open it.", response.warning)
        assertEquals("A legitimate prediction does not guarantee safety.", response.disclaimer)
    }

    @Test
    fun analyzeUrlRejectsInvalidUrlBeforeSendingRequest() {
        val api = AnalysisApi(
            baseUrl = "http://127.0.0.1:5000",
            transport = AnalysisTransport { _, _ ->
                throw AssertionError("Invalid URLs must not be sent.")
            }
        )

        listOf(
            "",
            "not a URL",
            "ftp://example.com",
            "https://example.com/%zz",
            "https://.",
            "https://example.com:abc",
            "https://example.com:65536"
        ).forEach { url ->
            val exception = try {
                api.analyzeUrl(url)
                throw AssertionError("Expected invalid URL to be rejected.")
            } catch (expected: IllegalArgumentException) {
                expected
            }
            assertTrue(exception.message!!.isNotBlank())
        }
    }

    @Test
    fun analyzeUrlSurfacesBackendHttpError() {
        val api = AnalysisApi(
            baseUrl = "http://127.0.0.1:5000",
            transport = AnalysisTransport { path, _ ->
                assertEquals("/api/analyze-url/", path)
                ApiHttpResponse(
                    503,
                    """{"success":false,"error":"service_unavailable","message":"URL analysis is temporarily unavailable."}"""
                )
            }
        )

        val exception = try {
            api.analyzeUrl("https://example.com")
            throw AssertionError("Expected backend HTTP error.")
        } catch (expected: BackendApiException) {
            expected
        }

        assertEquals(503, exception.responseCode)
        assertEquals("URL analysis is temporarily unavailable.", exception.message)
    }

    @Test
    fun analyzeUrlRejectsMalformedOrIncompleteSuccessfulResponse() {
        val invalidResponses = listOf(
            """{"success":false}""",
            """{"success":true,"url":"https://example.com","predicted_class":"unknown","model_score":0.5,"warning":"Warning","disclaimer":"Disclaimer"}""",
            """{"success":true,"url":"https://example.com","predicted_class":"phishing","model_score":1.1,"warning":"Warning","disclaimer":"Disclaimer"}""",
            """{"success":true,"url":"https://other.example","predicted_class":"phishing","model_score":0.5,"warning":"Warning","disclaimer":"Disclaimer"}""",
            """{"success":true,"url":"https://example.com","predicted_class":"phishing","model_score":0.5,"disclaimer":"Disclaimer"}"""
        )

        invalidResponses.forEach { body ->
            val api = AnalysisApi(
                baseUrl = "http://127.0.0.1:5000",
                transport = AnalysisTransport { _, _ -> ApiHttpResponse(200, body) }
            )
            val exception = try {
                api.analyzeUrl("https://example.com")
                throw AssertionError("Expected invalid URL response.")
            } catch (expected: InvalidAnalysisResponseException) {
                expected
            }
            assertTrue(exception.message!!.isNotBlank())
        }
    }
}
