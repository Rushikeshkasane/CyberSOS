package com.example.cybersos

import android.Manifest
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QrScannerCameraTest {
    @Test
    fun scannerOpensLiveCameraPreview() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName,
            Manifest.permission.CAMERA
        )

        ActivityScenario.launch(QRScannerActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.findViewById<View>(R.id.qrCameraContainer).performClick()
            }

            var previewVisible = false
            val timeoutAt = System.currentTimeMillis() + 15_000L
            while (!previewVisible && System.currentTimeMillis() < timeoutAt) {
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    previewVisible =
                        activity.findViewById<View>(R.id.qrCameraPreview).visibility == View.VISIBLE
                }
                if (!previewVisible) Thread.sleep(250L)
            }

            assertTrue("The camera preview did not become visible.", previewVisible)
        }
    }
}
