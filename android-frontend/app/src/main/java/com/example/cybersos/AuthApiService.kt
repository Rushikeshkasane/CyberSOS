package com.example.cybersos

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path

data class RegisterRequest(
    val name: String,
    val email: String,
    val phone_number: String,
    val password: String
)

data class LoginRequest(
    val email: String,
    val password: String,
    val channel: String? = null
)

data class AuthUser(
    val id: Int = 0,
    val name: String = "",
    val email: String = "",
    val created_at: String = ""
)

data class AuthResponse(
    val success: Boolean = false,
    val message: String = "",
    val code: String? = null,
    val access_token: String? = null,
    val user: AuthUser? = null,
    val registration_id: String? = null,
    val challenge_id: String? = null,
    val channel: String? = null,
    val registered: Boolean? = null,
    val email_verified: Boolean? = null,
    val phone_verified: Boolean? = null,
    val account_ready: Boolean? = null,
    val mfa_required: Boolean? = null,
    val expires_in: Int? = null,
    val resend_after: Int? = null,
    val session_id: String? = null,
    val provisioning_uri: String? = null,
    val recovery_codes: List<String>? = null,
    val contact_change_id: String? = null
)

data class RegistrationVerifyRequest(
    val registration_id: String,
    val channel: String,
    val code: String
)

data class RegistrationResendRequest(
    val registration_id: String,
    val channel: String
)

data class LegacyContactStartRequest(
    val email: String,
    val password: String,
    val phone_number: String
)

data class LegacyContactVerifyRequest(
    val email: String,
    val password: String,
    val channel: String,
    val code: String
)

data class ContactChangeRequest(
    val contact_type: String,
    val new_value: String,
    val password: String,
    val totp_code: String? = null
)
data class ContactChangeResendRequest(val contact_change_id: String)
data class ContactChangeVerifyRequest(val contact_change_id: String, val code: String)

data class MfaVerifyRequest(val challenge_id: String, val code: String)
data class EmailRequest(val email: String)
data class PasswordResetRequest(val email: String, val code: String, val new_password: String)
data class PasswordChangeRequest(
    val current_password: String,
    val new_password: String,
    val totp_code: String? = null
)
data class PasswordConfirmationRequest(
    val password: String,
    val totp_code: String? = null
)
data class TotpSetupRequest(val password: String)
data class TotpVerifyRequest(val challenge_id: String, val code: String)
data class TotpDisableRequest(val password: String, val code: String)
data class PasskeyRegistrationOptionsRequest(val password: String)
data class PasskeyRegistrationCompleteRequest(
    val challenge_id: String,
    val credential: Map<String, Any>
)
data class PasskeyLoginCompleteRequest(
    val challenge_id: String,
    val credential: Map<String, Any>
)

data class SecurityOverview(
    val success: Boolean = false,
    val message: String? = null,
    val email: String? = null,
    val email_verified: Boolean = false,
    val phone: String? = null,
    val phone_verified: Boolean = false,
    val totp_enabled: Boolean = false,
    val recovery_codes_remaining: Int = 0,
    val passkeys_count: Int = 0,
    val passkeys_available: Boolean = false
)

data class PasskeyAvailabilityResponse(
    val success: Boolean = false,
    val available: Boolean = false
)

data class SecurityEventsResponse(
    val success: Boolean = false,
    val events: List<SecurityEventItem> = emptyList()
)

data class SecurityEventItem(
    val event: String = "",
    val details: String? = null,
    val created_at: String = ""
)

data class SessionsResponse(
    val success: Boolean = false,
    val sessions: List<AuthSessionItem> = emptyList()
)

data class AuthSessionItem(
    val session_id: String = "",
    val device_name: String = "",
    val created_at: String = "",
    val last_seen_at: String = "",
    val is_current: Boolean = false
)

data class PasskeysResponse(
    val success: Boolean = false,
    val passkeys: List<PasskeyItem> = emptyList()
)

data class PasskeyItem(
    val id: String = "",
    val name: String = "",
    val created_at: String = ""
)

data class PasskeyOptionsResponse(
    val success: Boolean = false,
    val message: String? = null,
    val challenge_id: String? = null,
    val public_key: Map<String, Any>? = null
)

data class MessageResponse(
    val success: Boolean = false,
    val message: String = ""
)

interface AuthApiService {
    @POST("api/auth/register")
    suspend fun register(@Body request: RegisterRequest): Response<AuthResponse>

    @POST("api/auth/register/verify")
    suspend fun verifyRegistration(
        @Body request: RegistrationVerifyRequest
    ): Response<AuthResponse>

    @POST("api/auth/register/resend")
    suspend fun resendRegistrationCode(
        @Body request: RegistrationResendRequest
    ): Response<AuthResponse>

    @POST("api/auth/account/verify-contact/start")
    suspend fun startLegacyContactVerification(
        @Body request: LegacyContactStartRequest
    ): Response<AuthResponse>

    @POST("api/auth/account/verify-contact")
    suspend fun verifyLegacyContact(
        @Body request: LegacyContactVerifyRequest
    ): Response<AuthResponse>

    @POST("api/auth/account/contact-change")
    suspend fun startContactChange(
        @Body request: ContactChangeRequest
    ): Response<AuthResponse>

    @POST("api/auth/account/contact-change/resend")
    suspend fun resendContactChange(
        @Body request: ContactChangeResendRequest
    ): Response<AuthResponse>

    @POST("api/auth/account/contact-change/verify")
    suspend fun verifyContactChange(
        @Body request: ContactChangeVerifyRequest
    ): Response<AuthResponse>

    @POST("api/auth/login")
    suspend fun login(@Body request: LoginRequest): Response<AuthResponse>

    @POST("api/auth/login/mfa/verify")
    suspend fun verifyLoginMfa(@Body request: MfaVerifyRequest): Response<AuthResponse>

    @POST("api/auth/password/reset/request")
    suspend fun requestPasswordReset(@Body request: EmailRequest): Response<MessageResponse>

    @POST("api/auth/password/reset/complete")
    suspend fun completePasswordReset(@Body request: PasswordResetRequest): Response<MessageResponse>

    @POST("api/auth/password/change")
    suspend fun changePassword(@Body request: PasswordChangeRequest): Response<MessageResponse>

    @POST("api/auth/mfa/totp/setup")
    suspend fun setupTotp(@Body request: TotpSetupRequest): Response<AuthResponse>

    @POST("api/auth/mfa/totp/verify")
    suspend fun verifyTotp(@Body request: TotpVerifyRequest): Response<MessageResponse>

    @POST("api/auth/mfa/totp/disable")
    suspend fun disableTotp(@Body request: TotpDisableRequest): Response<MessageResponse>

    @POST("api/auth/recovery-codes")
    suspend fun generateRecoveryCodes(
        @Body request: PasswordConfirmationRequest
    ): Response<AuthResponse>

    @GET("api/auth/security")
    suspend fun securityOverview(): Response<SecurityOverview>

    @GET("api/auth/passkeys/availability")
    suspend fun passkeyAvailability(): Response<PasskeyAvailabilityResponse>

    @GET("api/auth/security/events")
    suspend fun securityEvents(): Response<SecurityEventsResponse>

    @GET("api/auth/sessions")
    suspend fun sessions(): Response<SessionsResponse>

    @DELETE("api/auth/sessions/{sessionId}")
    suspend fun revokeSession(@Path("sessionId") sessionId: String): Response<MessageResponse>

    @POST("api/auth/logout-all")
    suspend fun logoutAll(): Response<MessageResponse>

    @POST("api/auth/passkeys/register/options")
    suspend fun passkeyRegistrationOptions(
        @Body request: PasskeyRegistrationOptionsRequest
    ): Response<PasskeyOptionsResponse>

    @POST("api/auth/passkeys/register/complete")
    suspend fun completePasskeyRegistration(
        @Body request: PasskeyRegistrationCompleteRequest
    ): Response<MessageResponse>

    @POST("api/auth/passkeys/login/options")
    suspend fun passkeyLoginOptions(): Response<PasskeyOptionsResponse>

    @POST("api/auth/passkeys/login/complete")
    suspend fun completePasskeyLogin(
        @Body request: PasskeyLoginCompleteRequest
    ): Response<AuthResponse>

    @GET("api/auth/passkeys")
    suspend fun passkeys(): Response<PasskeysResponse>

    @DELETE("api/auth/passkeys/{credentialId}")
    suspend fun revokePasskey(
        @Path("credentialId") credentialId: String
    ): Response<MessageResponse>

    @GET("api/auth/me")
    suspend fun currentUser(): Response<AuthResponse>

    @POST("api/auth/logout")
    suspend fun logout(): Response<AuthResponse>
}
