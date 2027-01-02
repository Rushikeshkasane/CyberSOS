package com.example.cybersos.security.automatic

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import com.example.cybersos.QrThemeActivity
import com.example.cybersos.R
import com.example.cybersos.security.engine.ThreatLevel
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class NotificationThreatHistoryActivity : QrThemeActivity() {

    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var repository: NotificationThreatRepository

    private lateinit var etSearch: EditText
    private lateinit var filterContainer: LinearLayout
    private lateinit var listContainer: LinearLayout
    private lateinit var tvEmpty: TextView
    private lateinit var layoutError: View
    private lateinit var btnRetry: AppCompatButton
    private lateinit var btnClearAll: AppCompatButton
    private lateinit var btnBack: ImageButton

    private lateinit var tvStatTotal: TextView
    private lateinit var tvStatSuspicious: TextView
    private lateinit var tvStatMalicious: TextView

    private var allRecords: List<NotificationThreatRecord> = emptyList()
    private var activeFilter: ThreatLevel? = null // null means ALL
    private val filterViews = mutableMapOf<ThreatLevel?, TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_notification_threat_history)

        repository = NotificationThreatRepository.getInstance(applicationContext)

        btnBack = findViewById(R.id.btnNotificationHistoryBack)
        etSearch = findViewById(R.id.etNotificationHistorySearch)
        filterContainer = findViewById(R.id.notificationHistoryFilterContainer)
        listContainer = findViewById(R.id.notificationHistoryListContainer)
        tvEmpty = findViewById(R.id.tvNotificationHistoryEmpty)
        layoutError = findViewById(R.id.layoutNotificationHistoryError)
        btnRetry = findViewById(R.id.btnNotificationHistoryRetry)
        btnClearAll = findViewById(R.id.btnNotificationHistoryClearAll)

        tvStatTotal = findViewById(R.id.tvStatTotal)
        tvStatSuspicious = findViewById(R.id.tvStatSuspicious)
        tvStatMalicious = findViewById(R.id.tvStatMalicious)

        btnBack.setOnClickListener { finish() }
        btnClearAll.setOnClickListener { confirmClearAll() }
        btnRetry.setOnClickListener { loadRecords() }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderRecords()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        createFilterChips()
    }

    override fun onResume() {
        super.onResume()
        loadRecords()
    }

    override fun onDestroy() {
        activityScope.cancel()
        super.onDestroy()
    }

    private fun loadRecords() {
        activityScope.launch {
            try {
                layoutError.visibility = View.GONE
                allRecords = repository.getAllThreats()
                updateStats()
                renderRecords()
            } catch (_: Exception) {
                layoutError.visibility = View.VISIBLE
                tvEmpty.visibility = View.GONE
                listContainer.removeAllViews()
            }
        }
    }

    private fun updateStats() {
        val total = allRecords.size
        val suspicious = allRecords.count { it.threatResult.threatLevel == ThreatLevel.SUSPICIOUS }
        val malicious = allRecords.count { it.threatResult.threatLevel == ThreatLevel.MALICIOUS }

        tvStatTotal.text = total.toString()
        tvStatSuspicious.text = suspicious.toString()
        tvStatMalicious.text = malicious.toString()
    }

    private fun createFilterChips() {
        val filters = listOf(
            null to "All",
            ThreatLevel.SUSPICIOUS to "Suspicious",
            ThreatLevel.MALICIOUS to "Malicious"
        )
        filters.forEach { (level, label) ->
            val chip = TextView(this).apply {
                gravity = Gravity.CENTER
                text = label
                textSize = 12f
                setPadding(dp(12), dp(10), dp(12), dp(10))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    activeFilter = level
                    updateFilterChipStyles()
                    renderRecords()
                }
            }
            filterViews[level] = chip
            filterContainer.addView(
                chip,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(48)
                ).apply {
                    marginEnd = dp(8)
                }
            )
        }
        updateFilterChipStyles()
    }

    private fun updateFilterChipStyles() {
        filterViews.forEach { (level, chip) ->
            val isSelected = level == activeFilter
            val accent = getColor(R.color.qr_primary)
            chip.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(getColor(if (isSelected) R.color.qr_primary else R.color.card_bg))
                setStroke(dp(1), if (isSelected) accent else getColor(R.color.card_border))
            }
            chip.setTextColor(
                getColor(if (isSelected) R.color.white else R.color.text_secondary)
            )
        }
    }

    private fun renderRecords() {
        val query = etSearch.text.toString().trim().lowercase(Locale.getDefault())
        val filtered = allRecords.filter { record ->
            val appName = NotificationAppUtils.getAppLabel(this, record.packageName).lowercase(Locale.getDefault())
            val matchesFilter = activeFilter == null || record.threatResult.threatLevel == activeFilter
            val matchesQuery = query.isBlank() ||
                appName.contains(query) ||
                record.packageName.lowercase(Locale.getDefault()).contains(query) ||
                record.threatResult.recommendedAction.lowercase(Locale.getDefault()).contains(query) ||
                record.threatResult.reasons.any { it.lowercase(Locale.getDefault()).contains(query) }
            matchesFilter && matchesQuery
        }

        listContainer.removeAllViews()
        if (filtered.isEmpty()) {
            tvEmpty.visibility = View.VISIBLE
        } else {
            tvEmpty.visibility = View.GONE
            val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
            filtered.forEach { record ->
                val itemView = layoutInflater.inflate(R.layout.item_notification_threat, listContainer, false)
                val appName = NotificationAppUtils.getAppLabel(this, record.packageName)
                val appIcon = NotificationAppUtils.getAppIcon(this, record.packageName)

                itemView.findViewById<TextView>(R.id.tvThreatPackage).text = appName
                appIcon?.let {
                    itemView.findViewById<ImageView>(R.id.ivItemAppIcon).setImageDrawable(it)
                }

                val levelTv = itemView.findViewById<TextView>(R.id.tvThreatLevel)
                levelTv.text = record.threatResult.threatLevel.name
                levelTv.setTextColor(
                    getColor(if (record.threatResult.threatLevel == ThreatLevel.MALICIOUS) R.color.qr_danger else R.color.accent_cyan)
                )
                itemView.findViewById<TextView>(R.id.tvThreatTimestamp).text = dateFormat.format(Date(record.timestampMillis))
                itemView.findViewById<TextView>(R.id.tvThreatReasons).text = record.threatResult.reasons.joinToString(separator = "\n") { "• ${it.trim()}" }
                itemView.findViewById<TextView>(R.id.tvThreatAction).text = "Recommended: ${record.threatResult.recommendedAction}"

                itemView.setOnClickListener {
                    val intent = Intent(this, NotificationThreatDetailActivity::class.java).apply {
                        putExtra("threat_id", record.id)
                    }
                    startActivity(intent)
                }

                itemView.findViewById<AppCompatButton>(R.id.btnDeleteThreat).setOnClickListener {
                    confirmDelete(record.id)
                }

                listContainer.addView(itemView)
            }
        }
    }

    private fun confirmDelete(id: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete Threat Record")
            .setMessage("Are you sure you want to delete this threat record?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                activityScope.launch {
                    repository.deleteThreat(id)
                    loadRecords()
                }
            }
            .show()
    }

    private fun confirmClearAll() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Clear All Threat History")
            .setMessage("Are you sure you want to clear all recorded notification threats?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear All") { _, _ ->
                activityScope.launch {
                    repository.clearAll()
                    loadRecords()
                }
            }
            .show()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
