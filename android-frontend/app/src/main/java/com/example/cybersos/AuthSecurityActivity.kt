package com.example.cybersos

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.gson.Gson
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.launch

class AuthSecurityActivity : AppCompatActivity() {
    private lateinit var repository: AuthRepository
    private lateinit var tvSummary: TextView
    private lateinit var tvError: TextView
    private lateinit var progress: ProgressBar
    private var totpEnabled: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_auth_security)
        repository = AuthRepository.getInstance(applicationContext)
        tvSummary = findViewById(R.id.tvAuthSecuritySummary)
        tvError = findViewById(R.id.tvAuthSecurityError)
        progress = findViewById(R.id.progressAuthSecurity)

        findViewById<View>(R.id.btnAuthSecurityRefresh).setOnClickListener { loadOverview() }
        findViewById<View>(R.id.btnAuthTotpSetup).setOnClickListener {
            promptForPassword(R.string.auth_security_reauth_title) { password ->
                setupTotp(password)
            }
        }
        findViewById<View>(R.id.btnAuthTotpDisable).setOnClickListener {
            showInputPrompt(
                R.string.auth_security_totp_code_title,
                listOf(
                    getString(R.string.auth_security_password_hint),
                    getTotpPromptHint()
                ),
                listOf(passwordInputType(), InputType.TYPE_CLASS_NUMBER)
            ) { values ->
                performAction {
                    val result = repository.disableTotp(values[0], values[1])
                    showMessage(result.message)
                    refreshOverview()
                }
            }
        }
        findViewById<View>(R.id.btnAuthRecoveryCodes).setOnClickListener {
            showInputPrompt(
                R.string.auth_security_reauth_title,
                listOf(
                    getString(R.string.auth_security_password_hint),
                    getTotpPromptHint()
                ),
                listOf(passwordInputType(), InputType.TYPE_CLASS_NUMBER)
            ) { values ->
                performAction {
                    val response = repository.generateRecoveryCodes(
                        values[0],
                        values[1].takeIf(String::isNotBlank)
                    )
                    showRecoveryCodes(response.recovery_codes.orEmpty())
                    refreshOverview()
                }
            }
        }
        findViewById<View>(R.id.btnAuthPasskeys).setOnClickListener { managePasskeys() }
        findViewById<View>(R.id.btnAuthChangeEmail).setOnClickListener {
            promptContactChange("email")
        }
        findViewById<View>(R.id.btnAuthChangePhone).setOnClickListener {
            promptContactChange("phone")
        }
        findViewById<View>(R.id.btnAuthChangePassword).setOnClickListener {
            showInputPrompt(
                R.string.auth_security_change_password,
                listOf(
                    getString(R.string.auth_security_password_hint),
                    getString(R.string.auth_security_new_password_hint),
                    getTotpPromptHint()
                ),
                listOf(
                    passwordInputType(),
                    passwordInputType(),
                    InputType.TYPE_CLASS_NUMBER
                )
            ) { values ->
                performAction {
                    val result = repository.changePassword(
                        values[0],
                        values[1],
                        values[2].takeIf(String::isNotBlank)
                    )
                    showMessage(result.message)
                    refreshOverview()
                }
            }
        }
        findViewById<View>(R.id.btnAuthSessions).setOnClickListener { showSessions() }
        findViewById<View>(R.id.btnAuthEvents).setOnClickListener { showSecurityEvents() }
        findViewById<View>(R.id.btnAuthLogoutAll).setOnClickListener { confirmLogoutAll() }
        findViewById<View>(R.id.btnAuthSecurityBack).setOnClickListener { finish() }
        loadOverview()
    }

    private fun loadOverview() {
        performAction { refreshOverview() }
    }

    private suspend fun refreshOverview() {
        val overview = repository.securityOverview()
        totpEnabled = overview.totp_enabled
        val emailStatus = if (overview.email_verified) {
            getString(R.string.auth_security_email_verified)
        } else {
            getString(R.string.auth_security_email_unverified)
        }
        val phoneStatus = if (overview.phone_verified) {
            getString(R.string.auth_security_phone_verified)
        } else {
            getString(R.string.auth_security_phone_unverified)
        }
        val totpStatus = if (overview.totp_enabled) {
            getString(R.string.auth_security_totp_enabled)
        } else {
            getString(R.string.auth_security_totp_not_enabled)
        }
        tvSummary.text = getString(
            R.string.auth_security_overview_format,
            "${overview.email.orEmpty()} — $emailStatus",
            "${overview.phone.orEmpty()} — $phoneStatus",
            totpStatus,
            getString(R.string.auth_security_recovery_codes),
            overview.recovery_codes_remaining,
            overview.passkeys_count
        )
        findViewById<View>(R.id.btnAuthTotpSetup).isEnabled = !overview.totp_enabled
        findViewById<View>(R.id.btnAuthTotpDisable).isEnabled = overview.totp_enabled
        findViewById<View>(R.id.btnAuthPasskeys).visibility =
            if (overview.passkeys_available) View.VISIBLE else View.GONE
    }

    private fun setupTotp(password: String) {
        performAction {
            val response = repository.setupTotp(password)
            val challengeId = response.challenge_id
                ?.takeIf(String::isNotBlank)
                ?: throw AuthApiException("The authenticator setup response did not include a challenge.")
            val provisioningUri = response.provisioning_uri
                ?.takeIf(String::isNotBlank)
                ?: throw AuthApiException("The authenticator setup response did not include provisioning data.")
            showTotpVerification(challengeId, provisioningUri)
        }
    }

    private fun showTotpVerification(challengeId: String, provisioningUri: String) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val qrView = ImageView(this).apply {
            contentDescription = getString(R.string.auth_security_totp_title)
            adjustViewBounds = true
            setImageBitmap(createQrBitmap(provisioningUri))
        }
        val uriView = TextView(this).apply {
            text = "${getString(R.string.auth_security_totp_uri)}\n$provisioningUri"
            setTextColor(getColor(R.color.text_secondary))
            textSize = 12f
            setPadding(0, dp(12), 0, dp(12))
        }
        val codeInput = EditText(this).apply {
            hint = getString(R.string.auth_security_totp_code_hint)
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        content.addView(qrView)
        content.addView(uriView)
        content.addView(codeInput)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.auth_security_totp_title)
            .setView(content)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.auth_security_verify_totp, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val code = codeInput.text.toString().trim()
                if (!code.matches(Regex("\\d{6}"))) {
                    codeInput.error = getString(R.string.auth_challenge_invalid_code)
                    return@setOnClickListener
                }
                dialog.dismiss()
                performAction {
                    val result = repository.verifyTotpSetup(challengeId, code)
                    showMessage(result.message)
                    refreshOverview()
                }
            }
        }
        dialog.show()
    }

    private fun createQrBitmap(value: String): Bitmap {
        val matrix = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 512, 512)
        return Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.RGB_565).apply {
            for (x in 0 until matrix.width) {
                for (y in 0 until matrix.height) {
                    setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
                }
            }
        }
    }

    private fun managePasskeys() {
        performAction {
            val response = repository.passkeys()
            val labels = response.passkeys.map { "${it.name} — ${it.created_at}" }
            val items = listOf(getString(R.string.auth_security_passkey_add)) + labels
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.auth_security_passkeys)
                .setItems(items.toTypedArray()) { _, index ->
                    if (index == 0) {
                        promptForPassword(R.string.auth_security_reauth_title) { password ->
                            registerPasskey(password)
                        }
                    } else {
                        confirmRevokePasskey(response.passkeys[index - 1])
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            if (response.passkeys.isEmpty()) {
                Toast.makeText(this, R.string.auth_security_passkey_empty, Toast.LENGTH_SHORT)
                    .show()
            }
        }
    }

    private fun registerPasskey(password: String) {
        performAction {
            val options = repository.passkeyRegistrationOptions(password)
            val challengeId = options.challenge_id
                ?.takeIf(String::isNotBlank)
                ?: throw AuthApiException("The passkey response did not include a challenge.")
            val publicKey = options.public_key
                ?: throw AuthApiException("The passkey response did not include request options.")
            val credential = AndroidPasskeyClient(applicationContext).register(
                this,
                Gson().toJson(publicKey)
            )
            val result = repository.completePasskeyRegistration(challengeId, credential)
            showMessage(result.message)
            refreshOverview()
        }
    }

    private fun confirmRevokePasskey(passkey: PasskeyItem) {
        MaterialAlertDialogBuilder(this)
            .setTitle(passkey.name)
            .setMessage(passkey.created_at)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.auth_security_revoke_action) { _, _ ->
                performAction {
                    val result = repository.revokePasskey(passkey.id)
                    showMessage(result.message)
                    loadOverview()
                }
            }
            .show()
    }

    private fun showSessions() {
        performAction {
            val sessions = repository.sessions().sessions
            if (sessions.isEmpty()) {
                showMessage(getString(R.string.auth_security_session_empty))
                return@performAction
            }
            val labels = sessions.map { session ->
                val current = if (session.is_current) {
                    getString(R.string.auth_security_current_session)
                } else {
                    session.device_name
                }
                "$current\n${session.created_at}\n${session.last_seen_at}"
            }
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.auth_security_sessions)
                .setItems(labels.toTypedArray()) { _, index ->
                    confirmRevokeSession(sessions[index])
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun confirmRevokeSession(session: AuthSessionItem) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.auth_security_revoke_session)
            .setMessage(session.device_name)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.auth_security_revoke_action) { _, _ ->
                performAction {
                    if (session.is_current) {
                        try {
                            repository.logout()
                        } catch (error: AuthTokenStorageException) {
                            throw error
                        } catch (_: Exception) {
                            Toast.makeText(
                                this@AuthSecurityActivity,
                                R.string.auth_logout_server_error,
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        openLogin()
                    } else {
                        repository.revokeSession(session.session_id)
                        showSessions()
                    }
                }
            }
            .show()
    }

    private fun showSecurityEvents() {
        performAction {
            val events = repository.securityEvents().events
            if (events.isEmpty()) {
                showMessage(getString(R.string.auth_security_events_empty))
                return@performAction
            }
            val descriptions = events.map {
                listOfNotNull(it.event, it.details, it.created_at).joinToString("\n")
            }
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.auth_security_events)
                .setItems(descriptions.toTypedArray(), null)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }

    private fun promptContactChange(contactType: String) {
        val isEmail = contactType == "email"
        showInputPrompt(
            if (isEmail) R.string.auth_security_change_email else R.string.auth_security_change_phone,
            listOf(
                getString(
                    if (isEmail) R.string.auth_security_new_email_hint
                    else R.string.auth_security_new_phone_hint
                ),
                getString(R.string.auth_security_password_hint),
                getTotpPromptHint()
            ),
            listOf(
                if (isEmail) {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                } else {
                    InputType.TYPE_CLASS_PHONE
                },
                passwordInputType(),
                InputType.TYPE_CLASS_NUMBER
            )
        ) { values ->
            performAction {
                val response = repository.startContactChange(
                    contactType,
                    values[0].trim(),
                    values[1],
                    values[2].takeIf(String::isNotBlank)
                )
                val changeId = response.contact_change_id
                    ?.takeIf(String::isNotBlank)
                    ?: throw AuthApiException("The contact-change response did not include a verification request.")
                showContactChangeVerification(changeId, response.expires_in, response.resend_after)
            }
        }
    }

    private fun showContactChangeVerification(
        contactChangeId: String,
        expiresIn: Int?,
        resendAfter: Int?
    ) {
        var requestInFlight = false
        val codeInput = EditText(this).apply {
            hint = getString(R.string.auth_security_contact_code_hint)
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val timingView = TextView(this).apply {
            text = getString(
                R.string.auth_security_contact_code_timing,
                expiresIn ?: 300,
                resendAfter ?: 60
            )
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, dp(8), 0, 0)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(codeInput)
            addView(timingView)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.auth_security_contact_verify_title)
            .setView(content)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.auth_security_contact_resend, null)
            .setPositiveButton(R.string.auth_security_contact_verify, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val code = codeInput.text.toString().trim()
                if (!code.matches(Regex("[0-9]{6}"))) {
                    codeInput.error = getString(R.string.auth_challenge_invalid_code)
                    return@setOnClickListener
                }
                if (requestInFlight) return@setOnClickListener
                requestInFlight = true
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = false
                dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).isEnabled = false
                performAction {
                    try {
                        val result = repository.verifyContactChange(contactChangeId, code)
                        dialog.dismiss()
                        showMessage(result.message)
                        refreshOverview()
                    } finally {
                        requestInFlight = false
                        if (dialog.isShowing) {
                            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = true
                            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).isEnabled = true
                        }
                    }
                }
            }
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                if (requestInFlight) return@setOnClickListener
                requestInFlight = true
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = false
                dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).isEnabled = false
                performAction {
                    try {
                        val result = repository.resendContactChange(contactChangeId)
                        timingView.text = getString(
                            R.string.auth_security_contact_code_timing,
                            result.expires_in ?: 300,
                            result.resend_after ?: 60
                        )
                        codeInput.text?.clear()
                        showMessage(result.message)
                    } finally {
                        requestInFlight = false
                        if (dialog.isShowing) {
                            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = true
                            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).isEnabled = true
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun confirmLogoutAll() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.auth_security_logout_all)
            .setMessage(R.string.auth_security_logout_all_confirm)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.auth_logout) { _, _ ->
                setLoading(true)
                lifecycleScope.launch {
                    try {
                        repository.logoutAll()
                        Toast.makeText(
                            this@AuthSecurityActivity,
                            R.string.auth_security_logout_all_done,
                            Toast.LENGTH_SHORT
                        ).show()
                    } catch (error: AuthTokenStorageException) {
                        showError(getString(R.string.auth_logout_storage_error))
                        return@launch
                    } catch (error: Exception) {
                        Toast.makeText(
                            this@AuthSecurityActivity,
                            R.string.auth_logout_server_error,
                            Toast.LENGTH_LONG
                        ).show()
                    } finally {
                        setLoading(false)
                    }
                    openLogin()
                }
            }
            .show()
    }

    private fun promptForPassword(
        title: Int,
        action: suspend (String) -> Unit
    ) {
        showInputPrompt(
            title,
            listOf(getString(R.string.auth_security_password_hint)),
            listOf(passwordInputType())
        ) { values -> performAction { action(values[0]) } }
    }

    private fun showInputPrompt(
        title: Int,
        hints: List<String>,
        inputTypes: List<Int>,
        action: (List<String>) -> Unit
    ) {
        val fields = hints.mapIndexed { index, hint ->
            EditText(this).apply {
                this.hint = hint
                inputType = inputTypes[index]
            }
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            fields.forEach { addView(it) }
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(content)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val values = fields.map { it.text.toString() }
                if (values.firstOrNull().isNullOrBlank()) {
                    fields.first().error = getString(R.string.error_empty_input)
                    return@setOnClickListener
                }
                dialog.dismiss()
                action(values)
            }
        }
        dialog.show()
    }

    private fun showRecoveryCodes(codes: List<String>) {
        if (codes.isEmpty()) {
            throw AuthApiException("The recovery-code response did not include any codes.")
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.auth_security_recovery_title)
            .setMessage(
                "${getString(R.string.auth_security_recovery_once)}\n\n${codes.joinToString("\n")}"
            )
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun performAction(action: suspend () -> Unit) {
        setLoading(true)
        tvError.visibility = View.GONE
        lifecycleScope.launch {
            try {
                action()
            } catch (error: AuthApiException) {
                showError(error.message ?: getString(R.string.msg_auth_request_failed))
            } catch (error: Exception) {
                Log.e(TAG, "Account security operation failed", error)
                showError(getString(R.string.msg_auth_network_error))
            } finally {
                setLoading(false)
            }
        }
    }

    private fun showError(message: String) {
        tvError.text = message
        tvError.visibility = View.VISIBLE
    }

    private fun showMessage(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun setLoading(loading: Boolean) {
        progress.visibility = if (loading) View.VISIBLE else View.GONE
        listOf(
            R.id.btnAuthSecurityRefresh,
            R.id.btnAuthTotpSetup,
            R.id.btnAuthTotpDisable,
            R.id.btnAuthRecoveryCodes,
            R.id.btnAuthPasskeys,
            R.id.btnAuthChangeEmail,
            R.id.btnAuthChangePhone,
            R.id.btnAuthChangePassword,
            R.id.btnAuthSessions,
            R.id.btnAuthEvents,
            R.id.btnAuthLogoutAll,
            R.id.btnAuthSecurityBack
        ).forEach { id ->
            val enabledForCurrentState = when (id) {
                R.id.btnAuthTotpSetup -> !totpEnabled
                R.id.btnAuthTotpDisable -> totpEnabled
                else -> true
            }
            findViewById<View>(id).isEnabled = !loading && enabledForCurrentState
        }
    }

    private fun getTotpPromptHint(): String =
        getString(
            if (totpEnabled) R.string.auth_security_totp_code_hint
            else R.string.auth_security_totp_code_optional_hint
        )

    private fun passwordInputType(): Int =
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun openLogin() {
        startActivity(Intent(this, LoginActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
        finish()
    }

    private companion object {
        const val TAG = "AuthSecurity"
    }
}
