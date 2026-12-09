package app.kardo.ui

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.viewpager2.widget.ViewPager2
import app.kardo.MainActivity
import app.kardo.vault.CardRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Tests the real dialog host with synthetic records; no existing wallet is unlocked. */
@RunWith(AndroidJUnit4::class)
class CardDetailsDialogTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val card = CardRecord(number = "4111111111111111", expiry = "12/30", cvv = "123",
        holder = "ALEX EXAMPLE", label = "Household card", owner = "Alex")

    @Test
    fun weightedBodyFillsTheRealDialogAndKeepsFieldsAndFooterVisible() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val fixture = show(scenario)
            try {
                scenario.onActivity { activity ->
                    val decor = fixture.dialog.window!!.decorView
                    assertTrue(fixture.body.height >= decor.height * .90f)
                    assertTrue(fixture.body.width >= decor.width * .90f)
                    val remaining = fixture.body.height - fixture.body.paddingTop - fixture.body.paddingBottom -
                        fixture.header.height - fixture.footer.height
                    assertEquals(remaining, fixture.details.height)
                    val pager = descendants(fixture.details).filterIsInstance<ViewPager2>().single()
                    assertTrue(pager.height >= fixture.details.height - activity.dp(112))
                    val viewport = Rect().also { assertTrue(pager.getGlobalVisibleRect(it)) }
                    for (key in listOf("number", "expiry", "cvv", "holder", "label")) {
                        val field = fixture.details.findViewWithTag<View>("card-copy:$key")
                        val visible = Rect()
                        assertTrue("$key must be visible without scrolling", field.getGlobalVisibleRect(visible))
                        assertTrue("$key must fit inside the page", viewport.contains(visible))
                        assertTrue("$key must not be clipped", visible.height() >= field.height - 1)
                    }
                    val footer = Rect().also { assertTrue(fixture.footer.getGlobalVisibleRect(it)) }
                    val body = Rect().also { assertTrue(fixture.body.getGlobalVisibleRect(it)) }
                    assertTrue(footer.bottom >= body.bottom - fixture.body.paddingBottom - 1)
                    assertTrue(fixture.dialog.window!!.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                }
            } finally {
                scenario.onActivity { fixture.dialog.dismiss() }
            }
        }
    }

    @Test
    fun dismissingTheRealDialogScrubsRevealedViewsAndDisablesHeldActions() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val copies = mutableListOf<String>()
            val fixture = show(scenario, copies::add)
            try {
                scenario.onActivity { fixture.details.reveal(card) }
                instrumentation.waitForIdleSync()
                lateinit var tile: View
                lateinit var texts: List<TextView>
                scenario.onActivity {
                    tile = fixture.details.findViewWithTag("card-copy:number")
                    texts = descendants(fixture.details).filterIsInstance<TextView>()
                    assertTrue(texts.any { it.text.toString().replace(" ", "") == card.number })
                    tile.performClick()
                    assertEquals(listOf("number"), copies)
                    fixture.dialog.dismiss()
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity {
                    assertFalse(fixture.details.isRevealed)
                    assertTrue(texts.all { it.text.isEmpty() && it.contentDescription.isNullOrEmpty() })
                    tile.performClick()
                    assertEquals(listOf("number"), copies)
                    assertFalse(tile.isEnabled)
                }
            } finally {
                scenario.onActivity { fixture.dialog.dismiss() }
            }
        }
    }

    private fun show(scenario: ActivityScenario<MainActivity>, copy: (String) -> Unit = {}): Fixture {
        lateinit var fixture: Fixture
        scenario.onActivity { activity ->
            val body = activity.column().apply { pad(16) }
            val header = activity.label("Household card", 20f)
            val details = CardDetailsView(activity, card, onCopy = copy)
            val footer = activity.label("Reveal · Share", 16f)
            body.addView(header, LinearLayout.LayoutParams(-1, activity.dp(52)))
            body.addView(details, LinearLayout.LayoutParams(-1, 0, 1f))
            body.addView(footer, LinearLayout.LayoutParams(-1, activity.dp(52)))
            val dialog = CardDetailsDialog(activity, body)
            fixture = Fixture(dialog, body, details, header, footer)
            dialog.show()
            details.selectPage(1, smooth = false)
        }
        instrumentation.waitForIdleSync()
        return fixture
    }

    private data class Fixture(val dialog: CardDetailsDialog, val body: LinearLayout,
        val details: CardDetailsView, val header: View, val footer: View)

    private fun descendants(view: View): List<View> = buildList {
        add(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) addAll(descendants(view.getChildAt(index)))
    }
}
