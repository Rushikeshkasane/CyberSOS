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
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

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
    }

    private fun performLoginRequest(email: String, password: String) {
        Thread({
            var connection: HttpURLConnection? = null
            try {
                val url = URL("${BuildConfig.API_BASE_URL.trimEnd('/')}/login")
                connection = url.openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setRequestProperty("Accept", "application/json")
                connection.doOutput = true
                connection.connectTimeout = 8_000
                connection.readTimeout = 8_000

                val payload = JSONObject().apply {
                    put("email", email)
                    put("password", password)
                }.toString()

                connection.outputStream.use { output ->
                    output.write(payload.toByteArray(Charsets.UTF_8))
                }

                val responseCode = connection.responseCode
                if (responseCode in 200..299) {
                    runOnUiThread {
                        startActivity(Intent(this, MainActivity::class.java))
                        finish()
                    }
                } else {
                    val errorText = connection.errorStream
                        ?.bufferedReader(Charsets.UTF_8)
                        ?.use { it.readText() }
                        ?: ""
                    val serverMessage = try {
                        JSONObject(errorText).optString("error", "Invalid credentials")
                    } catch (e: Exception) {
                        "Server returned HTTP $responseCode"
                    }
                    runOnUiThread {
                        showLoginError("$serverMessage\n\n${getString(R.string.msg_auth_api_pending)}")
                    }
                }
            } catch (e: IOException) {
                Log.w(TAG, "Login endpoint connection failed", e)
                runOnUiThread {
                    showLoginError(
                        "${getString(R.string.msg_auth_api_pending)}\n\n" +
                                "Backend URL: ${BuildConfig.API_BASE_URL}/login (Endpoint not implemented)"
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Login error", e)
                runOnUiThread {
                    showLoginError(getString(R.string.msg_auth_api_pending))
                }
            } finally {
                connection?.disconnect()
                runOnUiThread { setLoadingState(false) }
            }
        }, "CyberSOS-login").start()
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