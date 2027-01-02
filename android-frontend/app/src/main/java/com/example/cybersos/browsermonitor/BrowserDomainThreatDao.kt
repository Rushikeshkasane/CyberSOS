package com.example.cybersos.browsermonitor

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update

data class BrowserThreatStats(
    val totalAnalyzed: Int,
    val suspiciousCount: Int,
    val highRiskCount: Int
)

@Dao
interface BrowserDomainThreatDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(entity: BrowserDomainThreatEntity): Long

    @Update
    fun update(entity: BrowserDomainThreatEntity): Int

    @Query("SELECT * FROM browser_domain_threats ORDER BY timestampMillis DESC")
    fun getAllNewestFirst(): List<BrowserDomainThreatEntity>

    @Query("SELECT * FROM browser_domain_threats ORDER BY timestampMillis DESC LIMIT :limit")
    fun getRecent(limit: Int): List<BrowserDomainThreatEntity>

    @Query("SELECT * FROM browser_domain_threats WHERE id = :id LIMIT 1")
    fun getById(id: String): BrowserDomainThreatEntity?

    @Query(
        "SELECT * FROM browser_domain_threats " +
            "WHERE domain = :domain AND timestampMillis >= :sinceMillis " +
            "ORDER BY timestampMillis DESC LIMIT 1"
    )
    fun findRecentByDomain(domain: String, sinceMillis: Long): BrowserDomainThreatEntity?

    @Query("SELECT COUNT(*) FROM browser_domain_threats")
    fun countAll(): Int

    @Query("SELECT COUNT(*) FROM browser_domain_threats WHERE riskLevel = :level")
    fun countByRiskLevel(level: String): Int

    @Query("DELETE FROM browser_domain_threats WHERE id = :id")
    fun deleteById(id: String): Int

    @Query("DELETE FROM browser_domain_threats")
    fun clearAll(): Int
}
