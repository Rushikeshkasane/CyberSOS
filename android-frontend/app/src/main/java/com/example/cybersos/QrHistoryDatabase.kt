package com.example.cybersos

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

@Entity(tableName = "qr_scan_history")
internal data class QrHistoryEntity(
    @PrimaryKey val id: String,
    val payload: String,
    val payloadType: String,
    val riskScore: Int,
    val riskLevel: String,
    val indicatorsJson: String,
    val recommendationsJson: String,
    val analysisJson: String,
    val scannedAtMillis: Long
) {
    fun toHistoryEntry(): QrHistoryEntry =
        QrHistoryEntry(
            id = id,
            analysis = QrHistoryAnalysisCodec.decode(analysisJson),
            scannedAtMillis = scannedAtMillis
        )

    companion object {
        fun fromAnalysis(
            eventId: String,
            analysis: QrContentAnalysis,
            scannedAtMillis: Long
        ): QrHistoryEntity =
            QrHistoryEntity(
                id = eventId,
                payload = analysis.originalPayload,
                payloadType = analysis.payloadType.name,
                riskScore = analysis.riskAssessment.score,
                riskLevel = analysis.riskAssessment.level.name,
                indicatorsJson = QrHistoryAnalysisCodec.encodeStringList(
                    analysis.suspiciousIndicators
                ),
                recommendationsJson = QrHistoryAnalysisCodec.encodeStringList(
                    analysis.riskAssessment.recommendations
                ),
                analysisJson = QrHistoryAnalysisCodec.encode(analysis),
                scannedAtMillis = scannedAtMillis
            )
    }
}

@Dao
internal interface QrHistoryDao {
    @Query("SELECT * FROM qr_scan_history ORDER BY scannedAtMillis DESC")
    fun getAllNewestFirst(): List<QrHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(entity: QrHistoryEntity): Long

    @Query("DELETE FROM qr_scan_history WHERE id = :entryId")
    fun delete(entryId: String): Int

    @Query("DELETE FROM qr_scan_history")
    fun clearAll(): Int
}

@Database(entities = [QrHistoryEntity::class], version = 1, exportSchema = false)
internal abstract class QrHistoryDatabase : RoomDatabase() {
    abstract fun historyDao(): QrHistoryDao

    companion object {
        @Volatile
        private var instance: QrHistoryDatabase? = null

        fun getInstance(context: Context): QrHistoryDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    QrHistoryDatabase::class.java,
                    "cybersos_qr_history.db"
                ).build().also { instance = it }
            }
    }
}
