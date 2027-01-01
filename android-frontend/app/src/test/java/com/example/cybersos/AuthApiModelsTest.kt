package com.example.cybersos

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthApiModelsTest {
    private val gson = Gson()

    @Test
    fun registerRequestMatchesBackendFieldNames() {
        val json = gson.toJson(RegisterRequest("A User", "user@example.test", "a long password"))

        assertEquals(
            """{"name":"A User","email":"user@example.test","password":"a long password"}""",
            json
        )
    }

    @Test
    fun registrationResponseParsesBackendEnvelope() {
        val response = gson.fromJson(
            """
                {
                  "success": true,
                  "message": "Registration successful.",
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
        assertEquals("Registration successful.", response.message)
        assertEquals(7, response.user?.id)
        assertEquals("user@example.test", response.user?.email)
    }

    @Test
    fun loginResponseParsesBackendEnvelopeWithoutSecretFields() {
        val response = gson.fromJson(
            """
                {
                  "success": true,
                  "message": "Login successful.",
                  "access_token": "test-token",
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
        assertEquals(7, response.user?.id)
        assertEquals("user@example.test", response.user?.email)
        assertFalse(gson.toJson(response).contains("password_hash"))
    }
}
