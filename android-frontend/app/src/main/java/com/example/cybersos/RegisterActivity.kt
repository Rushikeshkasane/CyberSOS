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
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Two-Step Registration screen for CyberSOS 360.
 * Step 1: Personal Details
 * Step 2: Account Security
 */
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
    private lateinit var btnRegisterBypass: Button
    private lateinit var btnStep2Back: Button
    private lateinit var btnPerformRegister: Button
    private lateinit var progressRegister: ProgressBar

    // Header Views
    private lateinit var tvStepHeader: TextView
    private lateinit var viewStep1Progress: View
    private lateinit var viewStep2Progress: View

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
        btnRegisterBypass = findViewById(R.id.btnRegisterBypass)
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

        cbTerms.setOnClickListener {
            Toast.makeText(
                this,
                getString(R.string.msg_policy_pending),
                Toast.LENGTH_SHORT
            ).show()
        }

        btnRegisterBypass.setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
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
        } else {
            layoutStep1.visibility = View.GONE
            layoutStep2.visibility = View.VISIBLE
            tvStepHeader.setText(R.string.step2_header)
            viewStep1Progress.setBackgroundColor(getColor(R.color.accent_cyan))
            viewStep2Progress.setBackgroundColor(getColor(R.color.accent_cyan))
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

        if (mobile.isNotEmpty() && mobile.length != 10) {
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

        if (password.length < 12) {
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
        btnRegisterBypass.visibility = View.GONE

        val fullName = etFullName.text.toString().trim()
        val email = etEmail.text.toString().trim()
        val mobile = etMobile.text.toString().trim()
        val selectedLanguageText = actvLanguage.text.toString().trim()
        val languageCode = languageCodeMap[selectedLanguageText] ?: "en"
        val password = etPassword.text.toString()

        Thread({
            var connection: HttpURLConnection? = null
            try {
                val url = URL("${BuildConfig.API_BASE_URL.trimEnd('/')}/register")
                connection = url.openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setRequestProperty("Accept", "application/json")
                connection.doOutput = true
                connection.connectTimeout = 8_000
                connection.readTimeout = 8_000

                val payload = JSONObject().apply {
                    put("full_name", fullName)
                    put("email", email)
                    if (mobile.isNotEmpty()) {
                        put("mobile_number", "+91$mobile")
                    }
                    put("preferred_language", languageCode)
                    put("password", password)
                    put("terms_accepted", true)
                }.toString()

                connection.outputStream.use { output ->
                    output.write(payload.toByteArray(Charsets.UTF_8))
                }

                val responseCode = connection.responseCode
                if (responseCode in 200..299) {
                    runOnUiThread {
                        Toast.makeText(
                            this,
                            "Account created successfully!",
                            Toast.LENGTH_SHORT
                        ).show()
                        finish()
                    }
                } else {
                    val errorText = connection.errorStream
                        ?.bufferedReader(Charsets.UTF_8)
                        ?.use { it.readText() }
                        ?: ""
                    val serverMessage = try {
                        JSONObject(errorText).optString("error", "Registration failed")
                    } catch (e: Exception) {
                        "Server returned HTTP $responseCode"
                    }
                    runOnUiThread {
                        showRegisterError("$serverMessage\n\n${getString(R.string.msg_auth_api_pending)}")
                    }
                }
            } catch (e: IOException) {
                Log.w(TAG, "Registration endpoint connection failed", e)
                runOnUiThread {
                    showRegisterError(
                        "${getString(R.string.msg_auth_api_pending)}\n\n" +
                                "API Contract: POST ${BuildConfig.API_BASE_URL}/register\n" +
                                "Payload: full_name, email, mobile_number, preferred_language, password, terms_accepted"
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Registration error", e)
                runOnUiThread {
                    showRegisterError(getString(R.string.msg_auth_api_pending))
                }
            } finally {
                connection?.disconnect()
                runOnUiThread { setLoadingState(false) }
            }
        }, "CyberSOS-register").start()
    }

    private fun showRegisterError(message: String) {
        tvRegisterError.text = message
        tvRegisterError.visibility = View.VISIBLE
        btnRegisterBypass.visibility = View.VISIBLE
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
        const val KEY_CURRENT_STEP = "key_current_step"
        const val TAG = "CyberSOS-Register"
    }
}