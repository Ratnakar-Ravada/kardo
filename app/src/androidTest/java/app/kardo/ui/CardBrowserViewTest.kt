package app.kardo.ui

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.kardo.MainActivity
import app.kardo.vault.CardRecord
import app.kardo.vault.VaultData
import com.google.android.material.button.MaterialButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CardBrowserViewTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun largeCollectionsInflateOnlyVisibleRowsAndDebounceSearch() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var browser: CardBrowserView
            scenario.onActivity { activity ->
                browser = CardBrowserView(activity, syntheticVault(1_000), false, {}, { _, _ -> }, {})
                activity.setContentView(browser)
            }
            SystemClock.sleep(100)
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                val recycler = descendants(browser).filterIsInstance<RecyclerView>().single()
                assertEquals(1_000, recycler.adapter!!.itemCount)
                assertTrue(recycler.childCount in 1..30)
                descendants(browser).filterIsInstance<EditText>().single().setText("Travel 0999")
            }
            awaitItemCount(scenario, browser, 1)
            scenario.onActivity {
                val recycler = descendants(browser).filterIsInstance<RecyclerView>().single()
                assertEquals(1, recycler.adapter!!.itemCount)
                browser.clear()
                assertNull(recycler.adapter)
                assertTrue(descendants(browser).filterIsInstance<EditText>().single().text.isEmpty())
            }
        }
    }

    @Test
    fun compactSearchWaitsForSubmissionAndLimitsResultsToThree() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var browser: CardBrowserView
            scenario.onActivity { activity ->
                browser = CardBrowserView(activity, syntheticVault(8), true, {}, { _, _ -> }, {})
                activity.setContentView(browser)
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                val recycler = descendants(browser).filterIsInstance<RecyclerView>().single()
                assertEquals(0, recycler.adapter!!.itemCount)
                descendants(browser).filterIsInstance<EditText>().single().setText("Travel")
                assertEquals(0, recycler.adapter!!.itemCount)
                browser.submitSearch()
            }
            awaitItemCount(scenario, browser, 3)
        }
    }

    @Test
    fun compactGridChooserMasksValuesAndRoutesLetterCopyToTheOwner() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var browser: CardBrowserView
            val copies = mutableListOf<Pair<String, String>>()
            val card = CardRecord(number = "4111111111111111", expiry = "12/30", securityGrid = mapOf("A" to "0007", "B" to "0012"))
            scenario.onActivity { activity ->
                browser = CardBrowserView(activity, VaultData(cards = listOf(card)), true, {}, { id, key -> copies += id to key }, {})
                activity.setContentView(browser)
                browser.submitSearch()
            }
            awaitItemCount(scenario, browser, 1)
            scenario.onActivity {
                assertTrue(descendants(browser).filterIsInstance<SecurityGridView>().isEmpty())
                descendants(browser).filterIsInstance<MaterialButton>().single { it.text.toString() == "Security grid · 2 cells" }.performClick()
                val grid = descendants(browser).filterIsInstance<SecurityGridView>().single()
                assertTrue(descendants(grid).filterIsInstance<TextView>().none { it.text.toString() in setOf("0007", "0012") })
                val tile = descendants(grid).single { it.contentDescription == "Authenticate to copy security grid A" }
                tile.performClick()
                assertEquals(listOf(card.id to "grid:A"), copies)
                browser.clear()
                tile.performClick()
                assertEquals(listOf(card.id to "grid:A"), copies)
                assertTrue(descendants(grid).filterIsInstance<TextView>().isEmpty())
            }
        }
    }

    private fun awaitItemCount(scenario: ActivityScenario<MainActivity>, browser: CardBrowserView, expected: Int) {
        val deadline = SystemClock.uptimeMillis() + 5_000
        var count = -1
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity {
                count = descendants(browser).filterIsInstance<RecyclerView>().single().adapter!!.itemCount
            }
            if (count == expected) return
            SystemClock.sleep(20)
        }
        assertEquals("RecyclerView should finish committing its submitted list", expected, count)
    }

    private fun syntheticVault(count: Int): VaultData = VaultData(cards = List(count) { index ->
        CardRecord(number = "4111111111111111", expiry = "12/30", label = "Travel ${index.toString().padStart(4, '0')}", cvv = "123")
    })

    private fun descendants(view: View): List<View> = buildList {
        add(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) addAll(descendants(view.getChildAt(index)))
    }
}
