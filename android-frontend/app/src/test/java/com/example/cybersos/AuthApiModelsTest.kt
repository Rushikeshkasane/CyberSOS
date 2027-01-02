
package com.example.cybersos

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthApiModelsTest {
    private val gson = Gson()

    @Test
    fun registerRequestMatchesBackendFieldNames() {
        val json = gson.toJson(
            RegisterRequest(
                "A User",
                "user@example.test",
                "+919876543210",
                "a long password"
            )
        )

        assertEquals(
            """{"name":"A User","email":"user@example.test","phone_number":"+919876543210","password":"a long password"}""",
            json
        )
    }

    @Test
    fun registrationResponseParsesBackendEnvelope() {
        val response = gson.fromJson(
            """
                {
                  "success": true,
                  "message": "Verification codes sent.",
                  "registration_id": "registration-id",
                  "expires_in": 300,
                  "resend_after": 60
                }
            """.trimIndent(),
            AuthResponse::class.java
        )

        assertTrue(response.success)
        assertEquals("Verification codes sent.", response.message)
        assertEquals("registration-id", response.registration_id)
        assertNull(response.user)
    }

    @Test
    fun registrationVerificationRequestUsesBackendFields() {
        val json = gson.toJson(
            RegistrationVerifyRequest("registration-id", "email", "123456")
        )

        assertEquals(
            """{"registration_id":"registration-id","channel":"email","code":"123456"}""",
            json
        )
    }

    @Test
    fun loginResponseParsesMfaChallengeWithoutPrematureToken() {
        val response = gson.fromJson(
            """
                {
                  "success": true,
                  "message": "Complete multi-factor verification.",
                  "mfa_required": true,
                  "challenge_id": "challenge-id",
                  "channel": "email"
                }
            """.trimIndent(),
            AuthResponse::class.java
        )

        assertTrue(response.success)
        assertEquals("challenge-id", response.challenge_id)
        assertEquals("email", response.channel)
        assertTrue(response.mfa_required == true)
        assertNull(response.access_token)
    }

    @Test
    fun loginResponseParsesBackendEnvelopeWithoutSecretFields() {
        val response = gson.fromJson(
            """
                {
                  "success": true,
                  "message": "Login successful.",
                  "access_token": "test-token",
                  "session_id": "session-id",
                  "user": {
                    "id": 7,
                    "name": "A User",
                    "email": "user@example.test",
                    "created_at": "2026-12-31T12:00:00+00:00"
                  }
                }
            """.trimIndent(),
            AuthResponse::class.java
        )

        assertTrue(response.success)
        assertEquals("test-token", response.access_token)
        assertEquals("session-id", response.session_id)
        assertEquals(7, response.user?.id)
        assertEquals("user@example.test", response.user?.email)
        assertFalse(gson.toJson(response).contains("password_hash"))
    }
}
