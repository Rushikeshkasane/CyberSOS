package com.example.cybersos

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class SecureTokenStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    @Throws(IOException::class)
    fun read(): String? {
        val encoded = preferences.getString(TOKEN_KEY, null) ?: return null
        try {
            val stored = Base64.decode(encoded, Base64.NO_WRAP)
            require(stored.size > IV_LENGTH)
            val iv = stored.copyOfRange(0, IV_LENGTH)
            val ciphertext = stored.copyOfRange(IV_LENGTH, stored.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateKey(),
                GCMParameterSpec(TAG_LENGTH_BITS, iv)
            )
            return cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
                .takeIf(String::isNotBlank)
                ?: throw IllegalStateException("Stored authentication token is empty.")
        } catch (error: Exception) {
            preferences.edit().remove(TOKEN_KEY).commit()
            throw IOException("Could not decrypt the saved authentication token.", error)
        }
    }

    @Throws(IOException::class)
    fun write(token: String) {
        require(token.isNotBlank()) { "Authentication token cannot be empty." }
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
            val stored = cipher.iv + encrypted
            check(
                preferences.edit()
                    .putString(TOKEN_KEY, Base64.encodeToString(stored, Base64.NO_WRAP))
                    .commit()
            ) { "Could not persist the authentication token." }
        } catch (error: Exception) {
            if (error is IllegalArgumentException) throw error
            throw IOException("Could not securely save the authentication token.", error)
        }
    }

    @Throws(IOException::class)
    fun clear() {
        if (!preferences.edit().remove(TOKEN_KEY).commit()) {
            throw IOException("Could not remove the saved authentication token.")
        }
    }

    fun hasToken(): Boolean = preferences.contains(TOKEN_KEY)

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEY_STORE
        )
        keyGenerator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return keyGenerator.generateKey()
    }

    private companion object {
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val KEY_ALIAS = "cybersos_auth_token_key"
        const val PREFERENCES_NAME = "cybersos_auth"
        const val TOKEN_KEY = "encrypted_access_token"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
        const val TAG_LENGTH_BITS = 128
    }
}
