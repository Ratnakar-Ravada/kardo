package app.kardo.scan

import android.Manifest
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Size
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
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
import androidx.lifecycle.Lifecycle
import app.kardo.R
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ScanActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var guide: ScanGuideView
    private lateinit var status: TextView
    private lateinit var summary: TextView
    private lateinit var summaryContainer: View
    private lateinit var captureButton: Button
    private lateinit var torchButton: Button
    private lateinit var reviewButton: Button
    private lateinit var manualButton: Button
    private lateinit var frameButton: Button
    private lateinit var sourceButton: Button
    private var photoMode = false
    private var pickerPending = false
    private var photoTask: Future<*>? = null
    private var photoDialog: AlertDialog? = null
    private val session = CardScanSession()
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
    private var showingSummary = false
    private var pendingFocus: Future<*>? = null
    private var pendingCapture: Runnable? = null
    private var pendingRebind: Runnable? = null
    private var boundPreviewWidth = 0
    private var boundPreviewHeight = 0
    private var captureInterruptedByResize = false
    private var tapFocusTime = 0L
    private var tapFocusX = 0f
    private var tapFocusY = 0f

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!photoMode) {
            if (granted) startCamera() else showPermissionFallback()
        }
    }

    private val photos = registerForActivityResult(object : ActivityResultContracts.OpenMultipleDocuments() {
        override fun createIntent(context: Context, input: Array<String>): Intent =
            super.createIntent(context, input).apply {
                type = "image/*"
                addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            }
    }) { uris ->
        if (pickerPending && !isFinishing && !isDestroyed) {
            pickerPending = false
            acceptPhotos(uris)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.setHideOverlayWindows(true)
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.scan_activity)
        val root = findViewById<View>(R.id.scan_root)
        root.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        root.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        photoMode = savedInstanceState?.getBoolean(STATE_PHOTO_MODE)
            ?: intent.getBooleanExtra(EXTRA_IMPORT_PHOTOS, false)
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
        if (savedInstanceState?.getBoolean(STATE_PORTRAIT_FRAME) == true) {
            guide.setFrameOrientation(CardFrameOrientation.PORTRAIT, animate = false)
        }
        status = findViewById(R.id.scan_status)
        summary = findViewById(R.id.scan_summary)
        summaryContainer = findViewById(R.id.scan_summary_container)
        captureButton = findViewById(R.id.scan_capture)
        torchButton = findViewById(R.id.scan_torch)
        reviewButton = findViewById(R.id.scan_review)
        manualButton = findViewById(R.id.scan_manual)
        frameButton = findViewById(R.id.scan_frame_orientation)
        sourceButton = findViewById(R.id.scan_source_button)
        sourceButton.setOnClickListener {
            if (photoMode) useCamera() else choosePhotos()
        }
        frameButton.setOnClickListener { switchFrameOrientation() }
        findViewById<View>(R.id.scan_back).setOnClickListener { finish() }
        manualButton.setOnClickListener { enterManually() }
        reviewButton.setOnClickListener { reviewDetails() }
        captureButton.setOnClickListener {
            if (photoMode) choosePhotos()
            else if (showingSummary) prepareOtherSide()
            else if (!hasCameraPermission()) cameraPermission.launch(Manifest.permission.CAMERA)
            else capture()
        }
        torchButton.setOnClickListener {
            val activeCamera = camera ?: return@setOnClickListener
            activeCamera.cameraControl.enableTorch(activeCamera.cameraInfo.torchState.value != TorchState.ON)
        }
        previewView.setOnTouchListener { view, event ->
            if (!streaming || reading || showingSummary) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> true
                MotionEvent.ACTION_UP -> {
                    view.performClick()
                    requestTapFocus(event.x, event.y)
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> true
            }
        }
        previewView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) rebindIfViewportChanged()
        }
        previewView.previewStreamState.observe(this) { state ->
            streaming = camera != null && state == PreviewView.StreamState.STREAMING
            if (camera != null && streaming && !reading && !retry && !session.hasDetails) {
                status.text = liveGuideMessage()
            }
            updateCaptureControls()
        }

        if (photoMode) {
            showPhotoReady(if (savedInstanceState == null) R.string.photo_ready else R.string.photo_interrupted)
            if (savedInstanceState == null) root.post { if (!isFinishing) choosePhotos() }
        } else if (hasCameraPermission()) {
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

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.clear()
        // Only non-sensitive display preferences survive recreation. Intentionally do not
        // persist the result registry: it can contain a pending photo URI or card result.
        // A chooser interrupted by recreation asks for a fresh selection instead.
        outState.putBoolean(STATE_PORTRAIT_FRAME, guide.frameOrientation == CardFrameOrientation.PORTRAIT)
        outState.putBoolean(STATE_PHOTO_MODE, photoMode)
    }

    private fun enterManually() {
        generation.incrementAndGet()
        photoTask?.cancel(true)
        cancelPendingFocus()
        setResult(RESULT_OK, Intent().putExtra(EXTRA_MANUAL, true))
        finish()
    }

    private fun choosePhotos() {
        if (reading || pickerPending) return
        if (session.hasDetails) {
            showPhotoDialog(AlertDialog.Builder(this)
                .setTitle(R.string.photo_restart_title)
                .setMessage(R.string.photo_restart_message)
                .setPositiveButton(R.string.photo_choose) { _, _ -> launchPhotos() }
                .setNegativeButton(android.R.string.cancel, null))
        } else launchPhotos()
    }

    private fun launchPhotos() {
        generation.incrementAndGet()
        photoTask?.cancel(true)
        pauseCameraForReview()
        session.clear()
        photoMode = true
        reading = false
        retry = false
        showingSummary = false
        showPhotoReady()
        pickerPending = true
        updateCaptureControls()
        try {
            // Local-only document selection; no storage permission or persistent grant.
            photos.launch(arrayOf("image/*"))
        } catch (_: RuntimeException) {
            pickerPending = false
            showPhotoReady(R.string.photo_picker_unavailable)
        }
    }

    private fun showPhotoReady(@StringRes message: Int = R.string.photo_ready) {
        showingSummary = false
        summaryContainer.animate().cancel()
        summaryContainer.alpha = 1f
        summaryContainer.visibility = View.VISIBLE
        summary.text = getString(R.string.photo_intro)
        guide.visibility = View.INVISIBLE
        previewView.visibility = View.INVISIBLE
        status.setText(message)
        updateCaptureControls()
    }

    private fun useCamera() {
        if (reading || pickerPending) return
        photoMode = false
        showingSummary = false
        summary.text = ""
        summaryContainer.visibility = View.GONE
        previewView.visibility = View.VISIBLE
        guide.visibility = View.VISIBLE
        retry = false
        if (hasCameraPermission()) startCamera() else {
            showPermissionFallback()
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun acceptPhotos(selected: List<Uri>) {
        val uris = selected.distinct()
        if (uris.isEmpty()) {
            showPhotoReady(R.string.photo_cancelled)
            return
        }
        if (uris.size > 2 || uris.any { it.scheme != "content" }) {
            showPhotoReady(R.string.photo_selection_limit)
            return
        }
        val captureGeneration = generation.incrementAndGet()
        reading = true
        status.setText(R.string.scan_reading)
        summary.setText(R.string.photo_processing)
        captureButton.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        updateCaptureControls()
        photoTask = worker.submit {
            val cancelled = { generation.get() != captureGeneration || Thread.currentThread().isInterrupted }
            val results = mutableListOf<CardScanFields?>()
            try {
                // Decode and recognise one side at a time, never holding two bitmaps/engines.
                for (uri in uris) {
                    if (cancelled()) return@submit
                    val bitmap = ImportedCardImage.decode(contentResolver, uri, cancelled)
                    if (bitmap == null) results += null else try {
                        results += CardOcr.read(this, bitmap, needNumber = results.none {
                            it != null && CardScanAssessment.assess(it) == CardScanAssessment.Result.CARD_DETAILS
                        }, cancelled = cancelled)
                    } finally {
                        bitmap.recycle()
                    }
                }
                if (!cancelled()) runOnUiThread { completePhotos(captureGeneration, results) }
            } catch (_: IOException) {
                runOnUiThread { photoEngineFailed(captureGeneration) }
            } catch (_: RuntimeException) {
                runOnUiThread { photoEngineFailed(captureGeneration) }
            } catch (_: LinkageError) {
                runOnUiThread { photoEngineFailed(captureGeneration) }
            } catch (_: OutOfMemoryError) {
                runOnUiThread { photoEngineFailed(captureGeneration) }
            }
        }
    }

    private fun photoEngineFailed(captureGeneration: Int) {
        if (!isCurrent(captureGeneration)) return
        reading = false
        showPhotoReady(R.string.scan_engine_unavailable)
    }

    private fun completePhotos(captureGeneration: Int, results: List<CardScanFields?>) {
        if (!isCurrent(captureGeneration)) return
        reading = false
        val useful = results.filterNotNull().filter {
            CardScanAssessment.assess(it) != CardScanAssessment.Result.UNRECOGNIZED
        }
        if (useful.isEmpty()) {
            val unreadable = results.all { it == null }
            showPhotoReady(if (unreadable) R.string.photo_unreadable_message else R.string.photo_unrecognized_message)
            captureButton.performHapticFeedback(HapticFeedbackConstants.REJECT)
            showPhotoDialog(AlertDialog.Builder(this)
                .setTitle(if (unreadable) R.string.photo_unreadable_title else R.string.photo_unrecognized_title)
                .setMessage(if (unreadable) R.string.photo_unreadable_message else R.string.photo_unrecognized_message)
                .setPositiveButton(R.string.photo_choose) { _, _ -> choosePhotos() }
                .setNegativeButton(R.string.scan_manual) { _, _ -> enterManually() }
                .setNeutralButton(android.R.string.cancel, null))
            return
        }
        var differentCard = false
        var conflicts = false
        useful.forEach {
            val merged = session.merge(it)
            differentCard = differentCard || merged.differentCard
            conflicts = conflicts || merged.conflicts.isNotEmpty()
        }
        retry = differentCard || conflicts || useful.size < results.size || session.fields.number == null
        status.setText(when {
            differentCard -> R.string.scan_different_card
            conflicts -> R.string.photo_conflicts
            useful.size < results.size -> R.string.photo_partial_import
            session.fields.number == null -> R.string.photo_missing_number
            else -> R.string.photo_found
        })
        captureButton.performHapticFeedback(if (retry) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.CONFIRM)
        showSummary()
        updateCaptureControls()
    }

    private fun showPhotoDialog(builder: AlertDialog.Builder) {
        photoDialog?.dismiss()
        photoDialog = builder.create().also {
            it.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            it.window?.setHideOverlayWindows(true)
            it.show()
        }
    }

    private fun switchFrameOrientation() {
        if (reading) return // Includes the bounded focus wait, still capture and OCR.
        cancelPendingFocus()
        camera?.cameraControl?.cancelFocusAndMetering()
        tapFocusTime = 0L
        guide.setFrameOrientation(guide.frameOrientation.toggled())
        frameButton.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        if (!showingSummary && streaming && !starting) {
            retry = false
            status.text = liveGuideMessage()
        }
        updateCaptureControls()
    }

    private fun liveGuideMessage(): String {
        val portrait = guide.frameOrientation == CardFrameOrientation.PORTRAIT
        return if (session.hasDetails) getString(
            R.string.scan_other_side_guide,
            getString(if (portrait) R.string.scan_frame_portrait else R.string.scan_frame_landscape).lowercase(java.util.Locale.getDefault()),
        ) else getString(if (portrait) R.string.scan_guide_portrait else R.string.scan_guide)
    }

    override fun onResume() {
        super.onResume()
        if (photoMode || pickerPending) {
            updateCaptureControls()
            return
        }
        if (showingSummary) {
            updateCaptureControls()
            return
        }
        if (!hasCameraPermission()) {
            showPermissionFallback()
            return
        }
        if (camera == null) startCamera() else rebindIfViewportChanged()
        streaming = camera != null && previewView.previewStreamState.value == PreviewView.StreamState.STREAMING
        updateCaptureControls()
    }

    private fun startCamera() {
        if (photoMode || pickerPending || starting || camera != null || showingSummary || isFinishing || isDestroyed) return
        starting = true
        status.setText(R.string.scan_starting)
        updateCaptureControls()
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            if (!photoMode && !pickerPending && !showingSummary && !isFinishing && !isDestroyed &&
                lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                previewView.doOnLayout {
                    if (!photoMode && !pickerPending && !showingSummary && !isFinishing && !isDestroyed &&
                        lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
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
        val restoreTorch = !showingSummary && camera?.cameraInfo?.torchState?.value == TorchState.ON
        camera?.cameraInfo?.torchState?.removeObservers(this)
        provider.unbind(*listOfNotNull(preview, imageCapture).toTypedArray())
        cameraProvider = provider
        camera = null
        preview = null
        imageCapture = null
        streaming = false
        val newPreview = Preview.Builder().setTargetRotation(rotation).build().apply {
            surfaceProvider = previewView.surfaceProvider
        }
        val resolution = ResolutionSelector.Builder().setResolutionStrategy(
            ResolutionStrategy(Size(1920, 1440), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
        ).build()
        val newCapture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setTargetRotation(rotation)
            .setResolutionSelector(resolution)
            .build()
        val useCases = UseCaseGroup.Builder().setViewPort(viewPort)
            .addUseCase(newPreview).addUseCase(newCapture).build()
        val activeCamera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, useCases)
        preview = newPreview
        imageCapture = newCapture
        camera = activeCamera
        boundPreviewWidth = previewView.width
        boundPreviewHeight = previewView.height
        if (!showingSummary) {
            if (captureInterruptedByResize) status.setText(R.string.scan_resize_retry)
            else status.text = liveGuideMessage()
        }
        captureInterruptedByResize = false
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
            if (restoreTorch) activeCamera.cameraControl.enableTorch(true)
        } else {
            torchButton.visibility = View.GONE
        }
    }

    private fun rebindIfViewportChanged() {
        if (photoMode || pickerPending || camera == null || isFinishing || isDestroyed || previewView.width == 0 || previewView.height == 0) return
        if (boundPreviewWidth == previewView.width && boundPreviewHeight == previewView.height) return
        if (pendingRebind == null) {
            generation.incrementAndGet()
            cancelPendingFocus()
            if (reading) {
                captureInterruptedByResize = true
                retry = true
            }
            reading = false
            starting = true
            streaming = false
            guide.stopCapturePulse()
            guide.clearFocusIndicator()
            if (!showingSummary) status.setText(R.string.scan_resizing)
        }
        pendingRebind?.let { previewView.removeCallbacks(it) }
        val rebind = Runnable {
            pendingRebind = null
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || isFinishing || isDestroyed) {
                starting = false
                updateCaptureControls()
                return@Runnable
            }
            try {
                bindCamera(checkNotNull(cameraProvider))
            } catch (_: RuntimeException) {
                status.setText(R.string.scan_camera_unavailable)
            } finally {
                starting = false
                updateCaptureControls()
            }
        }
        pendingRebind = rebind
        // Window drags may produce many layouts. Rebind once after the bounds settle.
        previewView.postDelayed(rebind, VIEWPORT_SETTLE_MS)
        updateCaptureControls()
    }

    private fun capture() {
        val capture = imageCapture ?: return
        if (!streaming || reading || guide.width == 0 || guide.height == 0) return
        cancelPendingFocus()
        val region = guide.normalizedRegion()
        val needNumber = session.fields.number == null
        val captureGeneration = generation.incrementAndGet()
        reading = true
        retry = false
        captureButton.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        status.setText(R.string.scan_focusing)
        updateCaptureControls()

        var shutterStarted = false
        val takePhoto = Runnable {
            if (shutterStarted || !isCurrent(captureGeneration) || !reading) return@Runnable
            shutterStarted = true
            pendingCapture?.let { previewView.removeCallbacks(it) }
            pendingCapture = null
            pendingFocus = null
            guide.clearFocusIndicator()
            guide.pulseCapture()
            status.setText(R.string.scan_reading)
            captureImage(capture, region, captureGeneration, needNumber)
        }
        // CameraX still performs its own capture checks. This bounded wait gives small text a
        // chance to settle without running a continuous frame analyzer or delaying indefinitely.
        val useTapFocus = tapFocusTime != 0L && SystemClock.uptimeMillis() - tapFocusTime < 4_000
        val focusX = if (useTapFocus) tapFocusX else previewView.width / 2f
        val focusY = if (useTapFocus) tapFocusY else previewView.height / 2f
        val action = focusAction(focusX, focusY)
        if (action == null) {
            takePhoto.run()
            return
        }
        guide.showFocusIndicator(focusX, focusY)
        try {
            val focus = checkNotNull(camera).cameraControl.startFocusAndMetering(action)
            pendingFocus = focus
            pendingCapture = takePhoto
            previewView.postDelayed(takePhoto, FOCUS_TIMEOUT_MS)
            focus.addListener({
                if (pendingCapture === takePhoto) takePhoto.run()
            }, ContextCompat.getMainExecutor(this))
        } catch (_: RuntimeException) {
            takePhoto.run()
        }
    }

    private fun requestTapFocus(x: Float, y: Float) {
        val action = focusAction(x, y) ?: return
        try {
            cancelPendingFocus()
            pendingFocus = camera?.cameraControl?.startFocusAndMetering(action)
            tapFocusX = x
            tapFocusY = y
            tapFocusTime = SystemClock.uptimeMillis()
            guide.showFocusIndicator(x, y)
            previewView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        } catch (_: RuntimeException) {
            // Fixed-focus cameras can still take a usable still image.
        }
    }

    private fun focusAction(x: Float, y: Float): FocusMeteringAction? {
        val activeCamera = camera ?: return null
        if (previewView.width == 0 || previewView.height == 0) return null
        val point = previewView.meteringPointFactory.createPoint(
            x.coerceIn(0f, previewView.width.toFloat()), y.coerceIn(0f, previewView.height.toFloat()),
        )
        val action = FocusMeteringAction.Builder(
            point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE or FocusMeteringAction.FLAG_AWB,
        ).setAutoCancelDuration(3, TimeUnit.SECONDS).build()
        return action.takeIf { activeCamera.cameraInfo.isFocusMeteringSupported(it) }
    }

    private fun cancelPendingFocus() {
        pendingCapture?.let { previewView.removeCallbacks(it) }
        pendingCapture = null
        pendingFocus?.cancel(false)
        pendingFocus = null
    }

    private fun captureImage(capture: ImageCapture, region: RectF, captureGeneration: Int, needNumber: Boolean) {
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
                            val fields = CardOcr.read(applicationContext, bitmap, needNumber = needNumber) {
                                generation.get() != captureGeneration
                            }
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
        if (fields.isEmpty && fields.suggestions.run {
                bank.isBlank() && product.isBlank() && cardType.isBlank() && network.isBlank() && tier.isBlank()
            }) {
            showCaptureFailure(captureGeneration, R.string.scan_failed)
            return
        }
        reading = false
        guide.stopCapturePulse()
        val merged = session.merge(fields)
        retry = merged.differentCard || merged.conflicts.isNotEmpty()
        when {
            merged.differentCard -> status.setText(R.string.scan_different_card)
            merged.conflicts.isNotEmpty() -> status.text = getString(
                R.string.scan_conflict_kept,
                merged.conflicts.joinToString(", ") {
                    getString(fieldLabel(it)) + if (it == CardScanSession.Field.SECURITY_GRID) " (${merged.gridConflicts.sorted().joinToString(", ")})" else ""
                },
            )
            else -> status.setText(R.string.scan_found)
        }
        captureButton.performHapticFeedback(if (retry) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.CONFIRM)
        showSummary()
        updateCaptureControls()
    }

    private fun showSummary() {
        val fields = session.fields
        val lines = mutableListOf<String>()
        val numberAndExpiry = listOfNotNull(
            fields.number?.let { getString(R.string.scan_summary_number, it.takeLast(4)) },
            fields.expiry?.let { getString(R.string.scan_summary_expiry, it) },
        )
        if (numberAndExpiry.isNotEmpty()) lines += numberAndExpiry.joinToString(" · ")
        fields.name?.let { lines += getString(R.string.scan_summary_name, it) }
        if (fields.cvv != null) lines += getString(R.string.scan_summary_cvv)
        if (fields.securityGrid.isNotEmpty()) lines += resources.getQuantityString(R.plurals.scan_summary_grid, fields.securityGrid.size, fields.securityGrid.size)
        val suggestions = fields.suggestions
        val metadata = listOf(suggestions.bank, suggestions.network, suggestions.tier, suggestions.cardType, suggestions.product)
            .filter { it.isNotBlank() }.distinct()
        if (metadata.isNotEmpty()) lines += getString(R.string.scan_summary_metadata, metadata.joinToString(" · "))
        if (retry) lines += "\n${status.text}"
        summary.text = lines.joinToString("\n")
        showingSummary = true
        pauseCameraForReview()
        guide.visibility = View.INVISIBLE
        summaryContainer.scrollTo(0, 0)
        if (summaryContainer.visibility != View.VISIBLE) {
            summaryContainer.visibility = View.VISIBLE
            if (ValueAnimator.areAnimatorsEnabled()) {
                summaryContainer.alpha = 0f
                summaryContainer.animate().alpha(1f).setDuration(160).start()
            }
        }
    }

    private fun prepareOtherSide() {
        showingSummary = false
        retry = false
        summaryContainer.animate().cancel()
        summaryContainer.alpha = 1f
        summaryContainer.visibility = View.GONE
        guide.visibility = View.VISIBLE
        captureButton.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        status.text = liveGuideMessage()
        if (hasCameraPermission()) startCamera() else {
            showPermissionFallback()
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
        updateCaptureControls()
    }

    private fun pauseCameraForReview() {
        cancelPendingFocus()
        pendingRebind?.let { previewView.removeCallbacks(it) }
        pendingRebind = null
        camera?.let {
            it.cameraControl.cancelFocusAndMetering()
            if (it.cameraInfo.torchState.value == TorchState.ON) it.cameraControl.enableTorch(false)
            it.cameraInfo.torchState.removeObservers(this)
        }
        cameraProvider?.unbind(*listOfNotNull(preview, imageCapture).toTypedArray())
        preview = null
        imageCapture = null
        camera = null
        starting = false
        streaming = false
        boundPreviewWidth = 0
        boundPreviewHeight = 0
        tapFocusTime = 0L
        torchButton.setText(R.string.scan_flashlight)
        torchButton.contentDescription = getString(R.string.scan_flashlight_off)
    }

    private fun reviewDetails() {
        if (reading || !session.hasDetails) return
        generation.incrementAndGet()
        cancelPendingFocus()
        reviewButton.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        val fields = session.fields
        val result = Intent()
        fields.number?.let { result.putExtra(EXTRA_NUMBER, it) }
        fields.expiry?.let { result.putExtra(EXTRA_EXPIRY, it) }
        fields.name?.let { result.putExtra(EXTRA_NAME, it) }
        fields.cvv?.let { result.putExtra(EXTRA_CVV, it) }
        if (fields.securityGrid.isNotEmpty()) result.putExtra(EXTRA_SECURITY_GRID, Bundle().apply {
            fields.securityGrid.forEach { (letter, value) -> putString(letter, value) }
        })
        result.putExtra(EXTRA_BANK, fields.suggestions.bank)
        result.putExtra(EXTRA_PRODUCT, fields.suggestions.product)
        result.putExtra(EXTRA_TYPE, fields.suggestions.cardType)
        result.putExtra(EXTRA_NETWORK, fields.suggestions.network)
        result.putExtra(EXTRA_TIER, fields.suggestions.tier)
        setResult(RESULT_OK, result)
        finish()
    }

    @StringRes
    private fun fieldLabel(field: CardScanSession.Field): Int = when (field) {
        CardScanSession.Field.EXPIRY -> R.string.scan_field_expiry
        CardScanSession.Field.NAME -> R.string.scan_field_name
        CardScanSession.Field.CVV -> R.string.scan_field_cvv
        CardScanSession.Field.BANK -> R.string.scan_field_bank
        CardScanSession.Field.PRODUCT -> R.string.scan_field_product
        CardScanSession.Field.TYPE -> R.string.scan_field_type
        CardScanSession.Field.NETWORK -> R.string.scan_field_network
        CardScanSession.Field.TIER -> R.string.scan_field_tier
        CardScanSession.Field.SECURITY_GRID -> R.string.scan_field_grid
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
        val showPermission = !photoMode && !hasCameraPermission()
        val hasDetails = session.hasDetails
        val portrait = guide.frameOrientation == CardFrameOrientation.PORTRAIT
        val currentFrame = getString(if (portrait) R.string.scan_frame_portrait else R.string.scan_frame_landscape)
        val nextFrame = getString(if (portrait) R.string.scan_frame_landscape else R.string.scan_frame_portrait)
        frameButton.text = currentFrame
        frameButton.stateDescription = currentFrame
        frameButton.contentDescription = getString(R.string.scan_frame_switch, currentFrame, nextFrame)
        frameButton.isSelected = portrait
        frameButton.visibility = if (photoMode) View.GONE else View.VISIBLE
        frameButton.isEnabled = !reading
        frameButton.alpha = if (frameButton.isEnabled) 1f else .4f
        captureButton.isEnabled = !starting && !reading && !pickerPending && (photoMode || showPermission || showingSummary || streaming)
        captureButton.alpha = if (captureButton.isEnabled) 1f else 0.40f
        captureButton.setText(when {
            photoMode && hasDetails -> R.string.photo_choose_again
            photoMode -> R.string.photo_choose
            showPermission -> R.string.scan_permission_button
            showingSummary && retry -> R.string.scan_retake_same_card
            showingSummary -> R.string.scan_other_side
            retry -> R.string.scan_retry
            hasDetails -> R.string.scan_capture_other_side
            else -> R.string.scan_capture
        })
        captureButton.setBackgroundResource(if (hasDetails) R.drawable.scan_button_secondary else R.drawable.scan_button_primary)
        captureButton.setTextColor(if (hasDetails) Color.rgb(236, 246, 250) else Color.rgb(8, 36, 30))
        reviewButton.visibility = if (hasDetails) View.VISIBLE else View.GONE
        reviewButton.isEnabled = !reading
        reviewButton.alpha = if (reviewButton.isEnabled) 1f else 0.40f
        findViewById<View>(R.id.scan_source_actions).visibility = if (hasDetails) View.GONE else View.VISIBLE
        manualButton.isEnabled = !reading && !pickerPending
        sourceButton.setText(if (photoMode) R.string.photo_use_camera else R.string.photo_choose)
        sourceButton.isEnabled = !reading && !pickerPending
        sourceButton.visibility = View.VISIBLE
        if (photoMode) torchButton.visibility = View.GONE
        torchButton.isEnabled = !photoMode && streaming && !reading && !showingSummary
        torchButton.alpha = if (torchButton.isEnabled) 1f else 0.40f
    }

    private fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun isCurrent(captureGeneration: Int) =
        generation.get() == captureGeneration && !isFinishing && !isDestroyed &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    override fun onStop() {
        generation.incrementAndGet()
        photoTask?.cancel(true)
        photoTask = null
        photoDialog?.dismiss()
        photoDialog = null
        cancelPendingFocus()
        if (pendingRebind != null) {
            pendingRebind?.let { previewView.removeCallbacks(it) }
            pendingRebind = null
            starting = false
        }
        streaming = false
        guide.stopCapturePulse()
        guide.clearFocusIndicator()
        guide.finishFrameTransition()
        camera?.let {
            it.cameraControl.cancelFocusAndMetering()
            if (it.cameraInfo.torchState.value == TorchState.ON) it.cameraControl.enableTorch(false)
        }
        reading = false
        retry = false
        showingSummary = false
        captureInterruptedByResize = false
        tapFocusTime = 0L
        session.clear()
        summaryContainer.animate().cancel()
        summary.text = ""
        summaryContainer.alpha = 1f
        summaryContainer.visibility = View.GONE
        guide.visibility = View.VISIBLE
        status.text = liveGuideMessage()
        pauseCameraForReview()
        if (photoMode) showPhotoReady()
        updateCaptureControls()
        super.onStop()
    }

    override fun onDestroy() {
        generation.incrementAndGet()
        cancelPendingFocus()
        cameraProvider?.unbind(*listOfNotNull(preview, imageCapture).toTypedArray())
        photoTask?.cancel(true)
        worker.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_IMPORT_PHOTOS = "app.kardo.scan.IMPORT_PHOTOS"
        const val EXTRA_SECURITY_GRID = "app.kardo.scan.SECURITY_GRID"
        const val EXTRA_BANK = "app.kardo.scan.BANK"
        const val EXTRA_PRODUCT = "app.kardo.scan.PRODUCT"
        const val EXTRA_TYPE = "app.kardo.scan.TYPE"
        const val EXTRA_NETWORK = "app.kardo.scan.NETWORK"
        const val EXTRA_TIER = "app.kardo.scan.TIER"
        const val EXTRA_MANUAL = "app.kardo.scan.MANUAL"
        const val EXTRA_NUMBER = "app.kardo.scan.NUMBER"
        const val EXTRA_EXPIRY = "app.kardo.scan.EXPIRY"
        const val EXTRA_NAME = "app.kardo.scan.NAME"
        const val EXTRA_CVV = "app.kardo.scan.CVV"
        private const val FOCUS_TIMEOUT_MS = 850L
        private const val VIEWPORT_SETTLE_MS = 180L
        private const val STATE_PORTRAIT_FRAME = "scan.portraitFrame"
        private const val STATE_PHOTO_MODE = "scan.photoMode"
    }
}
