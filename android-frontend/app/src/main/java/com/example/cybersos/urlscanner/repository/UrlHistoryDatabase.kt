package com.example.cybersos.urlscanner.repository

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.cybersos.appscanner.AppScanDao
import com.example.cybersos.appscanner.AppScanEntity
import com.example.cybersos.browsermonitor.BrowserDomainThreatDao
import com.example.cybersos.browsermonitor.BrowserDomainThreatEntity
import com.example.cybersos.urlscanner.model.UrlAnalysisResult
import com.example.cybersos.urlscanner.model.UrlHistoryEntry
import com.example.cybersos.urlscanner.model.toBundle
import com.example.cybersos.urlscanner.model.toUrlAnalysisResult
import org.json.JSONArray
import org.json.JSONObject

@Entity(tableName = "url_scan_history")
data class UrlHistoryEntity(
    @PrimaryKey val id: String,
    val url: String,
    val domain: String,
    val riskScore: Int,
    val riskLevel: String,
    val indicatorsJson: String,
    val recommendationsJson: String,
    val analysisJson: String,
    val scannedAtMillis: Long
) {
    fun toHistoryEntry(): UrlHistoryEntry {
        val analysis = decodeAnalysis(analysisJson, url, domain, riskScore, riskLevel, indicatorsJson, recommendationsJson)
        return UrlHistoryEntry(
            id = id,
            analysis = analysis,
            scannedAtMillis = scannedAtMillis
        )
    }

    companion object {
        fun fromAnalysis(
            eventId: String,
            analysis: UrlAnalysisResult,
            scannedAtMillis: Long
        ): UrlHistoryEntity {
            return UrlHistoryEntity(
                id = eventId,
                url = analysis.originalUrl,
                domain = analysis.domain,
                riskScore = analysis.riskAssessment.score,
                riskLevel = analysis.riskAssessment.level.name,
                indicatorsJson = JSONArray(analysis.indicators).toString(),
                recommendationsJson = JSONArray(analysis.riskAssessment.recommendations).toString(),
                analysisJson = encodeAnalysis(analysis),
                scannedAtMillis = scannedAtMillis
            )
        }

        private fun encodeAnalysis(analysis: UrlAnalysisResult): String {
            val json = JSONObject()
            json.put("originalUrl", analysis.originalUrl)
            json.put("normalizedUrl", analysis.normalizedUrl)
            json.put("domain", analysis.domain)
            json.put("hostname", analysis.hostname)
            json.put("scheme", analysis.scheme ?: "")
            json.put("usesIpAddress", analysis.usesIpAddress)
            json.put("isKnownShortener", analysis.isKnownShortener)
            json.put("isPhishingPattern", analysis.isPhishingPattern)
            json.put("isFakeGovernmentOrBank", analysis.isFakeGovernmentOrBank)
            json.put("riskScore", analysis.riskAssessment.score)
            json.put("riskLevel", analysis.riskAssessment.level.name)
            json.put("indicators", JSONArray(analysis.indicators))
            json.put("recommendations", JSONArray(analysis.riskAssessment.recommendations))
            json.put("backendPrediction", analysis.backendPrediction)
            if (analysis.modelScore != null) json.put("modelScore", analysis.modelScore)
            json.put("backendWarning", analysis.backendWarning)
            json.put("backendDisclaimer", analysis.backendDisclaimer)

            val reasonsArray = JSONArray()
            analysis.riskAssessment.reasons.forEach { reason ->
                reasonsArray.put(JSONObject().apply {
                    put("description", reason.description)
                    put("points", reason.points)
                })
            }
            json.put("reasons", reasonsArray)
            return json.toString()
        }

        private fun decodeAnalysis(
            jsonStr: String,
            fallbackUrl: String,
            fallbackDomain: String,
            fallbackScore: Int,
            fallbackLevel: String,
            fallbackIndicators: String,
            fallbackRecommendations: String
        ): UrlAnalysisResult {
            return try {
                val json = JSONObject(jsonStr)
                val originalUrl = json.optString("originalUrl", fallbackUrl)
                val normalizedUrl = json.optString("normalizedUrl", originalUrl)
                val domain = json.optString("domain", fallbackDomain)
                val hostname = json.optString("hostname", domain)
                val scheme = json.optString("scheme").ifBlank { null }
                val usesIpAddress = json.optBoolean("usesIpAddress", false)
                val isKnownShortener = json.optBoolean("isKnownShortener", false)
                val isPhishingPattern = json.optBoolean("isPhishingPattern", false)
                val isFakeGov = json.optBoolean("isFakeGovernmentOrBank", false)

                val riskScore = json.optInt("riskScore", fallbackScore)
                val riskLevelStr = json.optString("riskLevel", fallbackLevel)
                val level = try {
                    com.example.cybersos.urlscanner.model.UrlRiskLevel.valueOf(riskLevelStr)
                } catch (_: Exception) {
                    com.example.cybersos.urlscanner.model.UrlRiskLevel.UNKNOWN
                }

                val indicators = mutableListOf<String>()
                val indArr = json.optJSONArray("indicators")
                if (indArr != null) {
                    for (i in 0 until indArr.length()) {
                        indicators.add(indArr.getString(i))
                    }
                }

                val recommendations = mutableListOf<String>()
                val recArr = json.optJSONArray("recommendations")
                if (recArr != null) {
                    for (i in 0 until recArr.length()) {
                        recommendations.add(recArr.getString(i))
                    }
                }

                val reasons = mutableListOf<com.example.cybersos.urlscanner.model.UrlRiskReason>()
                val reaArr = json.optJSONArray("reasons")
                if (reaArr != null) {
                    for (i in 0 until reaArr.length()) {
                        val obj = reaArr.getJSONObject(i)
                        reasons.add(
                            com.example.cybersos.urlscanner.model.UrlRiskReason(
                                description = obj.getString("description"),
                                points = obj.getInt("points")
                            )
                        )
                    }
                }

                UrlAnalysisResult(
                    originalUrl = originalUrl,
                    normalizedUrl = normalizedUrl,
                    domain = domain,
                    hostname = hostname,
                    scheme = scheme,
                    usesIpAddress = usesIpAddress,
                    isKnownShortener = isKnownShortener,
                    isPhishingPattern = isPhishingPattern,
                    isFakeGovernmentOrBank = isFakeGov,
                    indicators = indicators,
                    riskAssessment = com.example.cybersos.urlscanner.model.UrlRiskAssessment(
                        score = riskScore,
                        level = level,
                        reasons = reasons,
                        recommendations = recommendations,
                        isLimited = level == com.example.cybersos.urlscanner.model.UrlRiskLevel.UNKNOWN
                    ),
                    backendPrediction = json.optString("backendPrediction").ifBlank { null },
                    modelScore = json.optDouble("modelScore").takeIf {
                        json.has("modelScore") && it.isFinite()
                    },
                    backendWarning = json.optString("backendWarning").ifBlank { null },
                    backendDisclaimer = json.optString("backendDisclaimer").ifBlank { null }
                )
            } catch (_: Exception) {
                UrlAnalysisResult(
                    originalUrl = fallbackUrl,
                    normalizedUrl = fallbackUrl,
                    domain = "",
                    hostname = "",
                    scheme = null,
                    usesIpAddress = false,
                    isKnownShortener = false,
                    isPhishingPattern = false,
                    isFakeGovernmentOrBank = false,
                    indicators = emptyList(),
                    riskAssessment = com.example.cybersos.urlscanner.model.UrlRiskAssessment(
                        score = 0,
                        level = com.example.cybersos.urlscanner.model.UrlRiskLevel.UNKNOWN,
                        reasons = emptyList(),
                        recommendations = emptyList(),
                        isLimited = true
                    )
                )
            }
        }
    }
}

@Dao
interface UrlHistoryDao {
    @Query("SELECT * FROM url_scan_history ORDER BY scannedAtMillis DESC")
    fun getAllNewestFirst(): List<UrlHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(entity: UrlHistoryEntity): Long

    @Query("DELETE FROM url_scan_history WHERE id = :entryId")
    fun delete(entryId: String): Int

    @Query("DELETE FROM url_scan_history")
    fun clearAll(): Int
}

@Database(
    entities = [UrlHistoryEntity::class, BrowserDomainThreatEntity::class, AppScanEntity::class],
    version = 3,
    exportSchema = false
)
abstract class UrlHistoryDatabase : RoomDatabase() {
    abstract fun historyDao(): UrlHistoryDao
    abstract fun browserDomainThreatDao(): BrowserDomainThreatDao
    abstract fun appScanDao(): AppScanDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `browser_domain_threats` (
                        `id` TEXT NOT NULL,
                        `domain` TEXT NOT NULL,
                        `queryType` INTEGER NOT NULL,
                        `riskLevel` TEXT NOT NULL,
                        `evidenceStrength` TEXT NOT NULL,
                        `score` INTEGER NOT NULL,
                        `reasonsJson` TEXT NOT NULL,
                        `recommendedAction` TEXT NOT NULL,
                        `analysisSource` TEXT NOT NULL,
                        `timestampMillis` INTEGER NOT NULL,
                        `hitCount` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_browser_domain_threats_timestampMillis` " +
                        "ON `browser_domain_threats` (`timestampMillis`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_browser_domain_threats_domain` " +
                        "ON `browser_domain_threats` (`domain`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_browser_domain_threats_riskLevel` " +
                        "ON `browser_domain_threats` (`riskLevel`)"
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `app_scan_history` (
                        `id` TEXT NOT NULL,
                        `appName` TEXT NOT NULL,
                        `packageName` TEXT NOT NULL,
                        `versionName` TEXT,
                        `versionCode` INTEGER,
                        `scanType` TEXT NOT NULL,
                        `riskLevel` TEXT NOT NULL,
                        `riskScore` INTEGER,
                        `analysisStatus` TEXT NOT NULL,
                        `findingsJson` TEXT NOT NULL,
                        `recommendationsJson` TEXT NOT NULL,
                        `declaredPermissionsJson` TEXT NOT NULL,
                        `grantedPermissionsJson` TEXT NOT NULL,
                        `accessibilityServicesJson` TEXT NOT NULL,
                        `notificationServicesJson` TEXT NOT NULL,
                        `scannedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_app_scan_history_scannedAtMillis` " +
                        "ON `app_scan_history` (`scannedAtMillis`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_app_scan_history_packageName` " +
                        "ON `app_scan_history` (`packageName`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_app_scan_history_riskLevel` " +
                        "ON `app_scan_history` (`riskLevel`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_app_scan_history_scanType` " +
                        "ON `app_scan_history` (`scanType`)"
                )
            }
        }

        @Volatile
        private var instance: UrlHistoryDatabase? = null

        fun getInstance(context: Context): UrlHistoryDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    UrlHistoryDatabase::class.java,
                    "cybersos_url_history.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { instance = it }
            }
    }
}
