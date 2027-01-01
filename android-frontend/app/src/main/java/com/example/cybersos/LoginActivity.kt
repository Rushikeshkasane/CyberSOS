package com.example.cybersos

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.util.Patterns
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.gson.JsonParseException
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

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

        tvForgotPassword.setOnClickListener {
            Toast.makeText(
                this,
                getString(R.string.msg_forgot_password_pending),
                Toast.LENGTH_LONG
            ).show()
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

        checkExistingSession()
    }

    private fun checkExistingSession() {
        val authRepository = AuthRepository.getInstance(applicationContext)
        if (authRepository.hasStoredToken()) {
            setLoadingState(true)
            lifecycleScope.launch {
                try {
                    val user = authRepository.currentUser()
                    if (user != null) {
                        startActivity(Intent(this@LoginActivity, MainActivity::class.java))
                        finish()
                        return@launch
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Session verification skipped or failed", e)
                } finally {
                    setLoadingState(false)
                }
            }
        }
    }

    private fun performLoginRequest(email: String, password: String) {
        lifecycleScope.launch {
            try {
                AuthRepository.getInstance(applicationContext).login(email, password)

                startActivity(Intent(this@LoginActivity, MainActivity::class.java))
                finish()
            } catch (error: AuthApiException) {
                showLoginError(
                    authFailureMessage(
                        BackendApi.endpoint("api/auth/login"),
                        error
                    )
                )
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
    }

    private companion object {
        const val TAG = "CyberSOS-Login"
    }
}
