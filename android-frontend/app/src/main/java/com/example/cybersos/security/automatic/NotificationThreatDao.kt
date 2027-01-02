package com.example.cybersos.security.automatic

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
internal interface NotificationThreatDao {
    @Query("SELECT * FROM notification_threat_history ORDER BY timestampMillis DESC")
    fun getAllNewestFirst(): List<NotificationThreatEntity>

    @Query("SELECT * FROM notification_threat_history WHERE id = :id LIMIT 1")
    fun getById(id: String): NotificationThreatEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(entity: NotificationThreatEntity): Long

    @Query("DELETE FROM notification_threat_history WHERE id = :id")
    fun delete(id: String): Int

    @Query("DELETE FROM notification_threat_history")
    fun clearAll(): Int
}
