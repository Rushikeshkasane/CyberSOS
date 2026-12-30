package com.example.cybersos

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QrHistoryDatabaseTest {
    private lateinit var database: QrHistoryDatabase

    @Before
    fun createDatabase() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, QrHistoryDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun repeatedInsertForOneScanEventCreatesOneRetrievableHistoryEntry() {
        val analysis = QrContentAnalyzer.analyze("https://example.com/qr")
        val entity = QrHistoryEntity.fromAnalysis("single-scan-event", analysis, 100L)

        assertNotEquals(-1L, database.historyDao().insert(entity))
        assertEquals(
            -1L,
            database.historyDao().insert(entity.copy(scannedAtMillis = 200L))
        )

        val entries = database.historyDao().getAllNewestFirst()
        assertEquals(1, entries.size)
        assertEquals(100L, entries.single().scannedAtMillis)
        assertEquals(analysis, entries.single().toHistoryEntry().analysis)
    }
}
