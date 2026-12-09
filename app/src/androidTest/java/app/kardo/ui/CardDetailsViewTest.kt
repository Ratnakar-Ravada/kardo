package app.kardo.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.viewpager2.widget.ViewPager2
import app.kardo.MainActivity
import app.kardo.R
import app.kardo.vault.CardRecord
import com.google.android.material.button.MaterialButton
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises synthetic records only; these tests never unlock or capture an existing vault. */
@RunWith(AndroidJUnit4::class)
class CardDetailsViewTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun horizontalSwipesPageBothWaysWithoutOpeningCopyingOrRevealing() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val copies = mutableListOf<String>()
            val reveals = mutableListOf<Boolean>()
            var opens = 0
            val view = install(scenario, onCopy = copies::add, onOpen = { opens++ }, onReveal = reveals::add)
            awaitPage(scenario, view, 0)
            swipe(scenario, view, forward = true)
            awaitPage(scenario, view, 1)
            swipe(scenario, view, forward = true)
            awaitPage(scenario, view, 2)
            swipe(scenario, view, forward = false)
            awaitPage(scenario, view, 1)
            swipe(scenario, view, forward = false)
            awaitPage(scenario, view, 0)
            scenario.onActivity {
                assertTrue(copies.isEmpty())
                assertEquals(0, opens)
                assertFalse(reveals.contains(true))
                assertFalse(view.isRevealed)
            }
        }
    }

    @Test
    fun labelledTabsProvideSelectedAccessibleAlternativeToSwiping() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val view = install(scenario)
            awaitPage(scenario, view, 0)
            for ((index, title) in listOf("Card", "Details", "Grid", "About").withIndex()) {
                scenario.onActivity {
                    val tab = tab(view, title)
                    assertTrue(tab.isFocusable)
                    assertTrue(tab.minimumHeight >= view.context.dp(48))
                    tab.performClick()
                }
                awaitPage(scenario, view, index)
                scenario.onActivity {
                    assertTrue(tab(view, title).isSelected)
                    assertTrue(tab(view, title).createAccessibilityNodeInfo().isSelected)
                }
            }
        }
    }

    @Test
    fun maskedDetailsAndGridRouteOnlyFieldKeysToTheOwner() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val copies = mutableListOf<String>()
            val view = install(scenario, onCopy = copies::add)
            scenario.onActivity { view.selectPage(1, smooth = false) }
            awaitPage(scenario, view, 1)
            scenario.onActivity {
                assertMasked(view, sampleCard)
                assertTrue(descendants(view).filter { it is TextView || it.isClickable }.all {
                    !it.isSaveEnabled && !it.isSaveFromParentEnabled &&
                        it.importantForAutofill == View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS &&
                        it.importantForContentCapture == View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
                })
                for (key in listOf("number", "expiry", "cvv", "holder", "label")) {
                    copyTile(view, key).performClick()
                }
                assertEquals(listOf("number", "expiry", "cvv", "holder", "label"), copies)
                view.selectPage(2, smooth = false)
            }
            awaitPage(scenario, view, 2)
            scenario.onActivity {
                assertMasked(view, sampleCard)
                descendants(view).single { it.contentDescription == "Authenticate to copy security grid A" }.performClick()
                assertEquals("grid:A", copies.last())
                view.selectPage(3, smooth = false)
            }
            awaitPage(scenario, view, 3)
            scenario.onActivity {
                copyTile(view, "bank").performClick()
                copyTile(view, "owner").performClick()
                assertEquals(listOf("bank", "owner"), copies.takeLast(2))
                assertFalse(view.isRevealed)
            }
        }
    }

    @Test
    fun optionalMissingFieldsStayDisabledAndAnEmptyGridDoesNotCreateAPage() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val copies = mutableListOf<String>()
            val card = sampleCard.copy(expiry = "", cvv = "", holder = "", label = "", securityGrid = emptyMap())
            val view = install(scenario, card = card, onCopy = copies::add)
            scenario.onActivity {
                assertEquals(listOf("Card", "Details", "About"), descendants(view).filterIsInstance<MaterialButton>().map { it.text.toString() })
                view.selectPage(1, smooth = false)
            }
            awaitPage(scenario, view, 1)
            scenario.onActivity {
                for (key in listOf("expiry", "cvv", "holder", "label")) {
                    val tile = copyTile(view, key)
                    assertFalse(tile.isEnabled)
                    tile.performClick()
                }
                assertTrue(copies.isEmpty())
                copyTile(view, "number").performClick()
                assertEquals(listOf("number"), copies)
            }
        }
    }

    @Test
    fun revealUsesLatestRecordAndPageExitOrHideScrubsOldPlaintextViews() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val changed = mutableListOf<Boolean>()
            val view = install(scenario, onReveal = changed::add)
            val latest = sampleCard.copy(number = "5555555555554444", cvv = "847", network = "Mastercard")
            var oldText = emptyList<TextView>()
            scenario.onActivity { view.selectPage(1, smooth = false) }
            awaitPage(scenario, view, 1)
            scenario.onActivity {
                view.reveal(latest)
                assertTrue(view.isRevealed)
                assertTrue(strings(view).any { digits(it).contains(latest.number) })
                assertTrue(strings(view).any { it.contains(latest.cvv) })
                oldText = descendants(view).filterIsInstance<TextView>().filter { hasSecret(it.text.toString(), latest) }
                assertTrue(oldText.isNotEmpty())
                view.selectPage(0, smooth = false)
            }
            awaitPage(scenario, view, 0)
            scenario.onActivity {
                assertFalse(view.isRevealed)
                assertFalse(oldText.any { hasSecret(it.text.toString(), latest) })
                assertMasked(view, latest)
                assertTrue(changed.contains(true))
                assertEquals(false, changed.last())
                view.selectPage(1, smooth = false)
            }
            awaitPage(scenario, view, 1)
            scenario.onActivity {
                view.reveal(latest)
                oldText = descendants(view).filterIsInstance<TextView>().filter { hasSecret(it.text.toString(), latest) }
                view.hide()
                assertFalse(view.isRevealed)
                assertMasked(view, latest)
                assertFalse(oldText.any { hasSecret(it.text.toString(), latest) })
            }
        }
    }

    @Test
    fun revealExpiresAfterFifteenSecondsAndScrubsHeldPlaintextViews() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val changes = mutableListOf<Boolean>()
            val view = install(scenario, onReveal = changes::add)
            var heldText = emptyList<TextView>()
            scenario.onActivity { view.selectPage(1, smooth = false) }
            awaitPage(scenario, view, 1)
            scenario.onActivity {
                view.reveal(sampleCard)
                assertTrue(view.isRevealed)
                heldText = descendants(view).filterIsInstance<TextView>().filter { hasSecret(it.text.toString(), sampleCard) }
                assertTrue(heldText.isNotEmpty())
            }
            await(scenario, timeoutMillis = 17_000, pollMillis = 100) { !view.isRevealed }
            scenario.onActivity {
                assertMasked(view, sampleCard)
                assertFalse(heldText.any { hasSecret(it.text.toString(), sampleCard) })
                assertEquals(false, changes.last())
            }
        }
    }

    @Test
    fun clearAndPermanentDetachInvalidateHeldCopyViewsAndRevealedText() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            for (detach in listOf(false, true)) {
                val copies = mutableListOf<String>()
                val view = install(scenario, onCopy = copies::add)
                scenario.onActivity { view.selectPage(1, smooth = false) }
                awaitPage(scenario, view, 1)
                scenario.onActivity { activity ->
                    view.reveal(sampleCard)
                    val heldCopy = copyTile(view, "number")
                    val heldText = descendants(view).filterIsInstance<TextView>().toList()
                    assertTrue(heldText.any { hasSecret(it.text.toString(), sampleCard) })
                    if (detach) activity.setContentView(FrameLayout(activity)) else view.clear()
                    heldCopy.performClick()
                    assertTrue(copies.isEmpty())
                    assertFalse(view.isRevealed)
                    assertFalse(heldCopy.isEnabled)
                    assertFalse(heldText.any { hasSecret(it.text.toString(), sampleCard) })
                    assertFalse(heldText.any { it.text.toString().contains(sampleCard.holder) })
                    assertMasked(view, sampleCard)
                }
            }
        }
    }

    @Test
    fun compactCoreActionsFitWithoutScrollingAndSyntheticPreviewIsOptional() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            for (compact in listOf(false, true)) {
                val view = install(scenario, compact = compact)
                awaitPage(scenario, view, 0)
                scenario.onActivity {
                    captureSyntheticPreview(view, if (compact) "kardo-card-front-compact.png" else "kardo-card-front.png")
                    view.selectPage(1, smooth = false)
                }
                awaitPage(scenario, view, 1)
                scenario.onActivity {
                    for (key in listOf("number", "expiry", "cvv", "holder", "label")) {
                        val tile = copyTile(view, key)
                        assertTrue("$key should be visible without vertical scrolling (compact=$compact)", fullyVisible(tile))
                        assertTrue("$key needs a 48 dp touch target", tile.height >= view.context.dp(48))
                    }
                    captureSyntheticPreview(view, if (compact) "kardo-card-details-compact.png" else "kardo-card-details.png")
                }
            }
        }
    }

    @Test
    fun largeTextCompactDetailsCanScrollToActionsWithoutChangingHorizontalPage() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val copies = mutableListOf<String>()
            val view = install(scenario, compact = true, fontScale = 2f, onCopy = copies::add)
            scenario.onActivity { view.selectPage(1, smooth = false) }
            awaitPage(scenario, view, 1)
            scenario.onActivity {
                val pager = pager(view)
                drag(pager, pager.width * .5f, pager.height * .8f, pager.width * .5f, pager.height * .2f)
            }
            awaitPage(scenario, view, 1)
            scenario.onActivity {
                assertTrue(copies.isEmpty())
                val nickname = copyTile(view, "label")
                nickname.requestRectangleOnScreen(Rect(0, 0, nickname.width, nickname.height), true)
            }
            await(scenario) { fullyVisible(copyTile(view, "label")) }
            scenario.onActivity {
                copyTile(view, "label").performClick()
                assertEquals(listOf("label"), copies)
                assertMasked(view, sampleCard)
            }
        }
    }

    private fun install(
        scenario: ActivityScenario<MainActivity>,
        card: CardRecord = sampleCard,
        compact: Boolean = false,
        fontScale: Float = 1f,
        onCopy: (String) -> Unit = {},
        onOpen: (() -> Unit)? = null,
        onReveal: (Boolean) -> Unit = {},
    ): CardDetailsView {
        lateinit var view: CardDetailsView
        scenario.onActivity { activity ->
            val context: Context = if (fontScale == 1f) activity else ContextThemeWrapper(
                activity.createConfigurationContext(Configuration(activity.resources.configuration).apply { this.fontScale = fontScale }),
                R.style.Theme_Kardo,
            )
            view = CardDetailsView(context, card, favorite = true, compact = compact,
                onCopy = onCopy, onOpen = onOpen, onRevealChanged = onReveal)
            val host = FrameLayout(activity).apply {
                setBackgroundColor(Palette.background)
                addView(view, FrameLayout.LayoutParams(context.dp(360), context.dp(if (compact) 264 else 560), Gravity.CENTER))
            }
            activity.setContentView(host)
        }
        await(scenario) { view.isLaidOut && pager(view).width > 0 && pager(view).height > 0 }
        return view
    }

    private fun swipe(scenario: ActivityScenario<MainActivity>, view: CardDetailsView, forward: Boolean) {
        scenario.onActivity {
            val pager = pager(view)
            val start = if (forward) .82f else .18f
            val end = if (forward) .18f else .82f
            drag(pager, pager.width * start, pager.height * .5f, pager.width * end, pager.height * .5f)
        }
    }

    private fun drag(view: View, startX: Float, startY: Float, endX: Float, endY: Float) {
        val down = SystemClock.uptimeMillis()
        fun event(action: Int, fraction: Float, time: Long) {
            MotionEvent.obtain(down, time, action, startX + (endX - startX) * fraction,
                startY + (endY - startY) * fraction, 0).also {
                view.dispatchTouchEvent(it)
                it.recycle()
            }
        }
        event(MotionEvent.ACTION_DOWN, 0f, down)
        for (step in 1..12) event(MotionEvent.ACTION_MOVE, step / 12f, down + step * 16L)
        event(MotionEvent.ACTION_UP, 1f, down + 208)
    }

    private fun awaitPage(scenario: ActivityScenario<MainActivity>, view: CardDetailsView, page: Int) =
        await(scenario) { view.currentPage == page && pager(view).scrollState == ViewPager2.SCROLL_STATE_IDLE }

    private fun await(
        scenario: ActivityScenario<MainActivity>,
        timeoutMillis: Long = 5_000,
        pollMillis: Long = 16,
        condition: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMillis
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            var matched = false
            scenario.onActivity { matched = condition() }
            if (matched) return
            SystemClock.sleep(pollMillis)
        }
        scenario.onActivity { assertTrue("UI should settle into the expected state", condition()) }
    }

    private fun tab(view: View, title: String) = descendants(view).filterIsInstance<MaterialButton>()
        .single { it.text.toString() == title }

    private fun copyTile(view: View, key: String): View {
        val matches = descendants(view).filter { it.tag == "card-copy:$key" }
        return matches.singleOrNull() ?: matches.single { it.getGlobalVisibleRect(Rect()) }
    }

    private fun pager(view: View) = descendants(view).filterIsInstance<ViewPager2>().single()

    private fun fullyVisible(view: View): Boolean {
        val rect = Rect()
        return view.isShown && view.width > 0 && view.height > 0 && view.getLocalVisibleRect(rect) &&
            rect.width() >= view.width - 1 && rect.height() >= view.height - 1
    }

    private fun strings(view: View) = descendants(view).flatMap { child ->
        listOfNotNull((child as? TextView)?.text?.toString(), child.contentDescription?.toString())
    }

    private fun assertMasked(view: View, card: CardRecord) {
        assertFalse("Protected values must not remain in page text or accessibility descriptions", strings(view).any { hasSecret(it, card) })
    }

    private fun hasSecret(text: String, card: CardRecord) = digits(text).contains(card.number) ||
        (card.cvv.isNotBlank() && text.contains(card.cvv)) || card.securityGrid.values.any { text.contains(it) }

    private fun digits(text: String) = text.filter(Char::isDigit)

    private fun descendants(view: View): List<View> = buildList {
        add(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) addAll(descendants(view.getChildAt(index)))
    }

    private fun captureSyntheticPreview(view: CardDetailsView, name: String) {
        if (InstrumentationRegistry.getArguments().getString("kardo.capturePreview") != "true") return
        check(view.width > 0 && view.height > 0)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap).apply { drawColor(Palette.background) }
            view.draw(canvas)
            File(view.context.cacheDir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bitmap.recycle()
        }
    }

    private val sampleCard = CardRecord(
        number = "4111111111111111", expiry = "12/30", holder = "SAM SAMPLE", label = "Travel essentials",
        owner = "Sam", bank = "HDFC Bank", product = "Regalia Gold", cardType = "Credit", network = "Visa",
        tier = "Signature", cvv = "729", securityGrid = mapOf("A" to "0014", "B" to "0007"),
    )
}
