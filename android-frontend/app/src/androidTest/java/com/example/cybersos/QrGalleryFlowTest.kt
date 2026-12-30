package com.example.cybersos

import android.app.Activity
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QrGalleryFlowTest {
    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun galleryQrDecodesAnalyzesSavesAndOpensDetailsOffline() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName,
            android.Manifest.permission.CAMERA
        )
        val database = Room.databaseBuilder(
            context,
            QrHistoryDatabase::class.java,
            HISTORY_DATABASE_NAME
        ).allowMainThreadQueries().build()
        val imageUri = publishAssetImage("qr-http-low.png", "cybersos-qr-low.png")
        val scenario = ActivityScenario.launch(QRScannerActivity::class.java)

        try {
            database.historyDao().clearAll()
            scenario.onActivity { activity ->
                activity.findViewById<android.view.View>(R.id.btnQrGallery).performClick()
            }
            choosePickerImage(instrumentation, "cybersos-qr-low.png")

            val scanner = awaitResumedActivity<QRScannerActivity>(instrumentation)
            instrumentation.runOnMainSync {
                assertEquals(
                    context.getString(R.string.qr_image_selected),
                    scanner.findViewById<TextView>(R.id.tvQrCameraStatus).text.toString()
                )
                scanner.findViewById<android.view.View>(R.id.btnQrStart).performClick()
            }

            val result = awaitResumedActivity<QRResultActivity>(instrumentation)
            instrumentation.runOnMainSync {
                assertEquals(
                    "http://a.co",
                    result.findViewById<TextView>(R.id.tvQrDecodedContent).text.toString()
                )
                assertEquals("10", result.findViewById<TextView>(R.id.tvQrRiskScore).text.toString())
                assertTrue(
                    result.findViewById<TextView>(R.id.tvQrRiskReasons).text
                        .contains("HTTP")
                )
                assertTrue(
                    result.findViewById<TextView>(R.id.tvQrRecommendedAction).text
                        .contains("HTTPS")
                )
            }

            waitForHistoryEntry(database, "http://a.co")
            assertEquals(
                1,
                database.historyDao().getAllNewestFirst().count { it.payload == "http://a.co" }
            )

            instrumentation.runOnMainSync {
                result.findViewById<android.view.View>(R.id.btnQrViewDetails).performClick()
            }
            val details = awaitResumedActivity<QRDetailsActivity>(instrumentation)
            instrumentation.runOnMainSync {
                assertEquals(
                    "http://a.co",
                    details.findViewById<TextView>(R.id.tvQrDetailsContent).text.toString()
                )
            }

            instrumentation.runOnMainSync {
                details.findViewById<android.view.View>(R.id.qrNavHistory).performClick()
            }
            val history = awaitResumedActivity<QRHistoryActivity>(instrumentation)
            val historyItem = waitForHistoryItem(history, instrumentation)
            instrumentation.runOnMainSync {
                assertEquals(
                    "http://a.co",
                    historyItem.findViewById<TextView>(R.id.tvQrHistoryItemPayload).text.toString()
                )
                historyItem.findViewById<android.view.View>(R.id.btnQrHistoryViewDetails).performClick()
            }

            val historyDetails = awaitResumedActivity<QRDetailsActivity>(instrumentation)
            instrumentation.runOnMainSync {
                assertEquals(
                    "http://a.co",
                    historyDetails.findViewById<TextView>(R.id.tvQrDetailsContent).text.toString()
                )
            }
        } finally {
            scenario.close()
            context.contentResolver.delete(imageUri, null, null)
            database.close()
        }
    }

    @Test
    fun galleryImageWithoutQrShowsNoCodeFeedback() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName,
            android.Manifest.permission.CAMERA
        )
        val imageUri = publishBlankImage()
        val scenario = ActivityScenario.launch(QRScannerActivity::class.java)

        try {
            scenario.onActivity { activity ->
                activity.findViewById<android.view.View>(R.id.btnQrGallery).performClick()
            }
            choosePickerImage(instrumentation, "cybersos-no-qr.png")

            val scanner = awaitResumedActivity<QRScannerActivity>(instrumentation)
            instrumentation.runOnMainSync {
                scanner.findViewById<android.view.View>(R.id.btnQrStart).performClick()
            }
            val deadline = System.currentTimeMillis() + 15_000L
            var messageShown = false
            while (!messageShown && System.currentTimeMillis() < deadline) {
                instrumentation.waitForIdleSync()
                messageShown = findNode(
                    instrumentation.uiAutomation.rootInActiveWindow,
                    context.getString(R.string.qr_no_code_found)
                ) != null
                if (!messageShown) Thread.sleep(250L)
            }
            assertTrue("No-code feedback was not shown for a gallery image without a QR.", messageShown)
        } finally {
            scenario.close()
            context.contentResolver.delete(imageUri, null, null)
        }
    }

    private fun publishAssetImage(assetName: String, displayName: String): Uri =
        publishImage(displayName) { output ->
            InstrumentationRegistry.getInstrumentation().context.assets.open(assetName).use {
                it.copyTo(output)
            }
        }

    private fun publishBlankImage(): Uri = publishImage("cybersos-no-qr.png") { output ->
        val bitmap = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.WHITE)
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
        } finally {
            bitmap.recycle()
        }
    }

    private fun publishImage(displayName: String, writeImage: (java.io.OutputStream) -> Unit): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(
                MediaStore.Images.Media.RELATIVE_PATH,
                "${Environment.DIRECTORY_PICTURES}/CyberSOSTests"
            )
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            values
        ) ?: throw AssertionError("Could not publish test image to MediaStore.")
        try {
            context.contentResolver.openOutputStream(uri).use { output ->
                checkNotNull(output) { "Could not write test image." }
                writeImage(output)
            }
            context.contentResolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
                null,
                null
            )
            return uri
        } catch (error: Exception) {
            context.contentResolver.delete(uri, null, null)
            throw error
        }
    }

    private fun choosePickerImage(
        instrumentation: android.app.Instrumentation,
        fileName: String
    ) {
        val deadline = System.currentTimeMillis() + 15_000L
        while (System.currentTimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            val root = instrumentation.uiAutomation.rootInActiveWindow
            val target = findNode(root, fileName)
            if (target != null) {
                var candidate: AccessibilityNodeInfo? = target
                while (candidate != null) {
                    if (candidate.isClickable &&
                        candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    ) {
                        return
                    }
                    candidate = candidate.parent
                }
                if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            }
            Thread.sleep(250L)
        }
        throw AssertionError("Gallery picker did not expose '$fileName'.")
    }

    private fun findNode(
        node: AccessibilityNodeInfo?,
        text: String
    ): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.contains(text, ignoreCase = true) == true ||
            node.contentDescription?.contains(text, ignoreCase = true) == true
        ) {
            return node
        }
        for (index in 0 until node.childCount) {
            findNode(node.getChild(index), text)?.let { return it }
        }
        return null
    }

    private inline fun <reified T : Activity> awaitResumedActivity(
        instrumentation: android.app.Instrumentation
    ): T {
        val deadline = System.currentTimeMillis() + 15_000L
        var activity: T? = null
        while (activity == null && System.currentTimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                activity = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<T>()
                    .firstOrNull()
            }
            if (activity == null) Thread.sleep(250L)
        }
        return checkNotNull(activity) { "No resumed ${T::class.java.simpleName} appeared." }
    }

    private fun waitForHistoryEntry(database: QrHistoryDatabase, payload: String) {
        val deadline = System.currentTimeMillis() + 15_000L
        while (System.currentTimeMillis() < deadline) {
            if (database.historyDao().getAllNewestFirst().any { it.payload == payload }) return
            Thread.sleep(250L)
        }
        assertNotNull(database.historyDao().getAllNewestFirst().firstOrNull { it.payload == payload })
    }

    private fun waitForHistoryItem(
        activity: QRHistoryActivity,
        instrumentation: android.app.Instrumentation
    ): android.view.View {
        val deadline = System.currentTimeMillis() + 15_000L
        var item: android.view.View? = null
        while (item == null && System.currentTimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                val list = activity.findViewById<android.view.ViewGroup>(R.id.qrHistoryList)
                if (list.childCount > 0) item = list.getChildAt(0)
            }
            if (item == null) Thread.sleep(250L)
        }
        return checkNotNull(item) { "The saved QR scan did not appear in history." }
    }

    private companion object {
        const val HISTORY_DATABASE_NAME = "cybersos_qr_history.db"
    }
}
