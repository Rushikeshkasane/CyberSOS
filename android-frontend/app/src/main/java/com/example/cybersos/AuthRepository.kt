package com.example.cybersos

import android.content.Context
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class AuthRepository private constructor(context: Context) {
    private val tokenStore = SecureTokenStore(context)
    private val service = createService(tokenStore)
    private val gson = Gson()

    suspend fun register(name: String, email: String, password: String): AuthUser =
        withContext(Dispatchers.IO) {
            val response = service.register(RegisterRequest(name, email, password))
            requireSuccessful(response).user
                ?: throw AuthApiException("The registration response did not include a user.")
        }

    suspend fun login(email: String, password: String): AuthUser = withContext(Dispatchers.IO) {
        val result = requireSuccessful(service.login(LoginRequest(email, password)))
        val token = result.access_token
            ?.takeIf(String::isNotBlank)
            ?: throw AuthApiException("The login response did not include an access token.")
        val user = result.user
            ?: throw AuthApiException("The login response did not include user information.")
        tokenStore.write(token)
        user
    }

    suspend fun currentUser(): AuthUser? = withContext(Dispatchers.IO) {
        if (!tokenStore.hasToken()) return@withContext null
        val response = service.currentUser()
        if (response.code() == 401 || response.code() == 404) {
            tokenStore.clear()
            return@withContext null
        }
        requireSuccessful(response).user
            ?: throw AuthApiException("The current-user response did not include user information.")
    }

    fun hasStoredToken(): Boolean = tokenStore.hasToken()

    suspend fun logout(): Unit = withContext(Dispatchers.IO) {
        var logoutError: Exception? = null
        try {
            requireSuccessful(service.logout())
        } catch (error: Exception) {
            logoutError = error
        }

        try {
            tokenStore.clear()
        } catch (clearError: IOException) {
            if (logoutError != null) clearError.addSuppressed(logoutError)
            throw AuthTokenStorageException(clearError)
        }
        logoutError?.let { throw it }
        Unit
    }

    private fun requireSuccessful(response: Response<AuthResponse>): AuthResponse {
        val body = response.body()
        if (!response.isSuccessful || body == null || !body.success) {
            val errorBody = response.errorBody()?.string()
            val message = errorBody?.let {
                runCatching { gson.fromJson(it, AuthResponse::class.java)?.message }.getOrNull()
            }?.takeIf(String::isNotBlank)
                ?: body?.message?.takeIf(String::isNotBlank)
                ?: "Authentication request failed (HTTP ${response.code()})."
            throw AuthApiException(message, response.code())
        }
        return body
    }

    private fun createService(store: SecureTokenStore): AuthApiService {
        val authInterceptor = Interceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val requiresToken = path.endsWith("/api/auth/me") ||
                path.endsWith("/api/auth/logout")
            val token = if (requiresToken) store.read() else null
            val authenticatedRequest = if (token != null) {
                request.newBuilder()
                    .header("Authorization", "Bearer $token")
                    .build()
            } else {
                request
            }
            chain.proceed(authenticatedRequest)
        }
        val client = OkHttpClient.Builder()
            .addInterceptor(authInterceptor)
            .connectTimeout(BackendApi.CONNECT_TIMEOUT_MILLIS.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(BackendApi.READ_TIMEOUT_MILLIS.toLong(), TimeUnit.MILLISECONDS)
            .writeTimeout(BackendApi.READ_TIMEOUT_MILLIS.toLong(), TimeUnit.MILLISECONDS)
            .build()

        return Retrofit.Builder()
            .baseUrl(BackendApi.baseUrl)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(AuthApiService::class.java)
    }

    companion object {
        @Volatile
        private var instance: AuthRepository? = null

        fun getInstance(context: Context): AuthRepository =
            instance ?: synchronized(this) {
                instance ?: AuthRepository(context.applicationContext).also { instance = it }
            }
    }
}

internal class AuthApiException(
    message: String,
    val statusCode: Int? = null
) : Exception(message)

internal class AuthTokenStorageException(cause: Throwable) :
    Exception("Could not clear the local authentication token.", cause)
