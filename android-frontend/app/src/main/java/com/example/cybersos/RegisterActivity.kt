package com.example.cybersos

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.util.Patterns
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.gson.JsonParseException
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.launch
import java.io.IOException

/** Registration details/password entry before email and phone OTP verification. */
class RegisterActivity : AppCompatActivity() {

    // Step 1 Views
    private lateinit var layoutStep1: LinearLayout
    private lateinit var tilFullName: TextInputLayout
    private lateinit var etFullName: TextInputEditText
    private lateinit var tilEmail: TextInputLayout
    private lateinit var etEmail: TextInputEditText
    private lateinit var tilMobile: TextInputLayout
    private lateinit var etMobile: TextInputEditText
    private lateinit var tilLanguage: TextInputLayout
    private lateinit var actvLanguage: MaterialAutoCompleteTextView
    private lateinit var btnStep1Continue: Button
    private lateinit var tvLoginLinkStep1: TextView

    // Step 2 Views
    private lateinit var layoutStep2: LinearLayout
    private lateinit var tilPassword: TextInputLayout
    private lateinit var etPassword: TextInputEditText
    private lateinit var tilConfirmPassword: TextInputLayout
    private lateinit var etConfirmPassword: TextInputEditText
    private lateinit var tvReqMinChars: TextView
    private lateinit var tvReqUppercase: TextView
    private lateinit var tvReqLowercase: TextView
    private lateinit var tvReqNumber: TextView
    private lateinit var tvReqSpecial: TextView
    private lateinit var cbTerms: CheckBox
    private lateinit var tvRegisterError: TextView
    private lateinit var btnStep2Back: Button
    private lateinit var btnPerformRegister: Button
    private lateinit var progressRegister: ProgressBar

    // Header Views
    private lateinit var tvStepHeader: TextView
    private lateinit var viewStep1Progress: View
    private lateinit var viewStep2Progress: View
    private lateinit var viewStep3Progress: View

    private var currentStep = 1

    private val languageOptions = arrayOf(
        "English",
        "हिंदी (Hindi)",
        "मराठी (Marathi)"
    )

    private val languageCodeMap = mapOf(
        "English" to "en",
        "हिंदी (Hindi)" to "hi",
        "मराठी (Marathi)" to "mr"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_register)

        // Header Views
        tvStepHeader = findViewById(R.id.tvStepHeader)
        viewStep1Progress = findViewById(R.id.viewStep1Progress)
        viewStep2Progress = findViewById(R.id.viewStep2Progress)
        viewStep3Progress = findViewById(R.id.viewStep3Progress)

        // Step 1 Views
        layoutStep1 = findViewById(R.id.layoutStep1)
        tilFullName = findViewById(R.id.tilFullName)
        etFullName = findViewById(R.id.etFullName)
        tilEmail = findViewById(R.id.tilEmail)
        etEmail = findViewById(R.id.etEmail)
        tilMobile = findViewById(R.id.tilMobile)
        etMobile = findViewById(R.id.etMobile)
        tilLanguage = findViewById(R.id.tilLanguage)
        actvLanguage = findViewById(R.id.actvLanguage)
        btnStep1Continue = findViewById(R.id.btnStep1Continue)
        tvLoginLinkStep1 = findViewById(R.id.tvLoginLinkStep1)

        // Step 2 Views
        layoutStep2 = findViewById(R.id.layoutStep2)
        tilPassword = findViewById(R.id.tilPassword)
        etPassword = findViewById(R.id.etPassword)
        tilConfirmPassword = findViewById(R.id.tilConfirmPassword)
        etConfirmPassword = findViewById(R.id.etConfirmPassword)
        tvReqMinChars = findViewById(R.id.tvReqMinChars)
        tvReqUppercase = findViewById(R.id.tvReqUppercase)
        tvReqLowercase = findViewById(R.id.tvReqLowercase)
        tvReqNumber = findViewById(R.id.tvReqNumber)
        tvReqSpecial = findViewById(R.id.tvReqSpecial)
        cbTerms = findViewById(R.id.cbTerms)
        tvRegisterError = findViewById(R.id.tvRegisterError)
        btnStep2Back = findViewById(R.id.btnStep2Back)
        btnPerformRegister = findViewById(R.id.btnPerformRegister)
        progressRegister = findViewById(R.id.progressRegister)

        setupLanguageDropdown()
        setupLivePasswordStrength()

        tvLoginLinkStep1.setOnClickListener {
            finish()
        }

        btnStep1Continue.setOnClickListener {
            if (validateStep1()) {
                navigateToStep(2)
            }
        }

        btnStep2Back.setOnClickListener {
            navigateToStep(1)
        }

        btnPerformRegister.setOnClickListener {
            if (validateStep2()) {
                submitRegistration()
            }
        }

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentStep == 2) {
                    navigateToStep(1)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        if (savedInstanceState != null) {
            currentStep = savedInstanceState.getInt(KEY_CURRENT_STEP, 1)
        }
        navigateToStep(currentStep)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_CURRENT_STEP, currentStep)
    }

    private fun setupLanguageDropdown() {
        val adapter = ArrayAdapter(
            this,
            R.layout.item_language_dropdown,
            languageOptions
        )
        actvLanguage.setAdapter(adapter)

        if (actvLanguage.text.isNullOrBlank()) {
            actvLanguage.setText(languageOptions[0], false)
        }

        actvLanguage.setOnClickListener {
            actvLanguage.showDropDown()
        }

        tilLanguage.setEndIconOnClickListener {
            actvLanguage.showDropDown()
        }
    }

    private fun navigateToStep(step: Int) {
        currentStep = step
        if (step == 1) {
            layoutStep1.visibility = View.VISIBLE
            layoutStep2.visibility = View.GONE
            tvStepHeader.setText(R.string.step1_header)
            viewStep1Progress.setBackgroundColor(getColor(R.color.accent_cyan))
            viewStep2Progress.setBackgroundColor(getColor(R.color.card_border))
            viewStep3Progress.setBackgroundColor(getColor(R.color.card_border))
        } else {
            layoutStep1.visibility = View.GONE
            layoutStep2.visibility = View.VISIBLE
            tvStepHeader.setText(R.string.step2_header)
            viewStep1Progress.setBackgroundColor(getColor(R.color.accent_cyan))
            viewStep2Progress.setBackgroundColor(getColor(R.color.accent_cyan))
            viewStep3Progress.setBackgroundColor(getColor(R.color.card_border))
        }
    }

    private fun validateStep1(): Boolean {
        val fullName = etFullName.text.toString().trim()
        val email = etEmail.text.toString().trim()
        val mobile = etMobile.text.toString().trim()

        var isValid = true

        if (fullName.isEmpty()) {
            tilFullName.error = getString(R.string.error_required_name)
            isValid = false
        } else {
            tilFullName.error = null
        }

        if (email.isEmpty()) {
            tilEmail.error = getString(R.string.error_invalid_email)
            isValid = false
        } else if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            tilEmail.error = getString(R.string.error_invalid_email)
            isValid = false
        } else {
            tilEmail.error = null
        }

        if (mobile.length != 10 || mobile.any { !it.isDigit() }) {
            tilMobile.error = getString(R.string.error_invalid_mobile)
            isValid = false
        } else {
            tilMobile.error = null
        }

        return isValid
    }

    private fun setupLivePasswordStrength() {
        etPassword.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updatePasswordStrength(s?.toString() ?: "")
            }

            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun updatePasswordStrength(pwd: String) {
        val colorPassed = getColor(R.color.accent_cyan)
        val colorDefault = getColor(R.color.text_muted)

        val hasMinChars = pwd.length >= 12
        val hasUpper = pwd.contains(Regex("[A-Z]"))
        val hasLower = pwd.contains(Regex("[a-z]"))
        val hasDigit = pwd.contains(Regex("[0-9]"))
        val hasSpecial = pwd.contains(Regex("[^A-Za-z0-9]"))

        tvReqMinChars.setTextColor(if (hasMinChars) colorPassed else colorDefault)
        tvReqUppercase.setTextColor(if (hasUpper) colorPassed else colorDefault)
        tvReqLowercase.setTextColor(if (hasLower) colorPassed else colorDefault)
        tvReqNumber.setTextColor(if (hasDigit) colorPassed else colorDefault)
        tvReqSpecial.setTextColor(if (hasSpecial) colorPassed else colorDefault)
    }

    private fun validateStep2(): Boolean {
        val password = etPassword.text.toString()
        val confirmPassword = etConfirmPassword.text.toString()

        var isValid = true

        val meetsPasswordContract = password.length in 12..128 &&
            password.contains(Regex("[A-Z]")) &&
            password.contains(Regex("[a-z]")) &&
            password.contains(Regex("[0-9]")) &&
            password.contains(Regex("[^A-Za-z0-9]"))
        if (!meetsPasswordContract) {
            tilPassword.error = getString(R.string.error_password_min_length)
            isValid = false
        } else {
            tilPassword.error = null
        }

        if (confirmPassword != password) {
            tilConfirmPassword.error = getString(R.string.error_password_mismatch)
            isValid = false
        } else {
            tilConfirmPassword.error = null
        }

        if (!cbTerms.isChecked) {
            Toast.makeText(
                this,
                getString(R.string.error_terms_required),
                Toast.LENGTH_LONG
            ).show()
            isValid = false
        }

        return isValid
    }

    private fun submitRegistration() {
        setLoadingState(true)
        tvRegisterError.visibility = View.GONE

        val fullName = etFullName.text.toString().trim()
        val email = etEmail.text.toString().trim()
        val phoneNumber = "+91" + etMobile.text.toString().trim()
        val password = etPassword.text.toString()

        lifecycleScope.launch {
            try {
                val response = AuthRepository.getInstance(applicationContext)
                    .register(fullName, email, phoneNumber, password)
                val registrationId = response.registration_id
                    ?.takeIf(String::isNotBlank)
                    ?: throw AuthApiException(
                        "The registration response did not include a verification request."
                    )
                startActivity(Intent(this@RegisterActivity, AuthChallengeActivity::class.java).apply {
                    putExtra(AuthChallengeActivity.EXTRA_MODE, AuthChallengeActivity.MODE_REGISTRATION)
                    putExtra(AuthChallengeActivity.EXTRA_CHANNEL, AuthChallengeActivity.CHANNEL_EMAIL)
                    putExtra(AuthChallengeActivity.EXTRA_REGISTRATION_ID, registrationId)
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
                val registrationId = error.registrationId
                if (registrationId != null) {
                    startActivity(
                        Intent(this@RegisterActivity, AuthChallengeActivity::class.java).apply {
                            putExtra(
                                AuthChallengeActivity.EXTRA_MODE,
                                AuthChallengeActivity.MODE_REGISTRATION
                            )
                            putExtra(
                                AuthChallengeActivity.EXTRA_CHANNEL,
                                AuthChallengeActivity.CHANNEL_EMAIL
                            )
                            putExtra(
                                AuthChallengeActivity.EXTRA_REGISTRATION_ID,
                                registrationId
                            )
                            putExtra(
                                AuthChallengeActivity.EXTRA_INITIAL_MESSAGE,
                                error.message ?: getString(R.string.msg_auth_request_failed)
                            )
                        }
                    )
                    finish()
                } else {
                    showRegisterError(
                        authFailureMessage(
                            BackendApi.endpoint("api/auth/register"),
                            error
                        )
                    )
                }
            } catch (error: JsonParseException) {
                Log.e(TAG, "Registration returned an invalid response", error)
                showRegisterError("The backend returned an invalid response.")
            } catch (error: IOException) {
                Log.e(TAG, "Registration request could not reach the backend", error)
                showRegisterError(
                    backendFailureMessage(
                        BackendApi.endpoint("api/auth/register"),
                        error
                    )
                )
            } catch (error: Exception) {
                Log.e(TAG, "Registration request failed.", error)
                showRegisterError(getString(R.string.msg_auth_network_error))
            } finally {
                setLoadingState(false)
            }
        }
    }

    private fun showRegisterError(message: String) {
        tvRegisterError.text = message
        tvRegisterError.visibility = View.VISIBLE
    }

    private fun setLoadingState(isLoading: Boolean) {
        btnPerformRegister.isEnabled = !isLoading
        btnPerformRegister.text = if (isLoading) "" else getString(R.string.btn_create_account)
        progressRegister.visibility = if (isLoading) View.VISIBLE else View.GONE
        btnStep2Back.isEnabled = !isLoading
        etPassword.isEnabled = !isLoading
        etConfirmPassword.isEnabled = !isLoading
        cbTerms.isEnabled = !isLoading
    }

    private companion object {
        const val TAG = "RegisterActivity"
        const val KEY_CURRENT_STEP = "key_current_step"
    }
}