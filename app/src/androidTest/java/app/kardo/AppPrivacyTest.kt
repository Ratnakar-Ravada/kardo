package app.kardo

import android.Manifest
import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Rect
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.view.WindowManager
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.provider.Settings
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.xmlpull.v1.XmlPullParser
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class AppPrivacyTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun installedAppHasNoNetworkPermissionOrAutomaticBackup() {
        val info = packageInfo(PackageManager.GET_PERMISSIONS)

        assertFalse(Manifest.permission.INTERNET in info.requestedPermissions.orEmpty())
        val mediaPermissions = setOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
            Manifest.permission.MANAGE_EXTERNAL_STORAGE,
        )
        assertTrue("Photo import must use only the selected URI grants", info.requestedPermissions.orEmpty().none { it in mediaPermissions })
        assertEquals(0, context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
        val providers = packageInfo(PackageManager.GET_PROVIDERS or PackageManager.GET_META_DATA).providers.orEmpty()
        assertFalse(providers.any { it.metaData?.containsKey("androidx.emoji2.text.EmojiCompatInitializer") == true })
    }

    @Test
    fun allOwnedScreensAreExcludedFromRecentsAndPrivateScreensCannotBeLaunchedExternally() {
        val info = packageInfo(PackageManager.GET_ACTIVITIES)
        val activities = info.activities.orEmpty().associateBy { it.name }

        val screens = setOf("MainActivity", "QuickCopyActivity", "scan.ScanActivity")
        for (screen in screens) {
            val activity = activities.getValue("${context.packageName}.$screen")
            assertTrue(activity.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS != 0)
            assertEquals(screen == "MainActivity", activity.exported)
        }
    }

    @Test
    fun mainWindowSetsSecureFlag() {
        val intent = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
        ActivityScenario.launch<Activity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
            }
        }
    }

    @Test
    fun offlineLandingOpensOnlyKardosAppSettings() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val opened = AtomicReference<Intent>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Settings.ACTION_APPLICATION_DETAILS_SETTINGS) return null
                opened.set(Intent(intent))
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            val intent = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
            ActivityScenario.launch<Activity>(intent).use { scenario ->
                scenario.onActivity { activity ->
                    val views = descendants(activity.window.decorView).filterIsInstance<TextView>().toList()
                    val title = views.single { it.text.toString() == context.getString(R.string.offline_assurance_title) }
                    assertTrue(title.getGlobalVisibleRect(Rect()))
                    views.single { it.text.toString() == context.getString(R.string.offline_assurance_settings) }.performClick()
                }
                assertEquals("package:${context.packageName}", opened.get()?.dataString)
            }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }

    @Test
    fun cloudAndDeviceTransferRulesExcludeAllBackupDomains() {
        val exclusions = mutableMapOf<String, MutableSet<String>>()
        context.resources.getXml(R.xml.data_extraction_rules).use { parser ->
            var mode: String? = null
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG) {
                    when (parser.name) {
                        "cloud-backup", "device-transfer" -> mode = parser.name
                        "exclude" -> {
                            val section = checkNotNull(mode)
                            val path = parser.getAttributeValue(null, "path")
                            val domain = checkNotNull(parser.getAttributeValue(null, "domain"))
                            if (path == ".") exclusions.getOrPut(section) { mutableSetOf() }.add(domain)
                        }
                    }
                }
            }
        }
        val domains = setOf(
            "root", "file", "database", "sharedpref", "external", "device_root",
            "device_file", "device_database", "device_sharedpref",
        )
        assertEquals(domains, exclusions["cloud-backup"])
        assertEquals(domains, exclusions["device-transfer"])
    }

    @Suppress("DEPRECATION")
    private fun packageInfo(flags: Int) =
        context.packageManager.getPackageInfo(context.packageName, flags)
}
