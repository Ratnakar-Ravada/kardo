package app.kardo.ui

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.kardo.vault.CardValidation

/** The owning screen controls authentication. A tile requests a letter, never copies a value itself. */
class SecurityGridView(
    context: Context,
    values: Map<String, String>,
    masked: Boolean = true,
    onCopy: (String) -> Unit,
) : LinearLayout(context) {
    private val grid = SecurityGridLayout(context)

    init {
        require(CardValidation.isValidSecurityGrid(values)) { "Invalid security grid" }
        orientation = VERTICAL
        protectGridState()
        values.toSortedMap().forEach { (letter, value) ->
            val tile = context.column().apply {
                gravity = Gravity.CENTER
                minimumHeight = context.dp(72)
                minimumWidth = context.dp(48)
                pad(4, 10)
                ripple(Palette.raised, 14)
                pressMotion()
                protectGridState()
                isFocusable = true
                filterTouchesWhenObscured = true
                contentDescription = if (masked) "Authenticate to copy security grid $letter"
                    else "Copy security grid $letter, $value"
                addView(context.label(letter, 12f, Palette.blue, true).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    protectGridState()
                })
                addSpace(6)
                addView(context.label(if (masked) "••••" else value, 17f, Palette.teal, true).apply {
                    typeface = Typeface.MONOSPACE
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    protectGridState()
                })
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onCopy(letter)
                }
            }
            grid.addCell(tile)
        }
        addView(grid, LayoutParams(-1, -2))
    }

    /** The owning screen may clear a revealed grid when locking or dismissing it. */
    fun clear() {
        fun clearChild(view: View) {
            view.animate().cancel()
            view.setOnClickListener(null)
            view.isClickable = false
            view.isEnabled = false
            view.contentDescription = null
            if (view is TextView) view.text = ""
            if (view is ViewGroup) for (index in 0 until view.childCount) clearChild(view.getChildAt(index))
        }
        clearChild(grid)
        grid.removeAllViews()
    }
}

/** Four equal columns on normal widths, with fewer columns when 48 dp targets would not fit. */
internal class SecurityGridLayout(context: Context) : GridLayout(context) {
    private var mappedChildren = -1
    private val valuePaint = Paint().apply {
        typeface = Typeface.MONOSPACE
        textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 17f, resources.displayMetrics)
    }

    init {
        columnCount = 4
        alignmentMode = ALIGN_BOUNDS
        protectGridState()
    }

    fun addCell(view: View) {
        addView(view, cellParams(childCount, columnCount))
        mappedChildren = -1
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val available = (MeasureSpec.getSize(widthSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
        val minCellWidth = maxOf(context.dp(56), kotlin.math.ceil(valuePaint.measureText("0000")).toInt() + context.dp(24))
        val columns = if (MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED) 4
            else ((available + context.dp(8)) / (minCellWidth + context.dp(8))).coerceIn(1, 4)
        if (columnCount != columns || mappedChildren != childCount) {
            // Clear the old explicit count before moving cells across columns. GridLayout rejects
            // a smaller count while its previous child spans still refer to the old final column.
            columnCount = UNDEFINED
            for (index in 0 until childCount) getChildAt(index).layoutParams = cellParams(index, columns)
            columnCount = columns
            mappedChildren = childCount
        }
        super.onMeasure(widthSpec, heightSpec)
    }

    private fun cellParams(index: Int, columns: Int) = LayoutParams(
        spec(index / columns, TOP), spec(index % columns, FILL, 1f),
    ).apply {
        width = 0
        height = ViewGroup.LayoutParams.WRAP_CONTENT
        leftMargin = if (index % columns == 0) 0 else context.dp(4)
        rightMargin = if (index % columns == columns - 1) 0 else context.dp(4)
        bottomMargin = context.dp(8)
    }
}

internal fun View.protectGridState() {
    isSaveEnabled = false
    isSaveFromParentEnabled = false
    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
}
