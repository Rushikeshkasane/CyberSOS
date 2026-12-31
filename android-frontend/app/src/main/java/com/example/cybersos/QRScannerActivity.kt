package com.example.cybersos

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.TorchState
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class QRScannerActivity : QrThemeActivity() {

    private val navigationGuard = QrNavigationGuard()
    private lateinit var tvCameraStatus: TextView
    private lateinit var tvScannerMessage: TextView
    private lateinit var btnAnalyze: AppCompatButton
    private lateinit var btnGallery: AppCompatButton
    private lateinit var progressAnalyze: ProgressBar
    private lateinit var cameraPreview: PreviewView
    private lateinit var cameraPlaceholderPanel: View
    private lateinit var galleryPreview: ImageView
    private lateinit var scanFrame: View
    private lateinit var flashlightButton: ImageButton

    private var selectedImageUri: Uri? = null
    private var barcodeScanner: BarcodeScanner? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var cameraScanningRequested = false
    private var cameraInitializationInProgress = false
    private var cameraPermissionRequestPending = false
    private var cameraStartGeneration = 0
    private var scannerPreferences = QrScannerPreferences()
    private var scannerPreferencesLoaded = false

    private val imageAnalysisExecutor = Executors.newSingleThreadExecutor()
    private val processingCameraFrame = AtomicBoolean(false)
    private val cameraQrHandled = AtomicBoolean(false)
    private val cameraErrorReported = AtomicBoolean(false)

    private val selectQrImage = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            stopCamera()
            selectedImageUri = uri
            showGalleryPreview(uri)
            btnAnalyze.setText(R.string.qr_scan_selected_image)
            tvScannerMessage.visibility = View.GONE
        }
    }

    private val requestCameraPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        cameraPermissionRequestPending = false
        if (granted) {
            startCamera()
        } else {
            showCameraError(R.string.qr_camera_permission_denied)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_qr_scanner)
        QrBottomNavigation.bind(this, QrBottomTab.SCAN, navigationGuard)

        tvCameraStatus = findViewById(R.id.tvQrCameraStatus)
        tvScannerMessage = findViewById(R.id.tvQrScannerMessage)
        btnAnalyze = findViewById(R.id.btnQrStart)
        btnGallery = findViewById(R.id.btnQrGallery)
        progressAnalyze = findViewById(R.id.progressQrAnalyze)
        cameraPreview = findViewById(R.id.qrCameraPreview)
        cameraPlaceholderPanel = findViewById(R.id.qrCameraPlaceholderPanel)
        galleryPreview = findViewById(R.id.qrGalleryPreview)
        scanFrame = findViewById(R.id.qrScanFrame)
        flashlightButton = findViewById(R.id.btnQrFlashlight)

        selectedImageUri = savedInstanceState
            ?.getString(KEY_SELECTED_IMAGE_URI)
            ?.let(Uri::parse)
        val resumeCamera = savedInstanceState?.getBoolean(KEY_CAMERA_SCANNING) == true
        setFlashlightUi(isOn = false)
        selectedImageUri?.let {
            showGalleryPreview(it)
            btnAnalyze.setText(R.string.qr_scan_selected_image)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                navigateBack()
            }
        })
        findViewById<ImageButton>(R.id.btnQrBack).setOnClickListener { navigateBack() }
        flashlightButton.setOnClickListener { toggleFlashlight() }
        findViewById<View>(R.id.qrCameraContainer).setOnClickListener {
            if (!cameraScanningRequested) requestCameraAndStart()
        }
        btnGallery.setOnClickListener {
            selectQrImage.launch("image/*")
        }
        btnAnalyze.setOnClickListener {
            when {
                cameraPermissionRequestPending -> Unit
                cameraScanningRequested && camera != null ->
                    showScannerStatus(R.string.qr_camera_scanning)
                cameraScanningRequested ->
                    showScannerStatus(R.string.qr_camera_initializing)
                selectedImageUri != null -> analyzeSelectedImage()
                else -> requestCameraAndStart()
            }
        }
        findViewById<TextView>(R.id.btnQrSamplePreview).setOnClickListener {
            navigationGuard.navigate(
                this,
                Intent(this, QRResultActivity::class.java).apply {
                    putExtra(EXTRA_QR_IS_SAMPLE, true)
                    putExtra(EXTRA_QR_CONTENT, getString(R.string.qr_sample_content))
                    putExtra(EXTRA_QR_TYPE, getString(R.string.qr_sample_type))
                }
            )
        }

        lifecycleScope.launch {
            try {
                QrScannerSettingsRepository.getInstance(applicationContext)
                    .preferences.collect { preferences ->
                        val wasLoaded = scannerPreferencesLoaded
                        val oldFlashlightDefault = scannerPreferences.flashlightDefault
                        scannerPreferences = preferences
                        scannerPreferencesLoaded = true

                        if (wasLoaded && oldFlashlightDefault != preferences.flashlightDefault) {
                            camera?.let {
                                applyFlashlightDefault(it, preferences.flashlightDefault)
                            }
                        }

                        if (!wasLoaded && selectedImageUri == null) {
                            when {
                                resumeCamera -> requestCameraAndStart()
                                savedInstanceState == null && preferences.automaticScanning ->
                                    requestCameraAndStart()
                            }
                        }
                    }
            } catch (error: IOException) {
                Log.e(TAG, "Could not read QR scanner preferences", error)
                if (!isFinishing && !isDestroyed) {
                    showMessage(R.string.qr_settings_storage_error)
                    if (resumeCamera && selectedImageUri == null) requestCameraAndStart()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        navigationGuard.reset()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        selectedImageUri?.let { outState.putString(KEY_SELECTED_IMAGE_URI, it.toString()) }
        outState.putBoolean(KEY_CAMERA_SCANNING, cameraScanningRequested)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        cameraScanningRequested = false
        cameraStartGeneration++
        imageAnalysis?.clearAnalyzer()
        cameraProvider?.unbindAll()
        imageAnalysis = null
        camera = null
        barcodeScanner?.close()
        barcodeScanner = null
        imageAnalysisExecutor.shutdown()
        super.onDestroy()
    }

    private fun requestCameraAndStart() {
        if (cameraScanningRequested || cameraPermissionRequestPending) return

        cameraScanningRequested = true
        btnAnalyze.setText(R.string.qr_start_button)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
            return
        }

        tvCameraStatus.setText(R.string.qr_camera_waiting_permission)
        cameraPlaceholderPanel.visibility = View.VISIBLE
        cameraPreview.visibility = View.GONE
        showScannerStatus(R.string.qr_camera_permission_explanation)
        cameraPermissionRequestPending = true
        requestCameraPermission.launch(Manifest.permission.CAMERA)
    }

    private fun startCamera() {
        if (cameraInitializationInProgress || isFinishing || isDestroyed) return
        cameraScanningRequested = true
        selectedImageUri = null
        galleryPreview.setImageDrawable(null)
        galleryPreview.visibility = View.GONE
        scanFrame.visibility = View.VISIBLE
        flashlightButton.visibility = View.VISIBLE
        btnAnalyze.setText(R.string.qr_start_button)
        cameraInitializationInProgress = true
        val generation = ++cameraStartGeneration
        cameraQrHandled.set(false)
        cameraErrorReported.set(false)
        cameraPlaceholderPanel.visibility = View.VISIBLE
        cameraPreview.visibility = View.GONE
        tvCameraStatus.setText(R.string.qr_camera_initializing)
        showScannerStatus(R.string.qr_camera_initializing)

        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            if (generation != cameraStartGeneration) return@addListener
            cameraInitializationInProgress = false
            if (!cameraScanningRequested || isFinishing || isDestroyed) return@addListener

            try {
                val provider = providerFuture.get()
                val previewUseCase = Preview.Builder().build().apply {
                    setSurfaceProvider(cameraPreview.surfaceProvider)
                }
                val analysisUseCase = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { analysis ->
                        analysis.setAnalyzer(imageAnalysisExecutor, ::analyzeCameraFrame)
                    }

                provider.unbindAll()
                cameraProvider = provider
                imageAnalysis = analysisUseCase
                camera = provider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    previewUseCase,
                    analysisUseCase
                )
                cameraPlaceholderPanel.visibility = View.GONE
                cameraPreview.visibility = View.VISIBLE
                camera?.let {
                    observeFlashlightState(it)
                    applyFlashlightDefault(it, scannerPreferences.flashlightDefault)
                }
                showScannerStatus(R.string.qr_camera_ready)
            } catch (error: Exception) {
                Log.e(TAG, "Unable to initialize the camera", error)
                showCameraError(R.string.qr_camera_unavailable)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    @androidx.annotation.OptIn(markerClass = [ExperimentalGetImage::class])
    private fun analyzeCameraFrame(imageProxy: ImageProxy) {
        if (cameraQrHandled.get() ||
            !processingCameraFrame.compareAndSet(false, true)
        ) {
            imageProxy.close()
            return
        }

        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            processingCameraFrame.set(false)
            imageProxy.close()
            return
        }

        try {
            val inputImage = InputImage.fromMediaImage(
                mediaImage,
                imageProxy.imageInfo.rotationDegrees
            )
            getBarcodeScanner().process(inputImage)
                .addOnSuccessListener { barcodes ->
                    if (cameraQrHandled.get()) return@addOnSuccessListener
                    val decoded = barcodes.mapNotNull { barcode ->
                        barcode.rawValue
                            ?.takeIf { it.isNotBlank() }
                            ?.let { barcode to it }
                    }
                    if (decoded.isNotEmpty() && cameraQrHandled.compareAndSet(false, true)) {
                        runOnUiThread {
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            showMessage(R.string.qr_camera_detected)
                            stopCamera()
                            showDecodedQr(decoded.first().second, barcodes.size)
                        }
                    }
                }
                .addOnFailureListener { error ->
                    Log.e(TAG, "Unable to analyze a camera frame", error)
                    if (cameraErrorReported.compareAndSet(false, true)) {
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                showCameraError(R.string.qr_camera_analysis_failed)
                            }
                        }
                    }
                }
                .addOnCompleteListener {
                    processingCameraFrame.set(false)
                    imageProxy.close()
                }
        } catch (error: RuntimeException) {
            processingCameraFrame.set(false)
            imageProxy.close()
            Log.e(TAG, "Invalid camera frame", error)
            if (cameraErrorReported.compareAndSet(false, true)) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        showCameraError(R.string.qr_camera_analysis_failed)
                    }
                }
            }
        }
    }

    private fun analyzeSelectedImage() {
        val imageUri = selectedImageUri
        if (imageUri == null) {
            requestCameraAndStart()
            return
        }

        setAnalyzing(true)
        tvCameraStatus.setText(R.string.qr_analyzing_image)
        try {
            val image = InputImage.fromFilePath(this, imageUri)
            getBarcodeScanner().process(image)
                .addOnSuccessListener { barcodes ->
                    val decoded = barcodes.mapNotNull { barcode ->
                        barcode.rawValue
                            ?.takeIf { it.isNotBlank() }
                            ?.let { barcode to it }
                    }
                    when {
                        barcodes.isEmpty() -> showMessage(R.string.qr_no_code_found)
                        decoded.isEmpty() -> showMessage(R.string.qr_code_unreadable)
                        else -> showDecodedQr(decoded.first().second, barcodes.size)
                    }
                }
                .addOnFailureListener { error ->
                    Log.e(TAG, "Could not decode selected QR image", error)
                    showMessage(R.string.qr_decode_error)
                }
                .addOnCompleteListener {
                    if (!isFinishing && !isDestroyed) {
                        setAnalyzing(false)
                        tvCameraStatus.setText(R.string.qr_image_selected)
                    }
                }
        } catch (error: IOException) {
            Log.w(TAG, "Could not read selected QR image", error)
            showMessage(R.string.qr_invalid_image_error)
            resetImageAnalysisState()
        } catch (error: SecurityException) {
            Log.w(TAG, "No read access to selected QR image", error)
            showMessage(R.string.qr_image_access_error)
            resetImageAnalysisState()
        } catch (error: IllegalArgumentException) {
            Log.w(TAG, "Selected file is not a supported image", error)
            showMessage(R.string.qr_invalid_image_error)
            resetImageAnalysisState()
        }
    }

    private fun getBarcodeScanner(): BarcodeScanner {
        return barcodeScanner ?: BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build()
        ).also { barcodeScanner = it }
    }

    private fun navigateBack() {
        if (isTaskRoot) {
            startActivity(
                Intent(this, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            )
        }
        finish()
    }

    private fun showDecodedQr(content: String, detectedCount: Int) {
        val analysis = QrContentAnalyzer.analyze(content)
        val launched = navigationGuard.navigate(
            this,
            Intent(this, QRResultActivity::class.java).apply {
                putExtra(EXTRA_QR_CONTENT, analysis.originalPayload)
                putExtra(EXTRA_QR_TYPE, analysis.payloadType.name)
                putExtra(EXTRA_QR_ANALYSIS, analysis.toBundle())
                putExtra(EXTRA_QR_MULTIPLE_COUNT, detectedCount)
                putExtra(EXTRA_QR_SCAN_EVENT_ID, UUID.randomUUID().toString())
            },
            finishCurrent = true
        )
        if (launched) playScanFeedback()
    }

    private fun toggleFlashlight() {
        val activeCamera = camera
        if (activeCamera == null) {
            showMessage(R.string.qr_flashlight_requires_camera)
            return
        }
        if (!activeCamera.cameraInfo.hasFlashUnit()) {
            showMessage(R.string.qr_flashlight_not_supported)
            return
        }

        val shouldTurnOn = activeCamera.cameraInfo.torchState.value != TorchState.ON
        val torchFuture = activeCamera.cameraControl.enableTorch(shouldTurnOn)
        torchFuture.addListener({
            if (isFinishing || isDestroyed) return@addListener
            try {
                torchFuture.get()
                val isOn = activeCamera.cameraInfo.torchState.value == TorchState.ON
                setFlashlightUi(isOn)
            } catch (error: Exception) {
                Log.w(TAG, "Could not change flashlight state", error)
                showMessage(R.string.qr_camera_unavailable)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun applyFlashlightDefault(activeCamera: Camera, enabled: Boolean) {
        if (!activeCamera.cameraInfo.hasFlashUnit()) return
        val torchFuture = activeCamera.cameraControl.enableTorch(enabled)
        torchFuture.addListener({
            if (isFinishing || isDestroyed) return@addListener
            try {
                torchFuture.get()
                setFlashlightUi(activeCamera.cameraInfo.torchState.value == TorchState.ON)
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                Log.w(TAG, "Interrupted while applying the default flashlight setting", error)
            } catch (error: ExecutionException) {
                Log.w(TAG, "Could not apply the default flashlight setting", error)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun playScanFeedback() {
        if (scannerPreferences.scanSound) {
            try {
                val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
                tone.startTone(ToneGenerator.TONE_PROP_ACK, SCAN_TONE_DURATION_MS)
                Handler(Looper.getMainLooper()).postDelayed(
                    { tone.release() },
                    SCAN_TONE_RELEASE_DELAY_MS
                )
            } catch (error: RuntimeException) {
                Log.w(TAG, "Could not play QR scan sound", error)
            }
        }

        if (scannerPreferences.vibration) {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)
            }
            if (vibrator?.hasVibrator() == true) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(
                        VibrationEffect.createOneShot(
                            SCAN_VIBRATION_DURATION_MS,
                            VibrationEffect.DEFAULT_AMPLITUDE
                        )
                    )
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(SCAN_VIBRATION_DURATION_MS)
                }
            }
        }
    }

    private fun observeFlashlightState(activeCamera: Camera) {
        activeCamera.cameraInfo.torchState.observe(this) { state ->
            setFlashlightUi(state == TorchState.ON)
        }
    }

    private fun setFlashlightUi(isOn: Boolean) {
        flashlightButton.imageTintList = ColorStateList.valueOf(
            getColor(if (isOn) R.color.qr_primary else R.color.qr_text_primary)
        )
        flashlightButton.contentDescription = getString(
            if (isOn) R.string.qr_flashlight_turn_off else R.string.qr_flashlight_turn_on
        )
    }

    private fun stopCamera() {
        cameraScanningRequested = false
        cameraInitializationInProgress = false
        cameraStartGeneration++
        camera?.cameraControl?.enableTorch(false)
        imageAnalysis?.clearAnalyzer()
        cameraProvider?.unbindAll()
        imageAnalysis = null
        camera = null
        cameraPreview.visibility = View.GONE
        cameraPlaceholderPanel.visibility = View.VISIBLE
        galleryPreview.visibility = View.GONE
        scanFrame.visibility = View.VISIBLE
        flashlightButton.visibility = View.VISIBLE
        tvCameraStatus.setText(
            if (selectedImageUri == null) R.string.qr_camera_placeholder
            else R.string.qr_image_selected
        )
        selectedImageUri?.let(::showGalleryPreview)
        tvScannerMessage.visibility = View.GONE
        setFlashlightUi(isOn = false)
    }

    private fun showCameraError(messageResource: Int) {
        cameraScanningRequested = false
        cameraInitializationInProgress = false
        cameraStartGeneration++
        imageAnalysis?.clearAnalyzer()
        cameraProvider?.unbindAll()
        imageAnalysis = null
        camera = null
        cameraPreview.visibility = View.GONE
        cameraPlaceholderPanel.visibility = View.VISIBLE
        galleryPreview.visibility = View.GONE
        scanFrame.visibility = View.VISIBLE
        flashlightButton.visibility = View.VISIBLE
        tvCameraStatus.setText(messageResource)
        tvScannerMessage.visibility = View.GONE
        setFlashlightUi(isOn = false)
    }

    private fun showScannerStatus(messageResource: Int, isError: Boolean = false) {
        tvScannerMessage.setText(messageResource)
        tvScannerMessage.setTextColor(
            getColor(if (isError) R.color.qr_danger else R.color.qr_text_secondary)
        )
        tvScannerMessage.visibility = View.VISIBLE
    }

    private fun showMessage(messageResource: Int) {
        Snackbar.make(
            btnAnalyze,
            getString(messageResource),
            Snackbar.LENGTH_LONG
        ).show()
    }

    private fun resetImageAnalysisState() {
        setAnalyzing(false)
        tvCameraStatus.setText(R.string.qr_image_selected)
    }

    private fun showGalleryPreview(uri: Uri) {
        galleryPreview.setImageURI(uri)
        galleryPreview.visibility = View.VISIBLE
        cameraPreview.visibility = View.GONE
        cameraPlaceholderPanel.visibility = View.GONE
        scanFrame.visibility = View.GONE
        flashlightButton.visibility = View.GONE
        tvCameraStatus.setText(R.string.qr_image_selected)
    }

    private fun setAnalyzing(isAnalyzing: Boolean) {
        btnAnalyze.isEnabled = !isAnalyzing
        btnGallery.isEnabled = !isAnalyzing
        progressAnalyze.visibility = if (isAnalyzing) View.VISIBLE else View.GONE
    }

    private companion object {
        const val SCAN_TONE_DURATION_MS = 140
        const val SCAN_TONE_RELEASE_DELAY_MS = 220L
        const val SCAN_VIBRATION_DURATION_MS = 100L
        const val KEY_SELECTED_IMAGE_URI = "selected_qr_image_uri"
        const val KEY_CAMERA_SCANNING = "camera_scanning"
        const val TAG = "CyberSOS-QR"
    }
}
