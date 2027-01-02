package com.example.cybersos

import android.content.Context
import android.os.Build
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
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
    @Volatile
    private var pendingLegacyContact: LegacyContactCredentials? = null

    suspend fun register(
        name: String,
        email: String,
        phoneNumber: String,
        password: String
    ): AuthResponse = withContext(Dispatchers.IO) {
        requireSuccessful(service.register(RegisterRequest(name, email, phoneNumber, password))) {
            it.success
        }
    }

    suspend fun verifyRegistration(
        registrationId: String,
        channel: String,
        code: String
    ): AuthResponse = withContext(Dispatchers.IO) {
        requireSuccessful(
            service.verifyRegistration(RegistrationVerifyRequest(registrationId, channel, code))
        ) { it.success }
    }

    suspend fun resendRegistrationCode(registrationId: String, channel: String): AuthResponse =
        withContext(Dispatchers.IO) {
            requireSuccessful(
                service.resendRegistrationCode(RegistrationResendRequest(registrationId, channel))
            ) { it.success }
        }

    suspend fun startLegacyContactVerification(
        email: String,
        password: String,
        phoneNumber: String
    ): AuthResponse = withContext(Dispatchers.IO) {
        val result = requireSuccessful(
            service.startLegacyContactVerification(
                LegacyContactStartRequest(email, password, phoneNumber)
            )
        ) { it.success }
        pendingLegacyContact = LegacyContactCredentials(email, password, phoneNumber)
        result
    }

    suspend fun resendLegacyContact(): AuthResponse = withContext(Dispatchers.IO) {
        val credentials = pendingLegacyContact
            ?: throw AuthApiException("Please sign in again to continue contact verification.")
        requireSuccessful(
            service.startLegacyContactVerification(
                LegacyContactStartRequest(
                    credentials.email,
                    credentials.password,
                    credentials.phoneNumber
                )
            )
        ) { it.success }
    }

    fun cancelLegacyContactVerification() {
        pendingLegacyContact = null
    }

    suspend fun verifyLegacyContact(
        channel: String,
        code: String
    ): AuthResponse = withContext(Dispatchers.IO) {
        val credentials = pendingLegacyContact
            ?: throw AuthApiException("Please sign in again to continue contact verification.")
        requireSuccessful(
            service.verifyLegacyContact(
                LegacyContactVerifyRequest(credentials.email, credentials.password, channel, code)
            )
        ) { it.success }.also {
            if (it.account_ready == true) pendingLegacyContact = null
        }
    }

    suspend fun startContactChange(
        contactType: String,
        newValue: String,
        password: String,
        totpCode: String? = null
    ): AuthResponse = withContext(Dispatchers.IO) {
        requireSuccessful(
            service.startContactChange(
                ContactChangeRequest(contactType, newValue, password, totpCode)
            )
        ) { it.success }
    }

    suspend fun resendContactChange(contactChangeId: String): AuthResponse =
        withContext(Dispatchers.IO) {
            requireSuccessful(
                service.resendContactChange(ContactChangeResendRequest(contactChangeId))
            ) { it.success }
        }

    suspend fun verifyContactChange(
        contactChangeId: String,
        code: String
    ): AuthResponse = withContext(Dispatchers.IO) {
        requireSuccessful(
            service.verifyContactChange(ContactChangeVerifyRequest(contactChangeId, code))
        ) { it.success }
    }

    suspend fun login(email: String, password: String, channel: String? = null): AuthResponse =
        withContext(Dispatchers.IO) {
            requireSuccessful(service.login(LoginRequest(email, password, channel))) {
                it.success
            }
        }

    suspend fun verifyLoginMfa(challengeId: String, code: String): AuthUser =
        withContext(Dispatchers.IO) {
            val result = requireSuccessful(
                service.verifyLoginMfa(MfaVerifyRequest(challengeId, code))
            ) { it.success }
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
        val result = requireSuccessful(response) { it.success }
        result.user
            ?: throw AuthApiException("The current-user response did not include user information.")
    }

    fun hasStoredToken(): Boolean = tokenStore.hasToken()

    suspend fun requestPasswordReset(email: String): MessageResponse = withContext(Dispatchers.IO) {
        requireSuccessful(service.requestPasswordReset(EmailRequest(email))) { it.success }
    }

    suspend fun completePasswordReset(
        email: String,
        code: String,
        newPassword: String
    ): MessageResponse = withContext(Dispatchers.IO) {
        requireSuccessful(
            service.completePasswordReset(PasswordResetRequest(email, code, newPassword))
        ) { it.success }
    }

    suspend fun securityOverview(): SecurityOverview = withContext(Dispatchers.IO) {
        requireSuccessful(service.securityOverview()) { it.success }
    }

    suspend fun securityEvents(): SecurityEventsResponse = withContext(Dispatchers.IO) {
        requireSuccessful(service.securityEvents()) { it.success }
    }

    suspend fun passkeyAvailability(): PasskeyAvailabilityResponse =
        withContext(Dispatchers.IO) {
            requireSuccessful(service.passkeyAvailability()) { it.success }
        }

    suspend fun sessions(): SessionsResponse = withContext(Dispatchers.IO) {
        requireSuccessful(service.sessions()) { it.success }
    }

    suspend fun revokeSession(sessionId: String): MessageResponse = withContext(Dispatchers.IO) {
        requireSuccessful(service.revokeSession(sessionId)) { it.success }
    }

    suspend fun logoutAll(): Unit = withContext(Dispatchers.IO) {
        var requestError: Exception? = null
        try {
            requireSuccessful(service.logoutAll()) { it.success }
        } catch (error: Exception) {
            requestError = error
        }
        clearTokenAndReport(requestError)
    }

    suspend fun setupTotp(password: String): AuthResponse = withContext(Dispatchers.IO) {
        requireSuccessful(service.setupTotp(TotpSetupRequest(password))) { it.success }
    }

    suspend fun verifyTotpSetup(challengeId: String, code: String): MessageResponse =
        withContext(Dispatchers.IO) {
            requireSuccessful(service.verifyTotp(TotpVerifyRequest(challengeId, code))) {
                it.success
            }
        }

    suspend fun disableTotp(password: String, code: String): MessageResponse =
        withContext(Dispatchers.IO) {
            requireSuccessful(service.disableTotp(TotpDisableRequest(password, code))) {
                it.success
            }
        }

    suspend fun generateRecoveryCodes(
        password: String,
        totpCode: String? = null
    ): AuthResponse = withContext(Dispatchers.IO) {
        requireSuccessful(
            service.generateRecoveryCodes(PasswordConfirmationRequest(password, totpCode))
        ) { it.success }
    }

    suspend fun changePassword(
        currentPassword: String,
        newPassword: String,
        totpCode: String? = null
    ): MessageResponse = withContext(Dispatchers.IO) {
        requireSuccessful(
            service.changePassword(
                PasswordChangeRequest(currentPassword, newPassword, totpCode)
            )
        ) { it.success }
    }

    suspend fun passkeys(): PasskeysResponse = withContext(Dispatchers.IO) {
        requireSuccessful(service.passkeys()) { it.success }
    }

    suspend fun passkeyLoginOptions(): PasskeyOptionsResponse = withContext(Dispatchers.IO) {
        requireSuccessful(service.passkeyLoginOptions()) { it.success }
    }

    suspend fun completePasskeyLogin(
        challengeId: String,
        credential: Map<String, Any>
    ): AuthUser = withContext(Dispatchers.IO) {
        val result = requireSuccessful(
            service.completePasskeyLogin(
                PasskeyLoginCompleteRequest(challengeId, credential)
            )
        ) { it.success }
        val token = result.access_token
            ?.takeIf(String::isNotBlank)
            ?: throw AuthApiException("The passkey response did not include an access token.")
        val user = result.user
            ?: throw AuthApiException("The passkey response did not include user information.")
        tokenStore.write(token)
        user
    }

    suspend fun passkeyRegistrationOptions(password: String): PasskeyOptionsResponse =
        withContext(Dispatchers.IO) {
            requireSuccessful(
                service.passkeyRegistrationOptions(PasskeyRegistrationOptionsRequest(password))
            ) { it.success }
        }

    suspend fun completePasskeyRegistration(
        challengeId: String,
        credential: Map<String, Any>
    ): MessageResponse = withContext(Dispatchers.IO) {
        requireSuccessful(
            service.completePasskeyRegistration(
                PasskeyRegistrationCompleteRequest(challengeId, credential)
            )
        ) { it.success }
    }

    suspend fun revokePasskey(credentialId: String): MessageResponse =
        withContext(Dispatchers.IO) {
            requireSuccessful(service.revokePasskey(credentialId)) { it.success }
        }

    suspend fun logout(): Unit = withContext(Dispatchers.IO) {
        var requestError: Exception? = null
        try {
            requireSuccessful(service.logout()) { it.success }
        } catch (error: Exception) {
            requestError = error
        }
        clearTokenAndReport(requestError)
    }

    private fun clearTokenAndReport(requestError: Exception?) {
        try {
            tokenStore.clear()
        } catch (clearError: IOException) {
            if (requestError != null) clearError.addSuppressed(requestError)
            throw AuthTokenStorageException(clearError)
        }
        requestError?.let { throw it }
    }

    private fun <T> requireSuccessful(
        response: Response<T>,
        success: (T) -> Boolean
    ): T {
        val body = response.body()
        if (!response.isSuccessful || body == null || !success(body)) {
            val responseBody = response.errorBody()?.string()
                ?.takeIf(String::isNotBlank)
                ?: body?.let { Gson().toJson(it) }
                ?.takeIf(String::isNotBlank)
            val error = responseBody?.let(::parseApiError)
            val message = error?.first
                ?: "Authentication request failed (HTTP ${response.code()})."
            throw AuthApiException(
                message,
                response.code(),
                error?.second,
                error?.third
            )
        }
        return body
    }

    private fun parseApiError(json: String): Triple<String?, String?, String?>? =
        try {
            val body = JsonParser.parseString(json).asJsonObject
            val message = body.get("message")
                ?.takeIf { it.isJsonPrimitive }
                ?.asString
                ?.takeIf(String::isNotBlank)
            val code = body.get("code")
                ?.takeIf { it.isJsonPrimitive }
                ?.asString
                ?.takeIf(String::isNotBlank)
            val registrationId = body.get("registration_id")
                ?.takeIf { it.isJsonPrimitive }
                ?.asString
                ?.takeIf(String::isNotBlank)
            Triple(message, code, registrationId)
        } catch (_: JsonParseException) {
            null
        } catch (_: IllegalStateException) {
            null
        }

    private fun createService(store: SecureTokenStore): AuthApiService {
        val deviceName = listOf(Build.MANUFACTURER, Build.MODEL)
            .filter(String::isNotBlank)
            .distinct()
            .joinToString(" ")
            .filterNot { it.isISOControl() }
            .take(100)
            .ifBlank { "Android device" }
        val authInterceptor = Interceptor { chain ->
            val request = chain.request()
            val token = store.read()
            val requestBuilder = request.newBuilder()
                .header("X-Device-Name", deviceName)
            if (token != null) {
                requestBuilder.header("Authorization", "Bearer $token")
            }
            chain.proceed(requestBuilder.build())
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
            .addConverterFactory(GsonConverterFactory.create(Gson()))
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
    val statusCode: Int? = null,
    val errorCode: String? = null,
    val registrationId: String? = null
) : Exception(message)

internal class AuthTokenStorageException(cause: Throwable) :
    Exception("Could not clear the local authentication token.", cause)

private data class LegacyContactCredentials(
    val email: String,
    val password: String,
    val phoneNumber: String
)
