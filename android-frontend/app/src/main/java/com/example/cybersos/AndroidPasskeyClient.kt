package com.example.cybersos

import android.content.Context
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

internal class AndroidPasskeyClient(context: Context) {
    private val credentialManager = CredentialManager.create(context)
    private val gson = Gson()

    suspend fun authenticate(
        context: Context,
        requestJson: String
    ): Map<String, Any> {
        val result = credentialManager.getCredential(
            context,
            GetCredentialRequest(
                listOf(GetPublicKeyCredentialOption(requestJson))
            )
        )
        val credential = result.credential as? PublicKeyCredential
            ?: throw AuthApiException("The selected credential is not a passkey.")
        return parseCredential(credential.authenticationResponseJson)
    }

    suspend fun register(
        context: Context,
        requestJson: String
    ): Map<String, Any> {
        val result = credentialManager.createCredential(
            context,
            CreatePublicKeyCredentialRequest(requestJson)
        )
        val credential = result as? androidx.credentials.CreatePublicKeyCredentialResponse
            ?: throw AuthApiException("The credential provider did not return a passkey.")
        return parseCredential(credential.registrationResponseJson)
    }

    private fun parseCredential(json: String): Map<String, Any> {
        val type = object : TypeToken<Map<String, Any>>() {}.type
        return gson.fromJson<Map<String, Any>>(json, type)
            ?: throw AuthApiException("The passkey provider returned an invalid response.")
    }
}
