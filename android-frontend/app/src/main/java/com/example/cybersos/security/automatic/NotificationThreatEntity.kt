package com.example.cybersos.security.automatic

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.cybersos.security.engine.AnalysisStatus
import com.example.cybersos.security.engine.ThreatLevel
import com.example.cybersos.security.engine.ThreatResult
import com.example.cybersos.security.engine.ThreatSourceType
import org.json.JSONArray

@Entity(tableName = "notification_threat_history")
internal data class NotificationThreatEntity(
    @PrimaryKey val id: String,
    val packageName: String,
    val threatLevel: String,
    val analysisStatus: String,
    val reasonsJson: String,
    val recommendedAction: String,
    val timestampMillis: Long
) {
    fun toThreatResult(): ThreatResult = ThreatResult(
        threatLevel = try { ThreatLevel.valueOf(threatLevel) } catch (_: Exception) { ThreatLevel.UNKNOWN },
        reasons = decodeReasons(reasonsJson),
        recommendedAction = recommendedAction,
        sourceType = ThreatSourceType.NOTIFICATION,
        analysisStatus = try { AnalysisStatus.valueOf(analysisStatus) } catch (_: Exception) { AnalysisStatus.ANALYZED }
    )

    companion object {
        fun fromThreatResult(id: String, packageName: String, result: ThreatResult, timestampMillis: Long): NotificationThreatEntity =
            NotificationThreatEntity(
                id = id,
                packageName = packageName,
                threatLevel = result.threatLevel.name,
                analysisStatus = result.analysisStatus.name,
                reasonsJson = JSONArray(result.reasons).toString(),
                recommendedAction = result.recommendedAction,
                timestampMillis = timestampMillis
            )

        private fun decodeReasons(jsonStr: String): List<String> {
            val list = mutableListOf<String>()
            try {
                val arr = JSONArray(jsonStr)
                for (i in 0 until arr.length()) {
                    list.add(arr.getString(i))
                }
            } catch (_: Exception) {}
            return list
        }
    }
}
