package com.example.cybersos

internal object AuthCodeValidation {
    private val sixDigitChannels = setOf("email", "sms", "totp")

    fun requiresSixDigits(channel: String): Boolean = channel in sixDigitChannels

    fun isValid(channel: String, code: String): Boolean =
        when {
            requiresSixDigits(channel) -> code.matches(Regex("[0-9]{6}"))
            channel == "recovery" -> code.isNotBlank()
            else -> false
        }
}
