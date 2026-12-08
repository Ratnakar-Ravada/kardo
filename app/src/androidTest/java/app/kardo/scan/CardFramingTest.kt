package app.kardo.scan

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.View
import android.widget.Button
import androidx.camera.view.PreviewView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.kardo.MainActivity
import app.kardo.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CardFramingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Before
    fun allowCameraForThisDeviceTest() {
        instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, Manifest.permission.CAMERA)
    }

    @Test
    fun visibleGuideAndNormalizedCropHaveTheSameEdgesInBothOrientations() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val guide = ScanGuideView(activity)
                guide.layout(0, 0, 400, 520)
                CardFrameOrientation.entries.forEach { orientation ->
                    guide.setFrameOrientation(orientation, animate = false)
                    val crop = guide.normalizedRegion()
                    assertEquals(orientation.ratio, crop.width() * guide.width / (crop.height() * guide.height), .001f)
                    val bitmap = Bitmap.createBitmap(400, 520, Bitmap.Config.ARGB_8888)
                    try {
                        guide.draw(Canvas(bitmap))
                        val left = (crop.left * guide.width).toInt()
                        val right = (crop.right * guide.width).toInt()
                        val top = (crop.top * guide.height).toInt()
                        val bottom = (crop.bottom * guide.height).toInt()
                        val centerX = (crop.centerX() * guide.width).toInt()
                        val centerY = (crop.centerY() * guide.height).toInt()
                        assertEquals(0, Color.alpha(bitmap.getPixel(centerX, centerY)))
                        assertTrue(Color.alpha(bitmap.getPixel(left - 3, centerY)) > 0)
                        assertEquals(0, Color.alpha(bitmap.getPixel(left + 3, centerY)))
                        assertTrue(Color.alpha(bitmap.getPixel(right + 3, centerY)) > 0)
                        assertEquals(0, Color.alpha(bitmap.getPixel(right - 3, centerY)))
                        assertTrue(Color.alpha(bitmap.getPixel(centerX, top - 3)) > 0)
                        assertEquals(0, Color.alpha(bitmap.getPixel(centerX, top + 3)))
                        assertTrue(Color.alpha(bitmap.getPixel(centerX, bottom + 3)) > 0)
                        assertEquals(0, Color.alpha(bitmap.getPixel(centerX, bottom - 3)))
                    } finally { bitmap.recycle() }
                }
                guide.layout(0, 0, 800, 180)
                val narrow = guide.normalizedRegion()
                assertTrue(narrow.left >= 0 && narrow.top >= 0 && narrow.right <= 1 && narrow.bottom <= 1)
            }
        }
    }

    @Test
    fun orientationControlKeepsPreviewSizeAndRemembersOnlyTheFramePreference() {
        ActivityScenario.launch(ScanActivity::class.java).use { scenario ->
            assertTrue(await(scenario) { it.findViewById<View>(R.id.scan_preview).height > 0 })
            var originalWidth = 0
            var originalHeight = 0
            scenario.onActivity { activity ->
                val preview = activity.findViewById<View>(R.id.scan_preview)
                originalWidth = preview.width
                originalHeight = preview.height
                val guide = activity.findViewById<ScanGuideView>(R.id.scan_guide)
                val control = activity.findViewById<Button>(R.id.scan_frame_orientation)
                assertEquals(CardFrameOrientation.LANDSCAPE, guide.frameOrientation)
                assertEquals(activity.getString(R.string.scan_frame_landscape), control.stateDescription)
                control.performClick()
                assertEquals(CardFrameOrientation.PORTRAIT, guide.frameOrientation)
                assertEquals(activity.getString(R.string.scan_frame_portrait), control.stateDescription)
                assertFalse(control.isSaveEnabled)
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val preview = activity.findViewById<View>(R.id.scan_preview)
                assertEquals(originalWidth, preview.width)
                assertEquals(originalHeight, preview.height)
                val guide = activity.findViewById<ScanGuideView>(R.id.scan_guide)
                assertTrue(guide.normalizedRegion().height() * guide.height > guide.normalizedRegion().width() * guide.width)
            }
            scenario.recreate()
            scenario.onActivity { activity ->
                assertEquals(CardFrameOrientation.PORTRAIT, activity.findViewById<ScanGuideView>(R.id.scan_guide).frameOrientation)
                activity.findViewById<Button>(R.id.scan_frame_orientation).performClick()
                assertEquals(CardFrameOrientation.LANDSCAPE, activity.findViewById<ScanGuideView>(R.id.scan_guide).frameOrientation)
            }
        }
    }

    @Test
    fun pendingCaptureDisablesAndGuardsFrameChanges() {
        ActivityScenario.launch(ScanActivity::class.java).use { scenario ->
            val ready = await(scenario, 10_000) { activity ->
                activity.findViewById<Button>(R.id.scan_capture).isEnabled &&
                    activity.findViewById<PreviewView>(R.id.scan_preview).previewStreamState.value == PreviewView.StreamState.STREAMING
            }
            assumeTrue("This device must have an available camera for the capture-state check", ready)
            scenario.onActivity { activity ->
                val guide = activity.findViewById<ScanGuideView>(R.id.scan_guide)
                val original = guide.frameOrientation
                activity.findViewById<Button>(R.id.scan_capture).performClick()
                val control = activity.findViewById<Button>(R.id.scan_frame_orientation)
                assertFalse(control.isEnabled)
                control.performClick() // Also exercise the listener's guard against programmatic clicks.
                assertEquals(original, guide.frameOrientation)
            }
        }
    }

    private fun await(scenario: ActivityScenario<ScanActivity>, timeout: Long = 5_000, predicate: (ScanActivity) -> Boolean): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            scenario.onActivity { ready = predicate(it) }
            if (ready) return true
            SystemClock.sleep(20)
        }
        return false
    }
}
