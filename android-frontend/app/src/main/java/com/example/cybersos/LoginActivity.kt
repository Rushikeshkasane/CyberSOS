package com.example.cybersos

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.util.Patterns
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.gson.JsonParseException
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.gson.Gson
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Entry screen for CyberSOS 360 authentication flow.
 */
class LoginActivity : AppCompatActivity() {

    private lateinit var tilEmail: TextInputLayout
    private lateinit var etEmail: TextInputEditText
    private lateinit var tilPassword: TextInputLayout
    private lateinit var etPassword: TextInputEditText
    private lateinit var tvForgotPassword: TextView
    private lateinit var tvLoginError: TextView
    private lateinit var btnBypassToAnalyzer: Button
    private lateinit var btnPerformLogin: Button
    private lateinit var btnGoToRegister: Button
    private lateinit var progressLogin: ProgressBar
    private lateinit var tvRegisterLink: TextView
    private lateinit var tvMfaMethod: TextView
    private lateinit var btnPasskeyLogin: Button
    private lateinit var tvPasskeyAvailability: TextView
    private lateinit var authRepository: AuthRepository
    private var selectedMfaChannel: String? = null
    private var passkeyAvailable = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)
        authRepository = AuthRepository.getInstance(applicationContext)

        tilEmail = findViewById(R.id.tilLoginEmail)
        etEmail = findViewById(R.id.etLoginEmail)
        tilPassword = findViewById(R.id.tilLoginPassword)
        etPassword = findViewById(R.id.etLoginPassword)
        tvForgotPassword = findViewById(R.id.tvForgotPassword)
        tvLoginError = findViewById(R.id.tvLoginError)
        btnBypassToAnalyzer = findViewById(R.id.btnBypassToAnalyzer)
        btnPerformLogin = findViewById(R.id.btnPerformLogin)
        btnGoToRegister = findViewById(R.id.btnGoToRegister)
        progressLogin = findViewById(R.id.progressLogin)
        tvRegisterLink = findViewById(R.id.tvRegisterLink)
        tvMfaMethod = findViewById(R.id.tvMfaMethod)
        btnPasskeyLogin = findViewById(R.id.btnPasskeyLogin)
        tvPasskeyAvailability = findViewById(R.id.tvPasskeyAvailability)

        tvMfaMethod.setOnClickListener { chooseMfaMethod() }
        btnPasskeyLogin.isEnabled = false
        btnPasskeyLogin.setOnClickListener { performPasskeyLogin() }
        lifecycleScope.launch {
            try {
                passkeyAvailable = authRepository.passkeyAvailability().available
                btnPasskeyLogin.isEnabled = passkeyAvailable
                tvPasskeyAvailability.setText(
                    if (passkeyAvailable) R.string.auth_passkey_available
                    else R.string.auth_passkey_unavailable
                )
            } catch (error: Exception) {
                Log.w(TAG, "Passkey sign-in availability could not be checked.", error)
                tvPasskeyAvailability.setText(R.string.auth_passkey_check_failed)
            }
        }

        tvForgotPassword.setOnClickListener {
            requestPasswordReset()
        }

        val openRegisterAction = View.OnClickListener {
            startActivity(Intent(this, RegisterActivity::class.java))
        }

        btnGoToRegister.setOnClickListener(openRegisterAction)
        tvRegisterLink.setOnClickListener(openRegisterAction)

        btnBypassToAnalyzer.setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }

        btnPerformLogin.setOnClickListener {
            val email = etEmail.text.toString().trim()
            val password = etPassword.text.toString()

            var isValid = true

            if (email.isEmpty()) {
                tilEmail.error = getString(R.string.error_invalid_email)
                isValid = false
            } else if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                tilEmail.error = getString(R.string.error_invalid_email)
                isValid = false
            } else {
                tilEmail.error = null
            }

            if (password.isEmpty()) {
                tilPassword.error = getString(R.string.error_empty_input)
                isValid = false
            } else {
                tilPassword.error = null
            }

            if (!isValid) return@setOnClickListener

            setLoadingState(true)
            tvLoginError.visibility = View.GONE

            performLoginRequest(email, password)
        }

        restoreStoredSession()
    }

    private fun performLoginRequest(email: String, password: String) {
        lifecycleScope.launch {
            try {
                val response = authRepository.login(email, password, selectedMfaChannel)
                val challengeId = response.challenge_id
                    ?.takeIf(String::isNotBlank)
                    ?: throw AuthApiException(
                        "The sign-in response did not include a verification challenge."
                    )
                startActivity(Intent(this@LoginActivity, AuthChallengeActivity::class.java).apply {
                    putExtra(AuthChallengeActivity.EXTRA_MODE, AuthChallengeActivity.MODE_MFA)
                    putExtra(AuthChallengeActivity.EXTRA_CHANNEL, response.channel)
                    putExtra(AuthChallengeActivity.EXTRA_CHALLENGE_ID, challengeId)
                    putExtra(
                        AuthChallengeActivity.EXTRA_EXPIRES_IN,
                        response.expires_in ?: AuthChallengeActivity.DEFAULT_EXPIRES_IN
                    )
                    putExtra(
                        AuthChallengeActivity.EXTRA_RESEND_AFTER,
                        response.resend_after ?: AuthChallengeActivity.DEFAULT_RESEND_AFTER
                    )
                })
                finish()
            } catch (error: AuthApiException) {
                if (error.errorCode == "contact_verification_required") {
                    requestLegacyContactVerification(email, password)
                } else {
                    showLoginError(
                        authFailureMessage(
                            BackendApi.endpoint("api/auth/login"),
                            error
                        )
                    )
                }
            } catch (error: JsonParseException) {
                Log.e(TAG, "Login returned an invalid response", error)
                showLoginError("The backend returned an invalid response.")
            } catch (error: IOException) {
                Log.e(TAG, "Login request could not reach the backend", error)
                showLoginError(
                    backendFailureMessage(
                        BackendApi.endpoint("api/auth/login"),
                        error
                    )
                )
            } catch (error: Exception) {
                Log.e(TAG, "Login request failed", error)
                showLoginError(getString(R.string.msg_auth_network_error))
            } finally {
                setLoadingState(false)
            }
        }
    }

    private fun restoreStoredSession() {
        if (!authRepository.hasStoredToken()) return

        setLoadingState(true)
        tvLoginError.visibility = View.GONE
        lifecycleScope.launch {
            try {
                if (authRepository.currentUser() != null) {
                    openDashboard()
                }
            } catch (error: AuthApiException) {
                showLoginError(
                    error.message ?: getString(R.string.msg_session_verification_failed)
                )
            } catch (error: Exception) {
                Log.e(TAG, "Saved session verification failed", error)
                showLoginError(getString(R.string.msg_session_verification_failed))
            } finally {
                setLoadingState(false)
            }
        }
    }

    private fun openDashboard() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private fun chooseMfaMethod() {
        val labels = arrayOf(
            getString(R.string.auth_mfa_automatic),
            getString(R.string.auth_mfa_email),
            getString(R.string.auth_mfa_sms),
            getString(R.string.auth_mfa_totp),
            getString(R.string.auth_mfa_recovery)
        )
        val channels = arrayOf(null, "email", "sms", "totp", "recovery")
        val selected = channels.indexOf(selectedMfaChannel)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.auth_mfa_method_title)
            .setSingleChoiceItems(labels, selected) { dialog, index ->
                selectedMfaChannel = channels[index]
                tvMfaMethod.text = if (selectedMfaChannel == null) {
                    getString(R.string.auth_mfa_method_default)
                } else {
                    getString(R.string.auth_mfa_method_selected, labels[index])
                }
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun performPasskeyLogin() {
        setLoadingState(true)
        tvLoginError.visibility = View.GONE
        lifecycleScope.launch {
            try {
                val options = authRepository.passkeyLoginOptions()
                val challengeId = options.challenge_id
                    ?.takeIf(String::isNotBlank)
                    ?: throw AuthApiException("The passkey response did not include a challenge.")
                val publicKey = options.public_key
                    ?: throw AuthApiException("The passkey response did not include request options.")
                val credential = AndroidPasskeyClient(applicationContext).authenticate(
                    this@LoginActivity,
                    Gson().toJson(publicKey)
                )
                authRepository.completePasskeyLogin(challengeId, credential)
                openDashboard()
            } catch (error: AuthApiException) {
                showLoginError(error.message ?: getString(R.string.msg_auth_request_failed))
            } catch (error: Exception) {
                Log.e(TAG, "Passkey sign-in failed", error)
                showLoginError(
                    error.message?.takeIf(String::isNotBlank)
                        ?: getString(R.string.msg_auth_network_error)
                )
            } finally {
                setLoadingState(false)
            }
        }
    }

    private fun requestLegacyContactVerification(email: String, password: String) {
        val phoneInput = EditText(this).apply {
            hint = getString(R.string.auth_phone_with_country_code)
            inputType = android.text.InputType.TYPE_CLASS_PHONE
            setText("+91")
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.auth_contact_verification_title)
            .setMessage(R.string.auth_contact_verification_message)
            .setView(phoneInput)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.btn_continue, null)
            .create()
            .also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val phone = normalizePhone(phoneInput.text.toString())
                        if (phone == null) {
                            phoneInput.error = getString(R.string.error_invalid_mobile)
                            return@setOnClickListener
                        }
                        dialog.dismiss()
                        setLoadingState(true)
                        lifecycleScope.launch {
                            try {
                                val response = authRepository.startLegacyContactVerification(
                                    email,
                                    password,
                                    phone
                                )
                                val channel = if (response.email_verified != true) {
                                    AuthChallengeActivity.CHANNEL_EMAIL
                                } else {
                                    AuthChallengeActivity.CHANNEL_SMS
                                }
                                startActivity(
                                    Intent(
                                        this@LoginActivity,
                                        AuthChallengeActivity::class.java
                                    ).apply {
                                        putExtra(
                                            AuthChallengeActivity.EXTRA_MODE,
                                            AuthChallengeActivity.MODE_LEGACY
                                        )
                                        putExtra(AuthChallengeActivity.EXTRA_CHANNEL, channel)
                                        putExtra(
                                            AuthChallengeActivity.EXTRA_EXPIRES_IN,
                                            response.expires_in
                                                ?: AuthChallengeActivity.DEFAULT_EXPIRES_IN
                                        )
                                        putExtra(
                                            AuthChallengeActivity.EXTRA_RESEND_AFTER,
                                            response.resend_after
                                                ?: AuthChallengeActivity.DEFAULT_RESEND_AFTER
                                        )
                                    }
                                )
                                finish()
                            } catch (error: AuthApiException) {
                                showLoginError(
                                    error.message ?: getString(R.string.msg_auth_request_failed)
                                )
                            } catch (error: Exception) {
                                Log.e(TAG, "Legacy contact verification could not start", error)
                                showLoginError(getString(R.string.msg_auth_network_error))
                            } finally {
                                setLoadingState(false)
                            }
                        }
                    }
                }
                dialog.show()
            }
    }

    private fun normalizePhone(value: String): String? {
        val trimmed = value.trim().replace(" ", "").replace("-", "")
        val normalized = if (trimmed.matches(Regex("\\d{10}"))) "+91$trimmed" else trimmed
        return normalized.takeIf { it.matches(Regex("\\+[1-9]\\d{7,14}")) }
    }

    private fun requestPasswordReset() {
        val email = etEmail.text?.toString()?.trim().orEmpty()
        if (email.isBlank() || !Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            tilEmail.error = getString(R.string.error_invalid_email)
            return
        }
        tilEmail.error = null
        lifecycleScope.launch {
            try {
                authRepository.requestPasswordReset(email)
                val fields = LinearLayout(this@LoginActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(48, 12, 48, 0)
                }
                val codeInput = EditText(this@LoginActivity).apply {
                    hint = getString(R.string.auth_reset_code_hint)
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER
                }
                val passwordInput = EditText(this@LoginActivity).apply {
                    hint = getString(R.string.auth_reset_password_hint)
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or
                        android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
                fields.addView(codeInput)
                fields.addView(passwordInput)
                MaterialAlertDialogBuilder(this@LoginActivity)
                    .setTitle(R.string.auth_reset_title)
                    .setMessage(R.string.auth_reset_sent_message)
                    .setView(fields)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.auth_reset_submit, null)
                    .create()
                    .also { dialog ->
                        dialog.setOnShowListener {
                            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                                .setOnClickListener {
                                    val code = codeInput.text.toString().trim()
                                    val newPassword = passwordInput.text.toString()
                                    val meetsPasswordContract = newPassword.length in 12..128 &&
                                        newPassword.contains(Regex("[A-Z]")) &&
                                        newPassword.contains(Regex("[a-z]")) &&
                                        newPassword.contains(Regex("[0-9]")) &&
                                        newPassword.contains(Regex("[^A-Za-z0-9]"))
                                    if (code.length != 6 || !meetsPasswordContract) {
                                        Toast.makeText(
                                            this@LoginActivity,
                                            R.string.auth_reset_invalid_input,
                                            Toast.LENGTH_LONG
                                        ).show()
                                        return@setOnClickListener
                                    }
                                    dialog.dismiss()
                                    lifecycleScope.launch {
                                        try {
                                            val result = authRepository.completePasswordReset(
                                                email,
                                                code,
                                                newPassword
                                            )
                                            Toast.makeText(
                                                this@LoginActivity,
                                                result.message,
                                                Toast.LENGTH_LONG
                                            ).show()
                                        } catch (error: AuthApiException) {
                                            showLoginError(
                                                error.message
                                                    ?: getString(R.string.msg_auth_request_failed)
                                            )
                                        } catch (error: Exception) {
                                            showLoginError(getString(R.string.msg_auth_network_error))
                                        }
                                    }
                                }
                        }
                        dialog.show()
                    }
            } catch (error: AuthApiException) {
                showLoginError(error.message ?: getString(R.string.msg_auth_request_failed))
            } catch (error: Exception) {
                Log.e(TAG, "Password reset request failed", error)
                showLoginError(getString(R.string.msg_auth_network_error))
            }
        }
    }

    private fun showLoginError(message: String) {
        tvLoginError.text = message
        tvLoginError.visibility = View.VISIBLE
    }

    private fun setLoadingState(isLoading: Boolean) {
        btnPerformLogin.isEnabled = !isLoading
        btnPerformLogin.text = if (isLoading) "" else getString(R.string.btn_login)
        progressLogin.visibility = if (isLoading) View.VISIBLE else View.GONE
        btnBypassToAnalyzer.isEnabled = !isLoading
        btnGoToRegister.isEnabled = !isLoading
        etEmail.isEnabled = !isLoading
        etPassword.isEnabled = !isLoading
        tvRegisterLink.isEnabled = !isLoading
        tvMfaMethod.isEnabled = !isLoading
        btnPasskeyLogin.isEnabled = !isLoading && passkeyAvailable
    }

    private companion object {
        const val TAG = "CyberSOS-Login"
    }
}
