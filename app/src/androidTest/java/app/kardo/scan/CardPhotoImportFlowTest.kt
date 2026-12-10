package app.kardo.scan

import android.app.Activity
import android.app.Instrumentation
import android.content.ClipData
import android.content.ClipDescription
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inspector.WindowInspector
import android.widget.Button
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.kardo.R
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the actual activity/result boundary using only generated photos and chooser results. */
@RunWith(AndroidJUnit4::class)
class CardPhotoImportFlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun photoEntryUsesOnlyLocalImageSelectionAndKeepsManualEntryVisibleAfterCancel() {
        val grantsBefore = persistedGrants()
        withChooser { monitor ->
            ActivityScenario.launch<ScanActivity>(importIntent()).use { scenario ->
                assertTrue(await(scenario) { monitor.choices.size == 1 && it.findViewById<TextView>(R.id.scan_status).text.contains("no photo", ignoreCase = true) })
                assertLocalImageChooser(monitor.choices.single())
                scenario.onActivity { activity ->
                    assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                    assertEquals("Use camera", activity.findViewById<Button>(R.id.scan_source_button).text.toString())
                    val manual = activity.findViewById<Button>(R.id.scan_manual)
                    assertTrue(manual.isEnabled)
                    assertTrue(manual.getGlobalVisibleRect(Rect()))
                    assertFalse(manual.isSaveEnabled)
                    activity.findViewById<Button>(R.id.scan_capture).performClick()
                }
                assertTrue(await(scenario) { monitor.choices.size == 2 })
                assertLocalImageChooser(monitor.choices.last())
                assertEquals(0, monitor.cameraPermissionRequests.get())
            }
        }
        assertEquals(grantsBefore, persistedGrants())
    }

    @Test
    fun canceledPhotoEntryCanReturnTheExistingManualEditorResult() {
        withChooser { monitor ->
            ActivityScenario.launchActivityForResult<ScanActivity>(importIntent()).use { scenario ->
                assertTrue(await(scenario) { activity ->
                    monitor.choices.isNotEmpty() &&
                        activity.findViewById<Button>(R.id.scan_manual).let { it.isShown && it.isEnabled } &&
                        activity.findViewById<TextView>(R.id.scan_status).text.contains("no photo", ignoreCase = true)
                })
                scenario.onActivity { it.findViewById<Button>(R.id.scan_manual).performClick() }
                assertManualResult(scenario.result)
            }
        }
    }

    @Test
    fun cameraEntryCanSwitchToTheSameLocalPhotoChooser() {
        withChooser { monitor ->
            ActivityScenario.launch(ScanActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val source = activity.findViewById<Button>(R.id.scan_source_button)
                    assertEquals("Choose photos", source.text.toString())
                    assertTrue(source.isEnabled)
                    source.performClick()
                }
                assertTrue(await(scenario) { monitor.choices.size == 1 })
                assertLocalImageChooser(monitor.choices.single())
                scenario.onActivity {
                    assertEquals("Use camera", it.findViewById<Button>(R.id.scan_source_button).text.toString())
                }
            }
        }
    }

    @Test
    fun nonCardPhotoExplainsTheProblemAndLetsTheUserChooseAgain() {
        withChooser(result = { index -> if (index == 0) photoResult("blank") else canceled() }) { monitor ->
            ActivityScenario.launchActivityForResult<ScanActivity>(importIntent()).use { scenario ->
                assertTrue("A blank photo must not be accepted as a card", await(scenario, 45_000) { dialogRoot("No card details found") != null })
                scenario.onActivity {
                    val dialog = checkNotNull(dialogRoot("No card details found"))
                    val text = descendants(dialog).filterIsInstance<TextView>().map { it.text.toString() }.toList()
                    assertTrue(text.any { it.contains("card", ignoreCase = true) && (it.contains("may not", ignoreCase = true) || it.contains("unclear", ignoreCase = true)) })
                    assertEquals("Choose photos", dialog.findViewById<Button>(android.R.id.button1).text.toString())
                    assertEquals("Enter manually", dialog.findViewById<Button>(android.R.id.button2).text.toString())
                    assertEquals("Cancel", dialog.findViewById<Button>(android.R.id.button3).text.toString())
                    dialog.findViewById<Button>(android.R.id.button1).performClick()
                }
                assertTrue(await(scenario) { activity ->
                    monitor.choices.size == 2 &&
                        activity.findViewById<Button>(R.id.scan_manual).let { it.isShown && it.isEnabled } &&
                        activity.findViewById<TextView>(R.id.scan_status).text.contains("no photo", ignoreCase = true)
                })
                scenario.onActivity { it.findViewById<Button>(R.id.scan_manual).performClick() }
                assertManualResult(scenario.result)
            }
        }
    }

    @Test
    fun unreadablePhotoCanGoDirectlyToManualEntryWithoutInventingFields() {
        val grantsBefore = persistedGrants()
        withChooser(result = { photoResult("unreadable") }) { monitor ->
            ActivityScenario.launchActivityForResult<ScanActivity>(importIntent()).use { scenario ->
                assertTrue(await(scenario) { dialogRoot("Couldn’t open photo") != null })
                scenario.onActivity {
                    val dialog = checkNotNull(dialogRoot("Couldn’t open photo"))
                    dialog.findViewById<Button>(android.R.id.button2).performClick()
                }
                assertManualResult(scenario.result)
                assertEquals(0, monitor.cameraPermissionRequests.get())
            }
        }
        assertEquals(grantsBefore, persistedGrants())
    }

    @Test
    fun selectedFrontAndBackAreMergedAndReturnedOnlyAfterReview() {
        val grantsBefore = persistedGrants()
        withChooser(result = { photosResult("front", "back") }) { monitor ->
            ActivityScenario.launchActivityForResult<ScanActivity>(importIntent()).use { scenario ->
                assertTrue("Both generated sides should finish reading", await(scenario, 60_000) {
                    it.findViewById<Button>(R.id.scan_review).let { review -> review.isShown && review.isEnabled }
                })
                assertEquals(1, monitor.choices.size)
                scenario.onActivity { activity ->
                    val summary = activity.findViewById<TextView>(R.id.scan_summary).text.toString()
                    assertTrue(summary.contains("1111"))
                    assertFalse(summary.replace(" ", "").contains("4111111111111111"))
                    activity.findViewById<Button>(R.id.scan_review).performClick()
                }
                val result = scenario.result
                assertEquals(Activity.RESULT_OK, result.resultCode)
                val data = checkNotNull(result.resultData)
                assertEquals("4111111111111111", data.getStringExtra(ScanActivity.EXTRA_NUMBER))
                assertEquals("12/31", data.getStringExtra(ScanActivity.EXTRA_EXPIRY))
                assertEquals("RATNAKAR RAVADA", data.getStringExtra(ScanActivity.EXTRA_NAME))
                assertEquals("007", data.getStringExtra(ScanActivity.EXTRA_CVV))
                assertFalse(data.getBooleanExtra(ScanActivity.EXTRA_MANUAL, false))
                assertEquals(0, monitor.cameraPermissionRequests.get())
            }
        }
        assertEquals(grantsBefore, persistedGrants())
    }

    @Test
    fun leavingTheAppClearsImportedDetailsAndRecreationDoesNotReadThePhotoAgain() {
        withChooser(result = { photoResult("front") }) { monitor ->
            ActivityScenario.launch<ScanActivity>(importIntent()).use { scenario ->
                assertTrue(await(scenario, 45_000) {
                    it.findViewById<Button>(R.id.scan_review).let { review -> review.isShown && review.isEnabled }
                })
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.moveToState(Lifecycle.State.RESUMED)
                scenario.onActivity { activity ->
                    assertFalse(activity.findViewById<Button>(R.id.scan_review).isShown)
                    val summary = activity.findViewById<TextView>(R.id.scan_summary).text.toString()
                    assertFalse(summary.contains("RATNAKAR RAVADA"))
                    assertFalse(summary.contains("1111"))
                    assertFalse(summary.contains("12/31"))
                    assertTrue(activity.findViewById<Button>(R.id.scan_manual).isShown)
                }
                scenario.recreate()
                scenario.onActivity { activity ->
                    assertFalse(activity.findViewById<Button>(R.id.scan_review).isShown)
                    assertTrue(activity.findViewById<Button>(R.id.scan_manual).isShown)
                }
                assertEquals("Recreation must require a fresh, explicit selection", 1, monitor.choices.size)
            }
        }
    }

    private fun importIntent() = Intent(context, ScanActivity::class.java).putExtra(ScanActivity.EXTRA_IMPORT_PHOTOS, true)

    private fun assertLocalImageChooser(intent: Intent) {
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
        assertEquals("image/*", intent.type)
        assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE))
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
    }

    private fun assertManualResult(result: Instrumentation.ActivityResult) {
        assertEquals(Activity.RESULT_OK, result.resultCode)
        val data = result.resultData
        assertNotNull(data)
        assertTrue(data!!.getBooleanExtra(ScanActivity.EXTRA_MANUAL, false))
        assertNull(data.getStringExtra(ScanActivity.EXTRA_NUMBER))
        assertNull(data.getStringExtra(ScanActivity.EXTRA_CVV))
    }

    private fun persistedGrants() = context.contentResolver.persistedUriPermissions.map { it.uri.toString() }.toSet()

    private fun photoUri(kind: String) = Uri.parse("content://app.kardo.test.generated-card-photos/$kind")

    private fun photoResult(kind: String) = Instrumentation.ActivityResult(Activity.RESULT_OK,
        Intent().setData(photoUri(kind)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))

    private fun photosResult(vararg kinds: String): Instrumentation.ActivityResult {
        val clips = ClipData(ClipDescription("Generated card fixtures", arrayOf("image/png")), ClipData.Item(photoUri(kinds.first())))
        kinds.drop(1).forEach { clips.addItem(ClipData.Item(photoUri(it))) }
        return Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().apply {
            clipData = clips
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
    }

    private fun canceled() = Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)

    private inline fun withChooser(
        noinline result: (Int) -> Instrumentation.ActivityResult = { canceled() },
        block: (ChooserMonitor) -> Unit,
    ) {
        val monitor = ChooserMonitor(result)
        instrumentation.addMonitor(monitor)
        try {
            block(monitor)
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    private class ChooserMonitor(private val result: (Int) -> Instrumentation.ActivityResult) : Instrumentation.ActivityMonitor() {
        val choices = CopyOnWriteArrayList<Intent>()
        val cameraPermissionRequests = AtomicInteger()

        override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
            if (intent.action == Intent.ACTION_OPEN_DOCUMENT) {
                val index = choices.size
                choices += Intent(intent)
                return result(index)
            }
            if (intent.action == "android.content.pm.action.REQUEST_PERMISSIONS") {
                if (intent.getStringArrayExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES")?.contains(android.Manifest.permission.CAMERA) == true) {
                    cameraPermissionRequests.incrementAndGet()
                }
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
            return null
        }
    }

    private fun dialogRoot(title: String): View? = WindowInspector.getGlobalWindowViews().firstOrNull { root ->
        descendants(root).filterIsInstance<TextView>().any { it.isShown && it.text.toString() == title }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }

    private fun await(scenario: ActivityScenario<ScanActivity>, timeout: Long = 5_000, predicate: (ScanActivity) -> Boolean): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            scenario.onActivity { ready = predicate(it) }
            if (ready) return true
            SystemClock.sleep(25)
        }
        return false
    }
}
