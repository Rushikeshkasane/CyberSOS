package com.example.cybersos.appscanner

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface AppScanDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(entity: AppScanEntity): Long

    @Query("SELECT * FROM app_scan_history ORDER BY scannedAtMillis DESC")
    fun getAllNewestFirst(): List<AppScanEntity>

    @Query("SELECT * FROM app_scan_history WHERE id = :id LIMIT 1")
    fun getById(id: String): AppScanEntity?

    @Query("SELECT COUNT(*) FROM app_scan_history")
    fun countAll(): Int

    @Query("DELETE FROM app_scan_history WHERE id = :id")
    fun deleteById(id: String): Int

    @Query("DELETE FROM app_scan_history")
    fun clearAll(): Int
}
