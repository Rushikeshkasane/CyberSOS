package com.example.cybersos

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Rect
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.IOException
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private val navigationGuard = QrNavigationGuard()
    private var latestAnalysisRequestId = 0L
    private lateinit var etMessage: EditText
    private lateinit var btnAnalyze: Button
    private lateinit var btnAnalyzeMarathi: Button
    private lateinit var tvError: TextView
    private lateinit var tvAnalysisMeta: TextView
    private lateinit var resultCard: LinearLayout
    private lateinit var scrollView: ScrollView
    private lateinit var progressAnalyze: ProgressBar
    private lateinit var btnClear: TextView
    private lateinit var btnBank: Button
    private lateinit var btnPrize: Button
    private lateinit var btnNormal: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        scrollView = findViewById(R.id.mainScrollView)
        etMessage = findViewById(R.id.etMessage)
        btnAnalyze = findViewById(R.id.btnAnalyze)
        btnAnalyzeMarathi = findViewById(R.id.btnAnalyzeMarathi)
        tvError = findViewById(R.id.tvError)
        tvAnalysisMeta = findViewById(R.id.tvAnalysisMeta)
        resultCard = findViewById(R.id.resultCard)
        btnClear = findViewById(R.id.btnClear)
        btnBank = findViewById(R.id.btnBank)
        btnPrize = findViewById(R.id.btnPrize)
        btnNormal = findViewById(R.id.btnNormal)
        progressAnalyze = findViewById(R.id.progressAnalyze)
        findViewById<Button>(R.id.btnOpenQrScanner).setOnClickListener {
            navigationGuard.navigate(this, Intent(this, QRDashboardActivity::class.java))
        }
        findViewById<Button>(R.id.btnOpenUrlScanner).setOnClickListener {
            navigationGuard.navigate(this, Intent(this, com.example.cybersos.urlscanner.ui.URLDashboardActivity::class.java))
        }
        val tvCount = findViewById<TextView>(R.id.tvCount)
        val tvRiskLevel = findViewById<TextView>(R.id.tvRiskLevel)
        val tvAssessment = findViewById<TextView>(R.id.tvAssessment)
        val reasonsContainer = findViewById<LinearLayout>(R.id.reasonsContainer)
        val tvRecommendedAction = findViewById<TextView>(R.id.tvRecommendedAction)
        val tvOriginalMessage = findViewById<TextView>(R.id.tvOriginalMessage)
        val tvToggleOriginal = findViewById<TextView>(R.id.tvToggleOriginal)
        val ivRiskShield = findViewById<ImageView>(R.id.ivRiskShield)
        val riskBadge = findViewById<LinearLayout>(R.id.riskBadge)
        val riskIndicator = findViewById<View>(R.id.riskIndicator)

        updateCharacterCount(tvCount, etMessage.text.length)
        resetResultState(tvOriginalMessage, tvToggleOriginal)

        fun scrollMessageIntoView() {
            etMessage.requestRectangleOnScreen(
                Rect(0, 0, etMessage.width, etMessage.height),
                true
            )
        }

        etMessage.setOnFocusChangeListener { view, hasFocus ->
            if (hasFocus) {
                view.post { scrollMessageIntoView() }
            }
        }

        ViewCompat.setOnApplyWindowInsetsListener(
            findViewById(android.R.id.content)
        ) { _, insets ->
            if (etMessage.hasFocus() &&
                insets.isVisible(WindowInsetsCompat.Type.ime())
            ) {
                etMessage.post { scrollMessageIntoView() }
            }
            insets
        }

        etMessage.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(
                s: CharSequence?,
                start: Int,
                count: Int,
                after: Int
            ) = Unit

            override fun onTextChanged(
                s: CharSequence?,
                start: Int,
                before: Int,
                count: Int
            ) {
                latestAnalysisRequestId++
                updateCharacterCount(tvCount, s?.length ?: 0)
                resetResultState(tvOriginalMessage, tvToggleOriginal)
            }

            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })

        btnBank.setOnClickListener {
            etMessage.setText("Your monthly account statement is ready.")
            etMessage.setSelection(etMessage.text.length)
        }

        btnPrize.setOnClickListener {
            etMessage.setText("Congratulations! You have won a gift card.")
            etMessage.setSelection(etMessage.text.length)
        }

        btnNormal.setOnClickListener {
            etMessage.setText("Hey, are we still meeting for lunch tomorrow?")
            etMessage.setSelection(etMessage.text.length)
        }

        btnClear.setOnClickListener {
            latestAnalysisRequestId++
            etMessage.text.clear()
            etMessage.error = null
            resetResultState(tvOriginalMessage, tvToggleOriginal)
        }

        tvToggleOriginal.setOnClickListener {
            val isVisible = tvOriginalMessage.visibility == View.VISIBLE
            tvOriginalMessage.visibility = if (isVisible) View.GONE else View.VISIBLE
            tvToggleOriginal.setText(
                if (isVisible) R.string.show_original_message
                else R.string.hide_original_message
            )
        }

        fun submitMessage(asMarathi: Boolean) {
            val userMessage = etMessage.text.toString().trim()
            if (userMessage.isEmpty()) {
                etMessage.error = getString(R.string.error_empty_input)
                return
            }
            if (userMessage.length > MAX_MESSAGE_LENGTH) {
                etMessage.error = getString(R.string.error_message_too_long)
                return
            }

            etMessage.error = null
            resetResultState(tvOriginalMessage, tvToggleOriginal)
            tvError.visibility = View.GONE
            setLoadingState(true)
            hideKeyboard()
            val requestId = ++latestAnalysisRequestId
            val endpoint = if (asMarathi) "/api/predict-marathi" else "/api/analyze-hybrid"
            Log.d(TAG, "Analysis request $requestId: POST $endpoint")

            Thread({
                try {
                    val api = AnalysisApi(BuildConfig.API_BASE_URL)
                    Log.d(
                        TAG,
                        "Analysis $requestId: submission entered endpoint=$endpoint " +
                            "base=${BuildConfig.API_BASE_URL}"
                    )
                    val analysis = if (asMarathi) {
                        api.analyzeMarathi(userMessage)
                    } else {
                        Log.d(TAG, "Analysis $requestId: response parser entered")
                        api.analyzeHybrid(userMessage)
                    }

                    runOnUiThread {
                        if (requestId != latestAnalysisRequestId) return@runOnUiThread
                        Log.d(
                            TAG,
                            "Analysis response $requestId: http=${analysis.httpStatusCode} " +
                                "prediction=${analysis.prediction} risk=${analysis.riskLevel} " +
                                "classification=${analysis.classificationType} parsing=success"
                        )
                        showAnalysis(
                            analysis = analysis,
                            tvRiskLevel = tvRiskLevel,
                            tvAssessment = tvAssessment,
                            reasonsContainer = reasonsContainer,
                            tvRecommendedAction = tvRecommendedAction,
                            tvOriginalMessage = tvOriginalMessage,
                            tvToggleOriginal = tvToggleOriginal,
                            ivRiskShield = ivRiskShield,
                            riskBadge = riskBadge,
                            riskIndicator = riskIndicator,
                            tvAnalysisMeta = tvAnalysisMeta
                        )
                    }
                } catch (e: BackendApiException) {
                    Log.w(
                        TAG,
                        "Analysis $requestId: failed with HTTP ${e.responseCode}; parsing=failed"
                    )
                    runOnUiThread {
                        if (requestId != latestAnalysisRequestId) return@runOnUiThread
                        showError(e.message ?: getString(R.string.error_request_failed))
                    }
                } catch (e: InvalidAnalysisResponseException) {
                    Log.e(TAG, "Analyzer returned an invalid response", e)
                    runOnUiThread {
                        if (requestId != latestAnalysisRequestId) return@runOnUiThread
                        showError(R.string.error_invalid_response)
                    }
                } catch (e: IOException) {
                    Log.e(
                        TAG,
                        "Analysis $requestId: request exception type=${e.javaClass.simpleName} " +
                            "message=${e.message}",
                        e
                    )
                    runOnUiThread {
                        if (requestId != latestAnalysisRequestId) return@runOnUiThread
                        showError(R.string.error_connection_failed)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Unexpected analysis request failure", e)
                    runOnUiThread {
                        if (requestId != latestAnalysisRequestId) return@runOnUiThread
                        showError(R.string.error_request_failed)
                    }
                } finally {
                    runOnUiThread {
                        if (requestId == latestAnalysisRequestId) setLoadingState(false)
                    }
                }
            }, "CyberSOS-analysis").start()
        }

        btnAnalyze.setOnClickListener { submitMessage(asMarathi = false) }
        btnAnalyzeMarathi.setOnClickListener { submitMessage(asMarathi = true) }
    }

    override fun onResume() {
        super.onResume()
        navigationGuard.reset()
    }

    private fun showAnalysis(
        analysis: AnalysisResult,
        tvRiskLevel: TextView,
        tvAssessment: TextView,
        reasonsContainer: LinearLayout,
        tvRecommendedAction: TextView,
        tvOriginalMessage: TextView,
        tvToggleOriginal: TextView,
        ivRiskShield: ImageView,
        riskBadge: LinearLayout,
        riskIndicator: View,
        tvAnalysisMeta: TextView
    ) {
        val riskColorResource = when (analysis.riskLevel) {
            "HIGH" -> R.color.risk_high
            "MEDIUM" -> R.color.risk_medium
            else -> R.color.risk_low
        }
        val riskColor = getColor(riskColorResource)
        val badgeColor = when (analysis.riskLevel) {
            "HIGH" -> getColor(R.color.risk_high_bg)
            "MEDIUM" -> getColor(R.color.risk_medium_bg)
            else -> getColor(R.color.risk_low_bg)
        }

        tvRiskLevel.text = getString(
            when (analysis.riskLevel) {
                "HIGH" -> R.string.risk_high_label
                "MEDIUM" -> R.string.risk_medium_label
                else -> R.string.risk_low_label
            }
        )
        tvRiskLevel.setTextColor(riskColor)
        ivRiskShield.imageTintList = ColorStateList.valueOf(riskColor)
        riskBadge.backgroundTintList = ColorStateList.valueOf(badgeColor)
        riskIndicator.backgroundTintList = ColorStateList.valueOf(riskColor)
        tvAssessment.text = analysis.assessment
        val metadata = listOfNotNull(
            analysis.analysisStatus?.let {
                getString(R.string.analysis_status_format, it.replace('_', ' '))
            },
            analysis.analysisSource?.let {
                getString(R.string.analysis_source_format, it.uppercase(Locale.ROOT))
            },
            analysis.prediction?.let {
                getString(R.string.prediction_format, it)
            },
            analysis.classificationType?.let {
                getString(
                    R.string.classification_type_format,
                    it.replace('_', ' ')
                )
            },
            analysis.modelName?.let {
                getString(R.string.model_name_format, it)
            },
            analysis.secondaryPrediction?.let {
                getString(R.string.prediction_format, "Secondary SMS: $it")
            },
            analysis.secondaryStatus?.let {
                "Secondary status: $it"
            },
            analysis.secondarySpamScore?.let {
                "Secondary SMS score: ${String.format(Locale.ROOT, "%.1f%%", it * 100.0)}"
            }
        )
        tvAnalysisMeta.text = metadata.joinToString(" \u00b7 ")
        tvAnalysisMeta.visibility = if (metadata.isEmpty()) View.GONE else View.VISIBLE
        tvRecommendedAction.text = analysis.recommendedAction
        tvOriginalMessage.text = analysis.receivedText
        tvOriginalMessage.visibility = View.GONE
        tvToggleOriginal.setText(R.string.show_original_message)

        reasonsContainer.removeAllViews()
        val displayedReasons = analysis.reasons.ifEmpty {
            listOf(
                getString(
                    if (analysis.prediction == null) {
                        R.string.no_reasons_detected
                    } else {
                        R.string.model_reasons_unavailable
                    }
                )
            )
        }
        displayedReasons.forEach { reason ->
            val reasonView = TextView(this).apply {
                text = "\u2022  $reason"
                setTextColor(getColor(R.color.text_secondary))
                textSize = 14f
                setLineSpacing(resources.getDimensionPixelSize(R.dimen.reason_line_spacing).toFloat(), 1f)
                setPadding(0, 0, 0, resources.getDimensionPixelSize(R.dimen.reason_bottom_spacing))
            }
            reasonsContainer.addView(reasonView)
        }

        tvError.visibility = View.GONE
        resultCard.visibility = View.VISIBLE
        scrollView.post {
            resultCard.requestRectangleOnScreen(
                Rect(0, 0, resultCard.width, resultCard.height),
                true
            )
        }
    }

    private fun showError(messageResource: Int) {
        showError(getString(messageResource))
    }

    private fun showError(message: String) {
        resultCard.visibility = View.GONE
        tvError.text = message
        tvError.visibility = View.VISIBLE
        scrollView.post {
            tvError.requestRectangleOnScreen(
                Rect(0, 0, tvError.width, tvError.height),
                true
            )
        }
    }

    private fun resetResultState(
        tvOriginalMessage: TextView,
        tvToggleOriginal: TextView
    ) {
        resultCard.visibility = View.GONE
        tvError.visibility = View.GONE
        tvAnalysisMeta.visibility = View.GONE
        tvOriginalMessage.text = ""
        tvOriginalMessage.visibility = View.GONE
        tvToggleOriginal.setText(R.string.show_original_message)
    }

    private fun updateCharacterCount(tvCount: TextView, length: Int) {
        tvCount.text = getString(R.string.char_count_format, length)
    }

    private fun setLoadingState(isLoading: Boolean) {
        btnAnalyze.isEnabled = !isLoading
        btnAnalyzeMarathi.isEnabled = !isLoading
        btnAnalyze.text = if (isLoading) "" else getString(R.string.btn_analyze_message)
        btnAnalyze.contentDescription = if (isLoading) {
            getString(R.string.status_analyzing_button)
        } else {
            getString(R.string.btn_analyze_message)
        }
        progressAnalyze.visibility = if (isLoading) View.VISIBLE else View.GONE
        etMessage.isEnabled = !isLoading
        btnClear.isEnabled = !isLoading
        btnBank.isEnabled = !isLoading
        btnPrize.isEnabled = !isLoading
        btnNormal.isEnabled = !isLoading
    }

    private fun hideKeyboard() {
        val inputMethodManager =
            getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        inputMethodManager.hideSoftInputFromWindow(etMessage.windowToken, 0)
        etMessage.clearFocus()
    }

    private companion object {
        const val TAG = "CyberSOS"
        const val MAX_MESSAGE_LENGTH = 5000
    }
}
