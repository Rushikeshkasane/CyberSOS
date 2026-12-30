package com.example.cybersos

import android.app.Activity
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.assertSame
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QrBottomNavigationTest {
    @Test
    fun bottomTabsNavigateAndReuseExistingDashboardActivity() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var originalDashboard: QRDashboardActivity? = null

        ActivityScenario.launch(QRDashboardActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                originalDashboard = activity
                activity.findViewById<View>(R.id.qrNavHistory).performClick()
            }

            val history = awaitResumedActivity<QRHistoryActivity>(instrumentation)
            instrumentation.runOnMainSync {
                history.findViewById<View>(R.id.qrNavSettings).performClick()
            }

            val settings = awaitResumedActivity<QRScannerSettingsActivity>(instrumentation)
            instrumentation.runOnMainSync {
                settings.findViewById<View>(R.id.qrNavHome).performClick()
            }

            val restoredDashboard = awaitResumedActivity<QRDashboardActivity>(instrumentation)
            assertSame(originalDashboard, restoredDashboard)
            instrumentation.runOnMainSync {
                restoredDashboard.findViewById<View>(R.id.qrNavScan).performClick()
            }
            awaitResumedActivity<QRScannerActivity>(instrumentation)
            var resumedScannerCount = 0
            instrumentation.runOnMainSync {
                resumedScannerCount = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<QRScannerActivity>()
                    .size
            }
            assertEquals(1, resumedScannerCount)
        }
    }

    private inline fun <reified T : Activity> awaitResumedActivity(
        instrumentation: android.app.Instrumentation
    ): T {
        val deadline = System.currentTimeMillis() + 10_000L
        var activity: T? = null
        while (activity == null && System.currentTimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                activity = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<T>()
                    .firstOrNull()
            }
            if (activity == null) Thread.sleep(100L)
        }
        return checkNotNull(activity) { "No resumed ${T::class.java.simpleName} appeared." }
    }
}
