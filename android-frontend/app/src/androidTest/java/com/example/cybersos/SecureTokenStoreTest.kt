package com.example.cybersos

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SecureTokenStoreTest {
    @Test
    fun tokenIsEncryptedAtRestAndCanBeReadAndDeleted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SecureTokenStore(context)
        val token = "test.jwt.token"
        val preferences = context.getSharedPreferences("cybersos_auth", Context.MODE_PRIVATE)

        store.clear()
        try {
            store.write(token)
            assertNotEquals(token, preferences.getString("encrypted_access_token", null))
            assertEquals(token, store.read())
        } finally {
            store.clear()
        }
        assertEquals(null, store.read())
    }
}
