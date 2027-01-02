package com.example.cybersos

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthCodeValidationTest {
    @Test
    fun acceptsSixDigitEmailSmsAndAuthenticatorCodes() {
        listOf("email", "sms", "totp").forEach { channel ->
            assertTrue(AuthCodeValidation.isValid(channel, "123456"))
        }
    }

    @Test
    fun rejectsNonNumericOrIncorrectLengthOtpCodes() {
        listOf("email", "sms", "totp").forEach { channel ->
            assertFalse(AuthCodeValidation.isValid(channel, "12345"))
            assertFalse(AuthCodeValidation.isValid(channel, "1234567"))
            assertFalse(AuthCodeValidation.isValid(channel, "12a456"))
        }
    }

    @Test
    fun recoveryCodeDoesNotUseSixDigitOtpValidation() {
        assertTrue(AuthCodeValidation.isValid("recovery", "ABCD-1234"))
        assertFalse(AuthCodeValidation.isValid("recovery", " "))
        assertFalse(AuthCodeValidation.isValid("unknown", "123456"))
    }
}
