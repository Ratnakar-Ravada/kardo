package app.kardo.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import app.kardo.vault.CardValidation
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.util.Collections
import java.util.TreeMap

/** Optional debit-card grid fields. Empty grids do not inflate inputs until explicitly expanded. */
class SecurityGridEditor(context: Context, initial: Map<String, String>) : LinearLayout(context) {
    private val entries = linkedMapOf<String, TextInputEditText>()
    private val cells = linkedMapOf<String, TextInputLayout>()
    private var pendingInitial = initial.toSortedMap()
    private var expanded = initial.isNotEmpty()
    private var extraVisible = initial.keys.any { it.length == 1 && it[0] in 'Q'..'Z' }
    private val content = context.column()
    private val grid = SecurityGridLayout(context)
    private val summary = context.label("", 12f, Palette.muted)
    private val toggle = actionButton("") { toggleExpanded() }
    private val extra = actionButton("") { toggleExtra() }

    init {
        require(CardValidation.isValidSecurityGrid(initial)) { "Invalid security grid" }
        orientation = VERTICAL
        protectGridState()
        addView(toggle, LayoutParams(-1, -2))
        addSpace(6)
        summary.protectGridState()
        addView(summary, LayoutParams(-1, -2))
        content.protectGridState()
        content.addSpace(12)
        content.addView(context.label("Match the letters on your debit card. Leave unused cells blank.", 12f, Palette.muted))
        content.addSpace(12)
        content.addView(grid, LayoutParams(-1, -2))
        val actions = context.row()
        actions.addView(extra, LayoutParams(0, -2, 1f))
        actions.addView(actionButton("Clear grid") { clear() }, LayoutParams(0, -2, 1f).apply {
            marginStart = context.dp(8)
        })
        content.addView(actions)
        content.visibility = if (expanded) View.VISIBLE else View.GONE
        addView(content, LayoutParams(-1, -2))
        if (expanded) ensureEntries()
        updateSummary()
    }

    fun values(): Map<String, String> {
        val result = TreeMap<String, String>()
        entries.forEach { (letter, field) ->
            field.text?.toString()?.takeIf { it.isNotEmpty() }?.let { result[letter] = it }
        }
        require(CardValidation.isValidSecurityGrid(result)) { "Invalid security grid" }
        return Collections.unmodifiableMap(result)
    }

    fun clear() {
        pendingInitial.clear()
        entries.values.forEach { it.text?.clear() }
        updateSummary()
    }

    private fun toggleExpanded() {
        expanded = !expanded
        if (expanded) ensureEntries()
        content.visibility = if (expanded) View.VISIBLE else View.GONE
        updateSummary()
    }

    private fun ensureEntries() {
        if (entries.isNotEmpty()) return
        ('A'..'P').forEach(::addEntry)
        if (extraVisible) ('Q'..'Z').forEach(::addEntry)
        pendingInitial.clear()
        rebuildGrid()
    }

    private fun addEntry(letter: Char) {
        val key = letter.toString()
        val layout = TextInputLayout(context).apply {
            hint = key
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            val radius = context.dp(12).toFloat()
            setBoxCornerRadii(radius, radius, radius, radius)
            boxStrokeColor = Palette.teal
            defaultHintTextColor = ColorStateList.valueOf(Palette.blue)
            protectGridState()
        }
        val field = TextInputEditText(context).apply {
            id = View.generateViewId()
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            transformationMethod = null // Already authenticated: allow checking scanned values before saving.
            imeOptions = EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            isSingleLine = true
            gravity = Gravity.CENTER
            typeface = Typeface.MONOSPACE
            textSize = 16f
            setTextColor(Palette.text)
            minHeight = context.dp(56)
            setPadding(context.dp(6), paddingTop, context.dp(6), paddingBottom)
            setSelectAllOnFocus(true)
            filters = arrayOf(ASCII_DIGITS, InputFilter.LengthFilter(4))
            protectGridState()
            contentDescription = "Security grid $key"
            filterTouchesWhenObscured = true
            setText(pendingInitial[key].orEmpty())
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = updateSummary()
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        entries[key] = field
        cells[key] = layout
        layout.addView(field, LayoutParams(-1, -2))
    }

    private fun toggleExtra() {
        if (extraVisible) {
            ('Q'..'Z').forEach { letter ->
                val key = letter.toString()
                entries.remove(key)?.text?.clear()
                cells.remove(key)
            }
        } else ('Q'..'Z').forEach(::addEntry)
        extraVisible = !extraVisible
        rebuildGrid()
        updateSummary()
    }

    private fun rebuildGrid() {
        grid.removeAllViews()
        cells.values.forEach { grid.addCell(it) }
        val inputs = entries.values.toList()
        inputs.forEachIndexed { index, edit ->
            edit.nextFocusForwardId = inputs.getOrNull(index + 1)?.id ?: View.NO_ID
            edit.imeOptions = (if (index == inputs.lastIndex) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT) or
                EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
    }

    private fun updateSummary() {
        val count = entries.values.count { !it.text.isNullOrEmpty() }
        summary.text = if (count == 0) "Optional letter–number grid on the back of some debit cards"
            else "$count ${if (count == 1) "cell" else "cells"} added · check each letter before saving"
        toggle.text = "Security grid · optional  ${if (expanded) "⌃" else "⌄"}"
        toggle.contentDescription = "${if (expanded) "Collapse" else "Expand"} security grid, $count cells added"
        toggle.stateDescription = if (expanded) "Expanded" else "Collapsed"
        extra.text = if (extraVisible) "Remove Q–Z" else "Add Q–Z"
        extra.contentDescription = if (extraVisible) "Remove and clear security grid cells Q to Z" else "Add security grid cells Q to Z"
    }

    private fun actionButton(title: String, action: () -> Unit) = MaterialButton(context).apply {
        text = title
        isAllCaps = false
        textSize = 13f
        minWidth = 0
        minimumWidth = 0
        minHeight = context.dp(48)
        minimumHeight = context.dp(48)
        insetTop = 0
        insetBottom = 0
        cornerRadius = context.dp(14)
        setPadding(context.dp(10), context.dp(8), context.dp(10), context.dp(8))
        backgroundTintList = ColorStateList.valueOf(Palette.raised)
        setTextColor(Palette.teal)
        protectGridState()
        pressMotion()
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            action()
        }
    }

    private companion object {
        val ASCII_DIGITS = InputFilter { source, start, end, _, _, _ ->
            if ((start until end).all { source[it] in '0'..'9' }) null else ""
        }
    }
}
