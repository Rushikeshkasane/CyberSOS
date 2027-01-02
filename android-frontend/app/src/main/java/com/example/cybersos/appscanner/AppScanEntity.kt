package com.example.cybersos.appscanner

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import org.json.JSONArray
import org.json.JSONObject

/**
 * Room entity storing local App Safety Scanner results inside the existing
 * [com.example.cybersos.urlscanner.repository.UrlHistoryDatabase].
 *
 * Never stores raw APK bytes, personal data, or authentication data.
 */
@Entity(
    tableName = "app_scan_history",
    indices = [
        Index(value = ["scannedAtMillis"]),
        Index(value = ["packageName"]),
        Index(value = ["riskLevel"]),
        Index(value = ["scanType"])
    ]
)
data class AppScanEntity(
    @PrimaryKey val id: String,
    val appName: String,
    val packageName: String,
    val versionName: String?,
    val versionCode: Long?,
    val scanType: String,
    val riskLevel: String,
    val riskScore: Int?,
    val analysisStatus: String,
    val findingsJson: String,
    val recommendationsJson: String,
    val declaredPermissionsJson: String,
    val grantedPermissionsJson: String,
    val accessibilityServicesJson: String,
    val notificationServicesJson: String,
    val scannedAtMillis: Long
) {
    fun toScanResult(): AppScanResult {
        val parsedScanType = safeEnum(scanType, AppScanType.INSTALLED_APP)
        val parsedRisk = safeEnum(riskLevel, AppRiskLevel.UNKNOWN)
        val parsedStatus = safeEnum(analysisStatus, AppAnalysisStatus.INCOMPLETE)

        return AppScanResult(
            appName = appName,
            packageName = packageName,
            versionName = versionName,
            versionCode = versionCode,
            scanType = parsedScanType,
            riskLevel = parsedRisk,
            riskScore = riskScore,
            analysisStatus = parsedStatus,
            findings = decodeFindings(findingsJson),
            recommendations = decodeStringList(recommendationsJson),
            declaredSensitivePermissions = decodeStringList(declaredPermissionsJson),
            grantedSensitivePermissions = decodeStringList(grantedPermissionsJson),
            accessibilityServicesDeclared = decodeStringList(accessibilityServicesJson),
            notificationListenerServicesDeclared = decodeStringList(notificationServicesJson),
            scannedAtMillis = scannedAtMillis
        )
    }

    companion object {
        fun fromResult(id: String, result: AppScanResult): AppScanEntity = AppScanEntity(
            id = id,
            appName = result.appName,
            packageName = result.packageName,
            versionName = result.versionName,
            versionCode = result.versionCode,
            scanType = result.scanType.name,
            riskLevel = result.riskLevel.name,
            riskScore = result.riskScore,
            analysisStatus = result.analysisStatus.name,
            findingsJson = encodeFindings(result.findings),
            recommendationsJson = JSONArray(result.recommendations).toString(),
            declaredPermissionsJson = JSONArray(result.declaredSensitivePermissions).toString(),
            grantedPermissionsJson = JSONArray(result.grantedSensitivePermissions).toString(),
            accessibilityServicesJson = JSONArray(result.accessibilityServicesDeclared).toString(),
            notificationServicesJson = JSONArray(result.notificationListenerServicesDeclared).toString(),
            scannedAtMillis = result.scannedAtMillis
        )

        private fun encodeFindings(findings: List<AppFinding>): String {
            val array = JSONArray()
            findings.forEach { finding ->
                array.put(
                    JSONObject().apply {
                        put("id", finding.id)
                        put("title", finding.title)
                        put("indicator", finding.indicator)
                        put("explanation", finding.explanation)
                        put("severity", finding.severity.name)
                        put("recommendation", finding.recommendation)
                        put("weight", finding.weight)
                    }
                )
            }
            return array.toString()
        }

        private fun decodeFindings(json: String): List<AppFinding> = try {
            val array = JSONArray(json)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(
                        AppFinding(
                            id = obj.optString("id", "finding_$i"),
                            title = obj.optString("title", "Security indicator"),
                            indicator = obj.optString("indicator", ""),
                            explanation = obj.optString("explanation", ""),
                            severity = safeEnum(obj.optString("severity"), FindingSeverity.INFO),
                            recommendation = obj.optString("recommendation", ""),
                            weight = obj.optInt("weight", 0)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }

        private fun decodeStringList(json: String): List<String> = try {
            val array = JSONArray(json)
            buildList {
                for (i in 0 until array.length()) {
                    add(array.getString(i))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }

        private inline fun <reified T : Enum<T>> safeEnum(name: String, fallback: T): T = try {
            enumValueOf<T>(name)
        } catch (_: IllegalArgumentException) {
            fallback
        }
    }
}
