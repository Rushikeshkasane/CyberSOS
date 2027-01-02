package com.example.cybersos.security.automatic

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [NotificationThreatEntity::class], version = 1, exportSchema = false)
internal abstract class NotificationThreatDatabase : RoomDatabase() {
    abstract fun threatDao(): NotificationThreatDao

    companion object {
        @Volatile
        private var instance: NotificationThreatDatabase? = null

        fun getInstance(context: Context): NotificationThreatDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NotificationThreatDatabase::class.java,
                    "cybersos_notification_threat_history.db"
                ).build().also { instance = it }
            }
    }
}
