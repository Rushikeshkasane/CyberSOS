package com.example.cybersos

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.launch
import java.util.Locale

class AuthChallengeActivity : AppCompatActivity() {
    private lateinit var tilCode: TextInputLayout
    private lateinit var etCode: TextInputEditText
    private lateinit var tvTitle: TextView
    private lateinit var tvMessage: TextView
    private lateinit var tvRegistrationProgress: TextView
    private lateinit var layoutRegistrationProgress: View
    private lateinit var viewEmailVerificationProgress: View
    private lateinit var viewPhoneVerificationProgress: View
    private lateinit var tvTiming: TextView
    private lateinit var tvError: TextView
    private lateinit var btnVerify: Button
    private lateinit var btnResend: Button
    private lateinit var progress: ProgressBar
    private lateinit var repository: AuthRepository

    private var mode: String = MODE_MFA
    private var channel: String = CHANNEL_EMAIL
    private var registrationId: String? = null
    private var challengeId: String? = null
    private var loading = false
    private val expiryDeadlines = mutableMapOf<String, Long>()
    private val resendDeadlines = mutableMapOf<String, Long>()
    private val countdownHandler = Handler(Looper.getMainLooper())
    private val countdownTick = object : Runnable {
        override fun run() {
            updateCountdown()
            countdownHandler.postDelayed(this, COUNTDOWN_TICK_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_auth_challenge)
        repository = AuthRepository.getInstance(applicationContext)
        tilCode = findViewById(R.id.tilChallengeCode)
        etCode = findViewById(R.id.etChallengeCode)
        tvTitle = findViewById(R.id.tvChallengeTitle)
        tvMessage = findViewById(R.id.tvChallengeMessage)
        tvRegistrationProgress = findViewById(R.id.tvRegistrationProgress)
        layoutRegistrationProgress = findViewById(R.id.layoutRegistrationProgress)
        viewEmailVerificationProgress = findViewById(R.id.viewEmailVerificationProgress)
        viewPhoneVerificationProgress = findViewById(R.id.viewPhoneVerificationProgress)
        tvTiming = findViewById(R.id.tvChallengeTiming)
        tvError = findViewById(R.id.tvChallengeError)
        btnVerify = findViewById(R.id.btnVerifyChallenge)
        btnResend = findViewById(R.id.btnResendChallenge)
        progress = findViewById(R.id.progressChallenge)

        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_MFA
        channel = intent.getStringExtra(EXTRA_CHANNEL) ?: CHANNEL_EMAIL
        registrationId = intent.getStringExtra(EXTRA_REGISTRATION_ID)
        challengeId = intent.getStringExtra(EXTRA_CHALLENGE_ID)
        val now = SystemClock.elapsedRealtime()
        val expiresAt = now + intent.getIntExtra(EXTRA_EXPIRES_IN, DEFAULT_EXPIRES_IN)
            .coerceAtLeast(0) * 1000L
        val resendAt = now + intent.getIntExtra(EXTRA_RESEND_AFTER, DEFAULT_RESEND_AFTER)
            .coerceAtLeast(0) * 1000L
        expiryDeadlines[channel] = expiresAt
        resendDeadlines[channel] = resendAt
        if (mode == MODE_REGISTRATION || mode == MODE_LEGACY) {
            listOf(CHANNEL_EMAIL, CHANNEL_SMS).forEach {
                expiryDeadlines.putIfAbsent(it, expiresAt)
                resendDeadlines.putIfAbsent(it, resendAt)
            }
        }
        if (mode == MODE_REGISTRATION && registrationId.isNullOrBlank()) {
            finish()
            return
        }
        if (mode == MODE_MFA && challengeId.isNullOrBlank()) {
            finish()
            return
        }

        renderChallenge()
        intent.getStringExtra(EXTRA_INITIAL_MESSAGE)
            ?.takeIf(String::isNotBlank)
            ?.let(::showError)
        countdownHandler.post(countdownTick)
        btnVerify.setOnClickListener { verifyCode() }
        btnResend.setOnClickListener { resendCode() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (mode == MODE_LEGACY) repository.cancelLegacyContactVerification()
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })
    }

    private fun renderChallenge() {
        val isRegistration = mode == MODE_REGISTRATION
        tvRegistrationProgress.visibility = if (isRegistration) View.VISIBLE else View.GONE
        layoutRegistrationProgress.visibility = if (isRegistration) View.VISIBLE else View.GONE
        viewEmailVerificationProgress.setBackgroundColor(getColor(R.color.accent_cyan))
        viewPhoneVerificationProgress.setBackgroundColor(
            getColor(
                if (isRegistration && channel == CHANNEL_SMS) {
                    R.color.accent_cyan
                } else {
                    R.color.card_border
                }
            )
        )
        tvTitle.text = when (mode) {
            MODE_MFA -> getString(R.string.auth_mfa_challenge_title)
            MODE_REGISTRATION -> getString(
                if (channel == CHANNEL_SMS) R.string.auth_verify_phone_title
                else R.string.auth_verify_email_title
            )
            MODE_LEGACY -> getString(R.string.auth_challenge_title)
            else -> getString(R.string.auth_challenge_title)
        }
        tvMessage.text = if (mode == MODE_REGISTRATION) {
            getString(
                if (channel == CHANNEL_SMS) {
                    R.string.auth_registration_phone_prompt
                } else {
                    R.string.auth_registration_email_prompt
                }
            )
        } else {
            when (channel) {
                CHANNEL_SMS -> getString(R.string.auth_challenge_sms_prompt)
                CHANNEL_TOTP -> getString(R.string.auth_challenge_totp_prompt)
                CHANNEL_RECOVERY -> getString(R.string.auth_challenge_recovery_prompt)
                else -> getString(R.string.auth_challenge_email_prompt)
            }
        }
        val isSixDigitOtp = AuthCodeValidation.requiresSixDigits(channel)
        tilCode.hint = getString(
            if (isSixDigitOtp) {
                R.string.auth_challenge_otp_hint
            } else {
                R.string.auth_challenge_code_hint
            }
        )
        etCode.inputType = if (isSixDigitOtp) {
            InputType.TYPE_CLASS_NUMBER
        } else {
            InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        etCode.filters = arrayOf(InputFilter.LengthFilter(if (isSixDigitOtp) 6 else 19))
        btnVerify.setText(
            when {
                mode == MODE_REGISTRATION && channel == CHANNEL_SMS ->
                    R.string.auth_challenge_verify_phone
                mode == MODE_REGISTRATION ->
                    R.string.auth_challenge_verify_email
                mode == MODE_MFA ->
                    R.string.auth_challenge_verify_login
                else -> R.string.auth_challenge_verify
            }
        )
        btnResend.visibility = if (mode == MODE_MFA) View.GONE else View.VISIBLE
        etCode.setText("")
        tilCode.error = null
        tvError.visibility = View.GONE
        updateCountdown()
    }

    private fun verifyCode() {
        val code = etCode.text?.toString()?.trim().orEmpty()
        if (!AuthCodeValidation.isValid(channel, code)) {
            tilCode.error = getString(
                if (AuthCodeValidation.requiresSixDigits(channel)) {
                    R.string.auth_challenge_invalid_otp
                } else {
                    R.string.auth_challenge_invalid_code
                }
            )
            return
        }
        tilCode.error = null
        setLoading(true)
        lifecycleScope.launch {
            try {
                when (mode) {
                    MODE_REGISTRATION -> verifyRegistration(code)
                    MODE_LEGACY -> verifyLegacyContact(code)
                    else -> verifyLogin(code)
                }
            } catch (error: AuthApiException) {
                showError(error.message ?: getString(R.string.msg_auth_request_failed))
            } catch (error: Exception) {
                showError(getString(R.string.msg_auth_network_error))
            } finally {
                setLoading(false)
            }
        }
    }

    private suspend fun verifyRegistration(code: String) {
        val result = repository.verifyRegistration(
            registrationId ?: return,
            channel,
            code
        )
        if (result.registered == true) {
            Toast.makeText(
                this,
                R.string.auth_challenge_registration_complete,
                Toast.LENGTH_LONG
            ).show()
            openLogin()
            return
        }
        channel = if (result.email_verified != true) CHANNEL_EMAIL else CHANNEL_SMS
        renderChallenge()
    }

    private suspend fun verifyLegacyContact(code: String) {
        val result = repository.verifyLegacyContact(channel, code)
        if (result.account_ready == true) {
            Toast.makeText(
                this,
                R.string.auth_challenge_legacy_complete,
                Toast.LENGTH_LONG
            ).show()
            openLogin()
            return
        }
        channel = if (result.email_verified != true) CHANNEL_EMAIL else CHANNEL_SMS
        renderChallenge()
    }

    private suspend fun verifyLogin(code: String) {
        repository.verifyLoginMfa(challengeId ?: return, code)
        openDashboard()
    }

    private fun resendCode() {
        if (mode == MODE_MFA) return
        setLoading(true)
        lifecycleScope.launch {
            try {
                val response = if (mode == MODE_REGISTRATION) {
                    repository.resendRegistrationCode(registrationId ?: return@launch, channel)
                } else {
                    repository.resendLegacyContact()
                }
                setChallengeTiming(response, mode == MODE_LEGACY)
                showError(getString(R.string.auth_challenge_code_resent))
            } catch (error: AuthApiException) {
                showError(error.message ?: getString(R.string.msg_auth_request_failed))
            } catch (error: Exception) {
                showError(getString(R.string.msg_auth_network_error))
            } finally {
                setLoading(false)
            }
        }
    }

    private fun showError(message: String?) {
        tvError.text = message ?: getString(R.string.msg_auth_request_failed)
        tvError.visibility = View.VISIBLE
    }

    private fun setLoading(loading: Boolean) {
        this.loading = loading
        btnVerify.isEnabled = !loading
        etCode.isEnabled = !loading
        progress.visibility = if (loading) View.VISIBLE else View.GONE
        updateCountdown()
    }

    private fun setChallengeTiming(response: AuthResponse, updateBothChannels: Boolean) {
        val now = SystemClock.elapsedRealtime()
        val expiresAt = now + (response.expires_in ?: DEFAULT_EXPIRES_IN).coerceAtLeast(0) * 1000L
        val resendAt = now + (response.resend_after ?: DEFAULT_RESEND_AFTER).coerceAtLeast(0) * 1000L
        expiryDeadlines[channel] = expiresAt
        resendDeadlines[channel] = resendAt
        if (updateBothChannels) {
            val otherChannel = if (channel == CHANNEL_EMAIL) CHANNEL_SMS else CHANNEL_EMAIL
            expiryDeadlines[otherChannel] = expiresAt
            resendDeadlines[otherChannel] = resendAt
        }
        updateCountdown()
    }

    private fun updateCountdown() {
        val now = SystemClock.elapsedRealtime()
        val expiresAt = expiryDeadlines[channel] ?: now
        val resendAt = resendDeadlines[channel] ?: now
        val secondsRemaining = ((expiresAt - now).coerceAtLeast(0) + 999) / 1000
        val resendSeconds = ((resendAt - now).coerceAtLeast(0) + 999) / 1000
        if (secondsRemaining == 0L) {
            tvTiming.text = getString(
                if (mode == MODE_MFA) R.string.auth_mfa_challenge_expired
                else R.string.auth_challenge_expired
            )
        } else if (mode == MODE_MFA) {
            tvTiming.text = getString(
                R.string.auth_mfa_challenge_timing,
                formatCountdown(secondsRemaining)
            )
        } else {
            tvTiming.text = getString(
                R.string.auth_challenge_timing,
                formatCountdown(secondsRemaining),
                formatCountdown(resendSeconds)
            )
        }
        btnVerify.isEnabled = !loading && secondsRemaining > 0
        btnResend.isEnabled = !loading && mode != MODE_MFA &&
            resendSeconds == 0L
    }

    private fun formatCountdown(seconds: Long): String =
        String.format(
            Locale.ROOT,
            "%02d:%02d",
            seconds / 60,
            seconds % 60
        )

    override fun onDestroy() {
        countdownHandler.removeCallbacks(countdownTick)
        super.onDestroy()
    }

    private fun openDashboard() {
        startActivity(Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
        finish()
    }

    private fun openLogin() {
        startActivity(Intent(this, LoginActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
        finish()
    }

    companion object {
        const val EXTRA_MODE = "auth_challenge_mode"
        const val EXTRA_CHANNEL = "auth_challenge_channel"
        const val EXTRA_REGISTRATION_ID = "auth_registration_id"
        const val EXTRA_CHALLENGE_ID = "auth_challenge_id"
        const val EXTRA_EXPIRES_IN = "auth_challenge_expires_in"
        const val EXTRA_RESEND_AFTER = "auth_challenge_resend_after"
        const val EXTRA_INITIAL_MESSAGE = "auth_challenge_initial_message"
        const val DEFAULT_EXPIRES_IN = 300
        const val DEFAULT_RESEND_AFTER = 60
        const val MODE_REGISTRATION = "registration"
        const val MODE_MFA = "mfa"
        const val MODE_LEGACY = "legacy"
        const val CHANNEL_EMAIL = "email"
        const val CHANNEL_SMS = "sms"
        const val CHANNEL_TOTP = "totp"
        const val CHANNEL_RECOVERY = "recovery"
        private const val COUNTDOWN_TICK_MS = 1000L
    }
}
