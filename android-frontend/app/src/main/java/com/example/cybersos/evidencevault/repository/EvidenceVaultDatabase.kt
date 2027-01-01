package com.example.cybersos.evidencevault.repository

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
import com.example.cybersos.evidencevault.model.CustodyActionType
import com.example.cybersos.evidencevault.model.CustodyEvent
import com.example.cybersos.evidencevault.model.EvidenceFileType
import com.example.cybersos.evidencevault.model.EvidenceRecord
import com.example.cybersos.evidencevault.model.IncidentRecord
import com.example.cybersos.evidencevault.model.VerificationStatus

@Entity(tableName = "ev_evidence")
data class EvidenceEntity(
    @PrimaryKey val evidenceId: String,
    val title: String = "",
    val incidentId: String?,
    val originalFileName: String,
    val mimeType: String,
    val fileType: String,
    val fileSizeBytes: Long,
    val collectedAtMillis: Long,
    val sha256Hash: String,
    val source: String,
    val description: String,
    val storedFilePath: String,
    val sourceUri: String?,
    val verificationStatus: String,
    val lastVerifiedAtMillis: Long?,
    val lastCalculatedHash: String?
) {
    fun toModel(): EvidenceRecord = EvidenceRecord(
        evidenceId = evidenceId,
        title = title,
        incidentId = incidentId,
        originalFileName = originalFileName,
        mimeType = mimeType,
        fileType = EvidenceFileType.fromNameOrDefault(fileType),
        fileSizeBytes = fileSizeBytes,
        collectedAtMillis = collectedAtMillis,
        sha256Hash = sha256Hash,
        source = source,
        description = description,
        storedFilePath = storedFilePath,
        sourceUri = sourceUri,
        verificationStatus = VerificationStatus.fromNameOrDefault(verificationStatus),
        lastVerifiedAtMillis = lastVerifiedAtMillis,
        lastCalculatedHash = lastCalculatedHash,
        isLocalOnly = true
    )

    companion object {
        fun fromModel(record: EvidenceRecord): EvidenceEntity = EvidenceEntity(
            evidenceId = record.evidenceId,
            title = record.title,
            incidentId = record.incidentId,
            originalFileName = record.originalFileName,
            mimeType = record.mimeType,
            fileType = record.fileType.name,
            fileSizeBytes = record.fileSizeBytes,
            collectedAtMillis = record.collectedAtMillis,
            sha256Hash = record.sha256Hash,
            source = record.source,
            description = record.description,
            storedFilePath = record.storedFilePath,
            sourceUri = record.sourceUri,
            verificationStatus = record.verificationStatus.name,
            lastVerifiedAtMillis = record.lastVerifiedAtMillis,
            lastCalculatedHash = record.lastCalculatedHash
        )
    }
}

@Entity(tableName = "ev_incidents")
data class IncidentEntity(
    @PrimaryKey val incidentId: String,
    val title: String,
    val description: String,
    val incidentDateMillis: Long,
    val createdAtMillis: Long
) {
    fun toModel(): IncidentRecord = IncidentRecord(
        incidentId = incidentId,
        title = title,
        description = description,
        incidentDateMillis = incidentDateMillis,
        createdAtMillis = createdAtMillis
    )

    companion object {
        fun fromModel(record: IncidentRecord): IncidentEntity = IncidentEntity(
            incidentId = record.incidentId,
            title = record.title,
            description = record.description,
            incidentDateMillis = record.incidentDateMillis,
            createdAtMillis = record.createdAtMillis
        )
    }
}

@Entity(tableName = "ev_custody_events")
data class CustodyEventEntity(
    @PrimaryKey val eventId: String,
    val evidenceId: String,
    val action: String,
    val actor: String,
    val timestampMillis: Long,
    val details: String,
    val previousRecordHash: String?,
    val isSampleData: Boolean
) {
    fun toModel(): CustodyEvent = CustodyEvent(
        eventId = eventId,
        evidenceId = evidenceId,
        action = CustodyActionType.fromNameOrDefault(action),
        actor = actor,
        timestampMillis = timestampMillis,
        details = details,
        previousRecordHash = previousRecordHash,
        isSampleData = isSampleData
    )

    companion object {
        fun fromModel(event: CustodyEvent): CustodyEventEntity = CustodyEventEntity(
            eventId = event.eventId,
            evidenceId = event.evidenceId,
            action = event.action.name,
            actor = event.actor,
            timestampMillis = event.timestampMillis,
            details = event.details,
            previousRecordHash = event.previousRecordHash,
            isSampleData = event.isSampleData
        )
    }
}

@Dao
interface EvidenceDao {
    @Query("SELECT * FROM ev_evidence ORDER BY collectedAtMillis DESC")
    fun getAllNewestFirst(): List<EvidenceEntity>

    @Query("SELECT * FROM ev_evidence WHERE evidenceId = :evidenceId LIMIT 1")
    fun getById(evidenceId: String): EvidenceEntity?

    @Query("SELECT * FROM ev_evidence WHERE incidentId = :incidentId ORDER BY collectedAtMillis DESC")
    fun getByIncidentId(incidentId: String): List<EvidenceEntity>

    @Query("SELECT COUNT(*) FROM ev_evidence")
    fun countAll(): Int

    @Query("SELECT COUNT(*) FROM ev_evidence WHERE incidentId = :incidentId")
    fun countByIncident(incidentId: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    fun insert(entity: EvidenceEntity)

    @Query(
        "UPDATE ev_evidence SET verificationStatus = :status, " +
            "lastVerifiedAtMillis = :checkedAtMillis, " +
            "lastCalculatedHash = :calculatedHash " +
            "WHERE evidenceId = :evidenceId"
    )
    fun updateVerification(
        evidenceId: String,
        status: String,
        checkedAtMillis: Long,
        calculatedHash: String?
    )

    @Query("UPDATE ev_evidence SET incidentId = :incidentId WHERE evidenceId = :evidenceId")
    fun updateIncidentAssociation(evidenceId: String, incidentId: String?)

    @Query("UPDATE ev_evidence SET title = :title, description = :description WHERE evidenceId = :evidenceId")
    fun updateDetails(evidenceId: String, title: String, description: String)

    @Query("DELETE FROM ev_evidence WHERE evidenceId = :evidenceId")
    fun deleteById(evidenceId: String): Int
}

@Dao
interface IncidentDao {
    @Query("SELECT * FROM ev_incidents ORDER BY createdAtMillis DESC")
    fun getAllNewestFirst(): List<IncidentEntity>

    @Query("SELECT * FROM ev_incidents WHERE incidentId = :incidentId LIMIT 1")
    fun getById(incidentId: String): IncidentEntity?

    @Query("SELECT COUNT(*) FROM ev_incidents")
    fun countAll(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    fun insert(entity: IncidentEntity)
}

@Dao
interface CustodyEventDao {
    @Query("SELECT * FROM ev_custody_events ORDER BY timestampMillis DESC")
    fun getAllNewestFirst(): List<CustodyEventEntity>

    @Query("SELECT * FROM ev_custody_events WHERE evidenceId = :evidenceId ORDER BY timestampMillis DESC")
    fun getByEvidenceId(evidenceId: String): List<CustodyEventEntity>

    @Query("SELECT * FROM ev_custody_events ORDER BY timestampMillis DESC LIMIT 1")
    fun getLatest(): CustodyEventEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    fun insert(entity: CustodyEventEntity)
}

@Database(
    entities = [
        EvidenceEntity::class,
        IncidentEntity::class,
        CustodyEventEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class EvidenceVaultDatabase : RoomDatabase() {
    abstract fun evidenceDao(): EvidenceDao
    abstract fun incidentDao(): IncidentDao
    abstract fun custodyEventDao(): CustodyEventDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE ev_evidence ADD COLUMN title TEXT NOT NULL DEFAULT ''")
            }
        }

        @Volatile
        private var instance: EvidenceVaultDatabase? = null

        fun getInstance(context: Context): EvidenceVaultDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    EvidenceVaultDatabase::class.java,
                    "cybersos_evidence_vault.db"
                ).addMigrations(MIGRATION_1_2).build().also { instance = it }
            }
    }
}
