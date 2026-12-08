package app.kardo.scan

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Size
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.TorchState
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import app.kardo.R
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class ScanActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var guide: ScanGuideView
    private lateinit var status: TextView
    private lateinit var captureButton: Button
    private lateinit var torchButton: Button
    private val worker = Executors.newSingleThreadExecutor()
    private val generation = AtomicInteger()
    private var cameraProvider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var imageCapture: ImageCapture? = null
    private var camera: Camera? = null
    private var starting = false
    private var streaming = false
    private var reading = false
    private var retry = false

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else showPermissionFallback()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.setHideOverlayWindows(true)
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.scan_activity)
        val root = findViewById<View>(R.id.scan_root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        previewView = findViewById(R.id.scan_preview)
        previewView.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        guide = findViewById(R.id.scan_guide)
        status = findViewById(R.id.scan_status)
        captureButton = findViewById(R.id.scan_capture)
        torchButton = findViewById(R.id.scan_torch)
        findViewById<View>(R.id.scan_back).setOnClickListener { finish() }
        findViewById<View>(R.id.scan_manual).setOnClickListener {
            generation.incrementAndGet()
            setResult(RESULT_OK, Intent().putExtra(EXTRA_MANUAL, true))
            finish()
        }
        captureButton.setOnClickListener {
            if (hasCameraPermission()) capture() else cameraPermission.launch(Manifest.permission.CAMERA)
        }
        torchButton.setOnClickListener {
            val activeCamera = camera ?: return@setOnClickListener
            activeCamera.cameraControl.enableTorch(activeCamera.cameraInfo.torchState.value != TorchState.ON)
        }
        previewView.previewStreamState.observe(this) { state ->
            streaming = state == PreviewView.StreamState.STREAMING
            if (camera != null && streaming && !reading && !retry) status.setText(R.string.scan_guide)
            updateCaptureControls()
        }

        if (hasCameraPermission()) {
            startCamera()
        } else if (savedInstanceState == null) {
            showPermissionFallback()
            cameraPermission.launch(Manifest.permission.CAMERA)
        } else {
            showPermissionFallback()
        }
    }

    private fun showPermissionFallback() {
        status.setText(R.string.scan_permission)
        updateCaptureControls()
    }

    override fun onResume() {
        super.onResume()
        if (!hasCameraPermission()) {
            showPermissionFallback()
            return
        }
        if (camera == null) startCamera()
        streaming = previewView.previewStreamState.value == PreviewView.StreamState.STREAMING
        updateCaptureControls()
    }

    private fun startCamera() {
        if (starting || camera != null || isFinishing || isDestroyed) return
        starting = true
        status.setText(R.string.scan_starting)
        updateCaptureControls()
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            if (!isFinishing && !isDestroyed) {
                previewView.doOnLayout {
                    if (!isFinishing && !isDestroyed) {
                        try {
                            bindCamera(providerFuture.get())
                        } catch (_: Exception) {
                            status.setText(R.string.scan_camera_unavailable)
                        } finally {
                            starting = false
                            updateCaptureControls()
                        }
                    }
                }
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCamera(provider: ProcessCameraProvider) {
        val viewPort = checkNotNull(previewView.viewPort)
        val rotation = previewView.display.rotation
        val newPreview = Preview.Builder().setTargetRotation(rotation).build().apply {
            surfaceProvider = previewView.surfaceProvider
        }
        val resolution = ResolutionSelector.Builder().setResolutionStrategy(
            ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
        ).build()
        val newCapture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setTargetRotation(rotation)
            .setResolutionSelector(resolution)
            .build()
        val useCases = UseCaseGroup.Builder().setViewPort(viewPort)
            .addUseCase(newPreview).addUseCase(newCapture).build()
        val activeCamera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, useCases)
        cameraProvider = provider
        preview = newPreview
        imageCapture = newCapture
        camera = activeCamera
        if (streaming) status.setText(R.string.scan_guide)
        if (activeCamera.cameraInfo.hasFlashUnit()) {
            torchButton.visibility = View.VISIBLE
            val spacing = (8 * resources.displayMetrics.density).toInt()
            val params = torchButton.layoutParams as android.widget.LinearLayout.LayoutParams
            params.marginEnd = spacing
            torchButton.layoutParams = params
            activeCamera.cameraInfo.torchState.observe(this) { state ->
                val isOn = state == TorchState.ON
                val description = if (isOn) R.string.scan_flashlight_on else R.string.scan_flashlight_off
                torchButton.setText(if (isOn) R.string.scan_flashlight_active else R.string.scan_flashlight)
                torchButton.contentDescription = getString(description)
            }
        }
    }

    private fun capture() {
        val capture = imageCapture ?: return
        if (!streaming || reading || guide.width == 0 || guide.height == 0) return
        val region = guide.normalizedRegion()
        val captureGeneration = generation.incrementAndGet()
        reading = true
        retry = false
        captureButton.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        guide.pulseCapture()
        status.setText(R.string.scan_reading)
        updateCaptureControls()
        capture.takePicture(ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                if (!isCurrent(captureGeneration)) {
                    image.close()
                    return
                }
                worker.execute {
                    val bitmap = try {
                        image.use {
                            if (generation.get() == captureGeneration) CardImage.decode(it, region) else null
                        }
                    } catch (_: RuntimeException) {
                        null
                    }
                    if (bitmap == null) {
                        runOnUiThread { showCaptureFailure(captureGeneration, R.string.scan_capture_error) }
                        return@execute
                    }
                    try {
                        if (generation.get() == captureGeneration) {
                            val fields = CardOcr.read(applicationContext, bitmap) { generation.get() != captureGeneration }
                            if (generation.get() == captureGeneration) {
                                runOnUiThread { completeCapture(captureGeneration, fields) }
                            }
                        }
                    } catch (_: IOException) {
                        runOnUiThread { showCaptureFailure(captureGeneration, R.string.scan_engine_unavailable) }
                    } catch (_: LinkageError) {
                        runOnUiThread { showCaptureFailure(captureGeneration, R.string.scan_engine_unavailable) }
                    } catch (_: RuntimeException) {
                        runOnUiThread { showCaptureFailure(captureGeneration, R.string.scan_engine_unavailable) }
                    } finally {
                        bitmap.recycle()
                    }
                }
            }

            override fun onError(exception: ImageCaptureException) {
                showCaptureFailure(captureGeneration, R.string.scan_capture_error)
            }
        })
    }

    private fun completeCapture(captureGeneration: Int, fields: CardScanFields) {
        if (!isCurrent(captureGeneration)) return
        if (fields.isEmpty) {
            showCaptureFailure(captureGeneration, R.string.scan_failed)
            return
        }
        guide.stopCapturePulse()
        captureButton.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        val result = Intent()
        fields.number?.let { result.putExtra(EXTRA_NUMBER, it) }
        fields.expiry?.let { result.putExtra(EXTRA_EXPIRY, it) }
        result.putExtra(EXTRA_BANK, fields.suggestions.bank)
        result.putExtra(EXTRA_PRODUCT, fields.suggestions.product)
        result.putExtra(EXTRA_TYPE, fields.suggestions.cardType)
        result.putExtra(EXTRA_NETWORK, fields.suggestions.network)
        result.putExtra(EXTRA_TIER, fields.suggestions.tier)
        setResult(RESULT_OK, result)
        finish()
    }

    private fun showCaptureFailure(captureGeneration: Int, @StringRes message: Int) {
        if (!isCurrent(captureGeneration)) return
        reading = false
        retry = true
        guide.stopCapturePulse()
        status.setText(message)
        updateCaptureControls()
    }

    private fun updateCaptureControls() {
        val showPermission = !hasCameraPermission()
        captureButton.isEnabled = !starting && !reading && (showPermission || streaming)
        captureButton.alpha = if (captureButton.isEnabled) 1f else 0.40f
        captureButton.setText(when {
            showPermission -> R.string.scan_permission_button
            retry -> R.string.scan_retry
            else -> R.string.scan_capture
        })
        torchButton.isEnabled = streaming && !reading
        torchButton.alpha = if (torchButton.isEnabled) 1f else 0.40f
    }

    private fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun isCurrent(captureGeneration: Int) =
        generation.get() == captureGeneration && !isFinishing && !isDestroyed

    override fun onStop() {
        generation.incrementAndGet()
        streaming = false
        guide.stopCapturePulse()
        camera?.let { if (it.cameraInfo.torchState.value == TorchState.ON) it.cameraControl.enableTorch(false) }
        if (reading) {
            reading = false
            status.setText(R.string.scan_guide)
        }
        updateCaptureControls()
        super.onStop()
    }

    override fun onDestroy() {
        generation.incrementAndGet()
        cameraProvider?.unbind(*listOfNotNull(preview, imageCapture).toTypedArray())
        worker.shutdown()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_BANK = "app.kardo.scan.BANK"
        const val EXTRA_PRODUCT = "app.kardo.scan.PRODUCT"
        const val EXTRA_TYPE = "app.kardo.scan.TYPE"
        const val EXTRA_NETWORK = "app.kardo.scan.NETWORK"
        const val EXTRA_TIER = "app.kardo.scan.TIER"
        const val EXTRA_MANUAL = "app.kardo.scan.MANUAL"
        const val EXTRA_NUMBER = "app.kardo.scan.NUMBER"
        const val EXTRA_EXPIRY = "app.kardo.scan.EXPIRY"
    }
}
