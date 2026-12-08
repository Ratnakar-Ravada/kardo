package app.kardo.ui

import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.GridLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.kardo.MainActivity
import com.google.android.material.button.MaterialButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SecurityGridViewTest {
    @Test
    fun maskedTilesExposeOnlyLettersAndRequestLetterOnlyCopy() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val copied = mutableListOf<String>()
                val view = SecurityGridView(activity, linkedMapOf("B" to "0007", "A" to "0014"), onCopy = { copied += it })
                val all = descendants(view)
                val tiles = all.filter { it.isClickable }
                assertEquals(listOf("Authenticate to copy security grid A", "Authenticate to copy security grid B"), tiles.map { it.contentDescription })
                assertFalse(all.filterIsInstance<TextView>().any { it.text.toString() in setOf("0007", "0014") })
                assertFalse(all.any { it.contentDescription?.contains("0007") == true || it.contentDescription?.contains("0014") == true })
                assertTrue(tiles.all { it.minimumHeight >= activity.dp(48) })
                assertTrue(all.filter { it is TextView || it.isClickable || it === view }.all { !it.isSaveEnabled })
                tiles.first().performClick()
                assertEquals(listOf("A"), copied)

                view.clear()
                tiles.first().performClick()
                assertEquals(listOf("A"), copied)
                assertTrue(descendants(view).filterIsInstance<TextView>().isEmpty())
            }
        }
    }

    @Test
    fun revealedTilesPreserveZerosAndAdaptWhenWidthOrFontSizeChanges() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val values = ('A'..'H').associate { it.toString() to "0007" }
                val view = SecurityGridView(activity, values, masked = false) { }
                measure(view, activity.dp(320))
                val grid = descendants(view).filterIsInstance<GridLayout>().single()
                assertEquals(4, grid.columnCount)
                measure(view, activity.dp(150))
                assertTrue(grid.columnCount < 4)
                assertTrue((0 until grid.childCount).all { grid.getChildAt(it).measuredWidth >= activity.dp(48) })
                measure(view, activity.dp(320))
                assertEquals(4, grid.columnCount)
                assertEquals(8, descendants(view).filterIsInstance<TextView>().count { it.text.toString() == "0007" })

                val scaledContext = activity.createConfigurationContext(Configuration(activity.resources.configuration).apply { fontScale = 2f })
                val largeText = SecurityGridView(scaledContext, values, masked = false) { }
                measure(largeText, scaledContext.dp(320))
                assertTrue(descendants(largeText).filterIsInstance<GridLayout>().single().columnCount < 4)
                largeText.clear()
                assertFalse(descendants(largeText).filterIsInstance<TextView>().any { it.text.toString() == "0007" })
            }
        }
    }

    @Test
    fun emptyEditorIsLazyAndEnforcesDigitLengthWithoutLosingZeros() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val editor = SecurityGridEditor(activity, emptyMap())
                assertTrue(descendants(editor).filterIsInstance<EditText>().isEmpty())
                assertTrue(editor.values().isEmpty())
                button(editor, "Security grid · optional  ⌄").performClick()
                assertEquals(16, descendants(editor).filterIsInstance<EditText>().size)
                input(editor, "A").setText("0007")
                input(editor, "B").setText("12345")
                input(editor, "C").setText("١٢٣")
                assertEquals(mapOf("A" to "0007", "B" to "1234"), editor.values())
                assertTrue(descendants(editor).filterIsInstance<EditText>().all { !it.isSaveEnabled })
                button(editor, "Security grid · optional  ⌃").performClick()
                assertEquals("0007", editor.values()["A"])
                button(editor, "Security grid · optional  ⌄").performClick()
                assertEquals("0007", input(editor, "A").text.toString())
                button(editor, "Clear grid").performClick()
                assertTrue(editor.values().isEmpty())
            }
        }
    }

    @Test
    fun scannedExtraCellsOpenEditorAndAddingRemovingExtraCellsPreservesBase() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val editor = SecurityGridEditor(activity, mapOf("A" to "0007", "R" to "0012"))
                assertEquals(26, descendants(editor).filterIsInstance<EditText>().size)
                assertEquals(mapOf("A" to "0007", "R" to "0012"), editor.values())
                input(editor, "P").setText("0099")
                button(editor, "Remove Q–Z").performClick()
                assertEquals(mapOf("A" to "0007", "P" to "0099"), editor.values())
                assertEquals(16, descendants(editor).filterIsInstance<EditText>().size)
                button(editor, "Add Q–Z").performClick()
                assertEquals("0007", input(editor, "A").text.toString())
                assertEquals("0099", input(editor, "P").text.toString())
                assertTrue(input(editor, "R").text.isNullOrEmpty())
                input(editor, "Z").setText("0001")
                assertEquals(listOf("A", "P", "Z"), editor.values().keys.toList())
                editor.clear()
                assertTrue(editor.values().isEmpty())
            }
        }
    }

    private fun input(editor: SecurityGridEditor, letter: String) = descendants(editor).filterIsInstance<EditText>()
        .single { it.contentDescription == "Security grid $letter" }

    private fun button(view: View, title: String) = descendants(view).filterIsInstance<MaterialButton>()
        .single { it.text.toString() == title }

    private fun measure(view: View, width: Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
    }

    private fun descendants(view: View): List<View> = buildList {
        add(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) addAll(descendants(view.getChildAt(index)))
    }
}
