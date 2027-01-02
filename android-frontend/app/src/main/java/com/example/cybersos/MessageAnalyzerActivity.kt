package com.example.cybersos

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
import com.example.cybersos.BackendAttempt
import com.example.cybersos.runBackendWithLocalFallback
import com.example.cybersos.security.manual.ManualDetectionManager
import com.example.cybersos.security.manual.toLocalDisplayReason
import com.example.cybersos.security.manual.toMessageFallback
import com.example.cybersos.security.manual.withLocalThreatResult
import java.io.IOException
import java.util.Locale
import java.util.UUID

class MessageAnalyzerActivity : AppCompatActivity() {

    private val manualDetectionManager = ManualDetectionManager()
    private lateinit var etMessage: EditText
    private lateinit var btnAnalyze: Button
    private lateinit var tvError: TextView
    private lateinit var tvAnalysisMeta: TextView
    private lateinit var resultCard: LinearLayout
    private lateinit var scrollView: ScrollView
    private lateinit var progressAnalyze: ProgressBar
    private lateinit var btnClear: TextView
    private lateinit var btnBank: Button
    private lateinit var btnPrize: Button
    private lateinit var btnNormal: Button
    private var activeAnalysisRequestId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_message_analyzer)
        if (BuildConfig.DEBUG) {
            Log.i(
                TAG,
                "startup applicationId=${BuildConfig.APPLICATION_ID} " +
                    "buildVariant=${BuildConfig.BUILD_TYPE} apiBaseUrl=${BackendApi.baseUrl}"
            )
        }

        scrollView = findViewById(R.id.mainScrollView)
        etMessage = findViewById(R.id.etMessage)
        btnAnalyze = findViewById(R.id.btnAnalyze)
        tvError = findViewById(R.id.tvError)
        tvAnalysisMeta = findViewById(R.id.tvAnalysisMeta)
        resultCard = findViewById(R.id.resultCard)
        btnClear = findViewById(R.id.btnClear)
        btnBank = findViewById(R.id.btnBank)
        btnPrize = findViewById(R.id.btnPrize)
        btnNormal = findViewById(R.id.btnNormal)
        progressAnalyze = findViewById(R.id.progressAnalyze)
        findViewById<View>(R.id.btnMessageAnalyzerBack).setOnClickListener { finish() }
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

        btnAnalyze.setOnClickListener {
            val userMessage = etMessage.text.toString().trim()
            if (userMessage.isEmpty()) {
                etMessage.error = getString(R.string.error_empty_input)
                return@setOnClickListener
            }
            if (userMessage.length > MAX_MESSAGE_LENGTH) {
                etMessage.error = getString(R.string.error_message_too_long)
                return@setOnClickListener
            }

            etMessage.error = null
            resetResultState(tvOriginalMessage, tvToggleOriginal)
            tvError.visibility = View.GONE
            setLoadingState(true)
            hideKeyboard()
            val requestId = UUID.randomUUID().toString()
            activeAnalysisRequestId = requestId
            val endpoint = BackendApi.endpoint(AnalysisApi.HYBRID_ANALYSIS_PATH)
            if (BuildConfig.DEBUG) {
                Log.i(TAG, "analysis requestId=$requestId method=POST endpoint=$endpoint")
            }

            Thread({
                try {
                    val localResult = manualDetectionManager.analyzeMessage(userMessage)
                    val analysisAttempt = runBackendWithLocalFallback(
                        backendCall = {
                            AnalysisApi(BuildConfig.API_BASE_URL)
                                .analyzeHybrid(userMessage, requestId)
                                .withLocalThreatResult(localResult)
                        },
                        localFallback = { failure ->
                            localResult.toMessageFallback(userMessage, failure)
                        }
                    )
                    val analysis = when (analysisAttempt) {
                        is BackendAttempt.Remote -> analysisAttempt.value
                        is BackendAttempt.LocalFallback -> analysisAttempt.value
                    }

                    runOnUiThread {
                        if (!isCurrentAnalysisRequest(requestId)) {
                            if (BuildConfig.DEBUG) {
                                Log.d(
                                    TAG,
                                    "Ignoring outdated analysis response requestId=$requestId"
                                )
                            }
                            return@runOnUiThread
                        }
                        if (BuildConfig.DEBUG) {
                            if (analysis.responseRequestId == null) {
                                Log.w(
                                    TAG,
                                    "Backend omitted X-Request-ID response header " +
                                        "requestId=$requestId"
                                )
                            }
                            Log.i(
                                TAG,
                                "analysis response requestId=$requestId " +
                                    "httpStatus=${analysis.httpStatusCode} " +
                                    "backendRequestId=${analysis.responseRequestId ?: "missing"} " +
                                    "prediction=${analysis.prediction} riskLevel=${analysis.riskLevel}"
                            )
                        }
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
                    if (BuildConfig.DEBUG) {
                        Log.w(
                            TAG,
                            "Analysis failed requestId=$requestId responseCode=${e.responseCode} " +
                                "exceptionType=${e.javaClass.simpleName}"
                        )
                    }
                    runOnUiThread {
                        if (!isCurrentAnalysisRequest(requestId)) return@runOnUiThread
                        showError(
                            networkFailureMessage(
                                endpoint,
                                e
                            )
                        )
                    }
                } catch (e: InvalidAnalysisResponseException) {
                    if (BuildConfig.DEBUG) {
                        Log.e(
                            TAG,
                            "Analysis failed requestId=$requestId " +
                                "exceptionType=${e.javaClass.simpleName}"
                        )
                    }
                    runOnUiThread {
                        if (!isCurrentAnalysisRequest(requestId)) return@runOnUiThread
                        showError(
                            networkFailureMessage(
                                endpoint,
                                e
                            )
                        )
                    }
                } catch (e: IOException) {
                    if (BuildConfig.DEBUG) {
                        Log.e(
                            TAG,
                            "Analysis failed requestId=$requestId " +
                                "exceptionType=${e.javaClass.simpleName}"
                        )
                    }
                    runOnUiThread {
                        if (!isCurrentAnalysisRequest(requestId)) return@runOnUiThread
                        showError(
                            backendFailureMessage(
                                endpoint,
                                e
                            )
                        )
                    }
                } catch (e: Exception) {
                    if (BuildConfig.DEBUG) {
                        Log.e(
                            TAG,
                            "Analysis failed requestId=$requestId " +
                                "exceptionType=${e.javaClass.simpleName}"
                        )
                    }
                    runOnUiThread {
                        if (!isCurrentAnalysisRequest(requestId)) return@runOnUiThread
                        showError(R.string.error_request_failed)
                    }
                } finally {
                    runOnUiThread {
                        if (activeAnalysisRequestId == requestId) {
                            activeAnalysisRequestId = null
                            setLoadingState(false)
                        }
                    }
                }
            }, "CyberSOS-analysis").start()
        }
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
            "UNKNOWN" -> R.color.risk_unknown
            else -> R.color.risk_low
        }
        val riskColor = getColor(riskColorResource)
        val badgeColor = when (analysis.riskLevel) {
            "HIGH" -> getColor(R.color.risk_high_bg)
            "MEDIUM" -> getColor(R.color.risk_medium_bg)
            "UNKNOWN" -> getColor(R.color.risk_unknown_bg)
            else -> getColor(R.color.risk_low_bg)
        }

        tvRiskLevel.text = getString(
            when (analysis.riskLevel) {
                "HIGH" -> R.string.risk_high_label
                "MEDIUM" -> R.string.risk_medium_label
                "UNKNOWN" -> R.string.risk_unknown_label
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
            }
        )
        tvAnalysisMeta.text = metadata.joinToString(" \u00b7 ")
        tvAnalysisMeta.visibility = if (metadata.isEmpty()) View.GONE else View.VISIBLE
        tvRecommendedAction.text = analysis.recommendedAction
        tvOriginalMessage.text = analysis.receivedText
        tvOriginalMessage.visibility = View.GONE
        tvToggleOriginal.setText(R.string.show_original_message)

        reasonsContainer.removeAllViews()
        val displayedReasons = (
            analysis.reasons + listOfNotNull(
                analysis.localThreatResult?.toLocalDisplayReason()
            )
        ).ifEmpty {
            listOf(getString(R.string.no_reasons_detected))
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

    private fun isCurrentAnalysisRequest(requestId: String): Boolean =
        activeAnalysisRequestId == requestId && !isFinishing && !isDestroyed

    private fun setLoadingState(isLoading: Boolean) {
        btnAnalyze.isEnabled = !isLoading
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
