package com.example.cybersos

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cybersos.browsermonitor.BrowserDomainThreatEntity
import com.example.cybersos.browsermonitor.DomainAnalysisSource
import com.example.cybersos.browsermonitor.DomainRiskLevel
import com.example.cybersos.browsermonitor.DomainThreatAnalyzer
import com.example.cybersos.urlscanner.repository.UrlHistoryDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrowserThreatDatabaseTest {
    private lateinit var database: UrlHistoryDatabase
    private val migrationDbName = "test_url_history_migration.db"

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(migrationDbName)
        database = Room.inMemoryDatabaseBuilder(context, UrlHistoryDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(migrationDbName)
    }

    @Test
    fun insertRetrieveUpdateDeleteAndOrderNewestFirst() {
        val dao = database.browserDomainThreatDao()

        val first = BrowserDomainThreatEntity.fromAnalysis(
            id = "d1",
            result = DomainThreatAnalyzer.analyze("www.google.com", nowMillis = 100L)
        )
        val second = BrowserDomainThreatEntity.fromAnalysis(
            id = "d2",
            result = DomainThreatAnalyzer.analyze("paypa1-login.xyz", nowMillis = 500L)
        )
        dao.insert(first)
        dao.insert(second)

        val all = dao.getAllNewestFirst()
        assertEquals(2, all.size)
        assertEquals("d2", all[0].id)
        assertEquals("d1", all[1].id)
        assertEquals(DomainRiskLevel.HIGH_RISK.name, all[0].riskLevel)
        assertEquals(DomainAnalysisSource.LOCAL_RULE_BASED.name, all[0].analysisSource)

        val updated = all[0].copy(hitCount = 3)
        assertEquals(1, dao.update(updated))
        assertEquals(3, dao.getById("d2")?.hitCount)

        assertEquals(1, dao.deleteById("d1"))
        assertNull(dao.getById("d1"))
        assertEquals(1, dao.countAll())
    }

    @Test
    fun migrationFromVersion1ToVersion2PreservesUrlHistoryAndAddsDomainTable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        // 1. Create authentic v1 SQLite database matching UrlHistoryDatabase version 1
        val v1Helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(migrationDbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `url_scan_history` (
                                `id` TEXT NOT NULL,
                                `url` TEXT NOT NULL,
                                `domain` TEXT NOT NULL,
                                `riskScore` INTEGER NOT NULL,
                                `riskLevel` TEXT NOT NULL,
                                `indicatorsJson` TEXT NOT NULL,
                                `recommendationsJson` TEXT NOT NULL,
                                `analysisJson` TEXT NOT NULL,
                                `scannedAtMillis` INTEGER NOT NULL,
                                PRIMARY KEY(`id`)
                            )
                            """.trimIndent()
                        )
                        val values = ContentValues().apply {
                            put("id", "legacy-url-1")
                            put("url", "https://example.org/test")
                            put("domain", "example.org")
                            put("riskScore", 10)
                            put("riskLevel", "LOW")
                            put("indicatorsJson", "[]")
                            put("recommendationsJson", "[]")
                            put("analysisJson", "{}")
                            put("scannedAtMillis", 123456L)
                        }
                        db.insert("url_scan_history", SQLiteDatabase.CONFLICT_ABORT, values)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        v1Helper.writableDatabase.close()
        v1Helper.close()

        // 2. Open with Room v2 and MIGRATION_1_2 (Room validates full schema!)
        val migratedDb = Room.databaseBuilder(context, UrlHistoryDatabase::class.java, migrationDbName)
            .addMigrations(UrlHistoryDatabase.MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()

        try {
            val urlEntries = migratedDb.historyDao().getAllNewestFirst()
            assertEquals(1, urlEntries.size)
            assertEquals("legacy-url-1", urlEntries.single().id)
            assertEquals("https://example.org/test", urlEntries.single().url)
            assertEquals(123456L, urlEntries.single().scannedAtMillis)

            val domainEntity = BrowserDomainThreatEntity.fromAnalysis(
                id = "migrated-domain-1",
                result = DomainThreatAnalyzer.analyze("sbi-kyc-update.xyz", nowMillis = 999L)
            )
            migratedDb.browserDomainThreatDao().insert(domainEntity)
            val savedDomain = migratedDb.browserDomainThreatDao().getById("migrated-domain-1")
            assertNotNull(savedDomain)
            assertTrue(savedDomain!!.domain == "sbi-kyc-update.xyz")
        } finally {
            migratedDb.close()
        }
    }
}
