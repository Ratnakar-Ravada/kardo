package app.kardo.ui

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import app.kardo.catalog.CardCatalog
import app.kardo.catalog.CardField
import app.kardo.catalog.CardQuery
import app.kardo.vault.CardRecord
import app.kardo.vault.VaultData
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/** A session-only browser. The caller authenticates before constructing it and owns sensitive actions. */
class CardBrowserView(
    private val activity: AppCompatActivity,
    data: VaultData,
    private val compact: Boolean,
    private val onOpen: (String) -> Unit,
    private val onCopy: (id: String, fieldKey: String) -> Unit,
    private val onShare: (String) -> Unit,
    private val dense: Boolean = false,
) : LinearLayout(activity) {
    private var cardData = data
    private var groupBy: CardField? = null
    private val filters = linkedMapOf<CardField, Set<String>>()
    private var submitted = !compact
    private var cleared = false
    private var dialog: Dialog? = null
    private val activeGridViews = mutableSetOf<SecurityGridView>()
    private val results = activity.column()
    private val resultAdapter = ResultsAdapter()
    private val resultList = RecyclerView(activity).apply {
        layoutManager = LinearLayoutManager(activity)
        adapter = resultAdapter
        itemAnimator = null
        isSaveEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        recycledViewPool.setMaxRecycledViews(1, 8)
    }
    private val search = TextInputEditText(activity)
    private val groupButton = button("Group · All cards") { chooseGroup() }
    private val filterButton = button("Filters") { chooseFilterField() }
    private var denseControlsButton: View? = null
    private val summary = activity.label("", 12f, Palette.muted).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val renderQuery = Runnable { render() }
    private var searchFocusRequested = false
    private var focusObserver: ViewTreeObserver? = null
    private var focusListener: ViewTreeObserver.OnWindowFocusChangeListener? = null
    private val showSearchKeyboard = Runnable {
        if (searchFocusRequested && !cleared && isAttachedToWindow) {
            if (hasWindowFocus()) {
                stopWatchingWindowFocus()
                search.requestFocus()
                WindowCompat.getInsetsController(activity.window, search).show(WindowInsetsCompat.Type.ime())
                searchFocusRequested = false
            } else watchWindowFocus()
        }
    }

    init {
        orientation = VERTICAL
        isSaveEnabled = false
        isSaveFromParentEnabled = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        val queryLayout = TextInputLayout(activity).apply {
            hint = "Name or card number"
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            setBoxCornerRadii(activity.dp(18).toFloat(), activity.dp(18).toFloat(), activity.dp(18).toFloat(), activity.dp(18).toFloat())
            boxStrokeColor = Palette.teal
            defaultHintTextColor = ColorStateList.valueOf(Palette.muted)
            isSaveEnabled = false
            addView(search.apply {
                textSize = 16f
                setTextColor(Palette.text)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                isSingleLine = true
                isSaveEnabled = false
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                setSelectAllOnFocus(false)
                contentDescription = "Search cards or card number"
                filters = arrayOf(android.text.InputFilter.LengthFilter(120))
            }, LayoutParams(-1, -2))
        }
        val searchRow = activity.row()
        searchRow.addView(queryLayout, LayoutParams(0, -2, 1f))
        if (!compact && dense) {
            searchRow.addView(activity.iconButton("search", "Search cards") {
                if (!cleared) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    submitSearch()
                }
            }.apply {
                isFocusable = true
                isSaveEnabled = false
                filterTouchesWhenObscured = true
            }, LayoutParams(activity.dp(48), activity.dp(48)).apply { marginStart = activity.dp(8) })
            denseControlsButton = activity.iconButton("more", "Group and filter cards") {
                if (!cleared) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    chooseDenseControls()
                }
            }.apply {
                isFocusable = true
                isSaveEnabled = false
                filterTouchesWhenObscured = true
            }.also { searchRow.addView(it, LayoutParams(activity.dp(48), activity.dp(48)).apply { marginStart = activity.dp(8) }) }
        } else {
            searchRow.addView(button("Search") { submitSearch() }.apply {
                setTextColor(Palette.background)
                backgroundTintList = ColorStateList.valueOf(Palette.teal)
            }, LayoutParams(activity.dp(88), activity.dp(56)).apply { marginStart = activity.dp(8) })
        }
        addView(searchRow)
        addSpace(12)
        if (!compact && !dense) {
            val controls = activity.row()
            controls.addView(groupButton, LayoutParams(0, activity.dp(48), 1f))
            controls.addView(filterButton, LayoutParams(0, activity.dp(48), 1f).apply { marginStart = activity.dp(10) })
            addView(controls)
            addSpace(12)
        }
        addView(summary)
        addSpace(12)
        val resultContainer = FrameLayout(activity).apply {
            addView(resultList, FrameLayout.LayoutParams(-1, -1))
            addView(results, FrameLayout.LayoutParams(-1, -2))
        }
        addView(resultContainer, LayoutParams(-1, 0, 1f))
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (cleared) return
                if (!compact) {
                    removeCallbacks(renderQuery)
                    postDelayed(renderQuery, 150)
                }
                else if (submitted) {
                    submitted = false
                    render()
                }
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        search.setOnEditorActionListener { _, action, event ->
            if (action == EditorInfo.IME_ACTION_SEARCH || (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_UP)) {
                submitSearch()
                true
            } else false
        }
        updateControls()
        render()
    }

    fun requestSearchFocus() {
        if (cleared) return
        search.requestFocus()
        searchFocusRequested = true
        removeCallbacks(showSearchKeyboard)
        post(showSearchKeyboard)
    }

    private fun watchWindowFocus() {
        if (focusListener != null) return
        val observer = viewTreeObserver
        val listener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            if (focused) {
                stopWatchingWindowFocus()
                post(showSearchKeyboard)
            }
        }
        focusObserver = observer
        focusListener = listener
        observer.addOnWindowFocusChangeListener(listener)
    }

    private fun stopWatchingWindowFocus() {
        val listener = focusListener ?: return
        val observer = focusObserver
        if (observer?.isAlive == true) observer.removeOnWindowFocusChangeListener(listener)
        val current = viewTreeObserver
        if (current !== observer && current.isAlive) current.removeOnWindowFocusChangeListener(listener)
        focusObserver = null
        focusListener = null
    }

    fun submitSearch() {
        if (cleared) return
        searchFocusRequested = false
        removeCallbacks(showSearchKeyboard)
        stopWatchingWindowFocus()
        removeCallbacks(renderQuery)
        submitted = true
        activity.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(search.windowToken, 0)
        search.clearFocus()
        render()
    }

    /** Removes session data, typed queries, and any open filter dialog. */
    fun clear() {
        cleared = true
        searchFocusRequested = false
        removeCallbacks(showSearchKeyboard)
        stopWatchingWindowFocus()
        removeCallbacks(renderQuery)
        dialog?.dismiss()
        dialog = null
        denseControlsButton?.apply {
            setOnClickListener(null)
            isEnabled = false
            contentDescription = null
            stateDescription = null
        }
        cardData = VaultData()
        filters.clear()
        search.text?.clear()
        results.removeAllViews()
        activeGridViews.forEach { it.clear() }
        activeGridViews.clear()
        resultList.adapter = null
        resultAdapter.submitList(null)
        resultList.recycledViewPool.clear()
        summary.text = ""
    }

    override fun onDetachedFromWindow() {
        clear()
        super.onDetachedFromWindow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (searchFocusRequested) post(showSearchKeyboard)
    }

    private fun render() {
        if (cleared) return
        removeCallbacks(renderQuery)
        results.removeAllViews()
        if (compact && !submitted) {
            resultList.visibility = View.GONE
            resultAdapter.submitList(emptyList())
            summary.text = "Press Search to see up to three matching cards."
            return
        }
        val cards = CardQuery.filter(cardData.cards, search.text?.toString().orEmpty(), filters)
        val visible = if (compact) cards.take(3) else cards
        summary.text = when {
            cards.isEmpty() -> "No matching cards"
            compact -> "${visible.size} of ${cards.size} ${if (cards.size == 1) "match" else "matches"}"
            else -> "${cards.size} ${if (cards.size == 1) "card" else "cards"}"
        }
        if (cards.isEmpty()) {
            resultList.visibility = View.GONE
            resultAdapter.submitList(emptyList())
            results.visibility = View.VISIBLE
            results.addView(activity.column().apply {
                pad(20)
                background = activity.shape(Palette.surface, 20, true)
                addView(activity.label("Nothing here yet", 18f, bold = true))
                addSpace(8)
                addView(activity.label(if (cardData.cards.isEmpty()) "Add or scan a card to start your collection." else "Try a different keyword, card number, or filter.", 14f, Palette.muted))
                if (filters.isNotEmpty()) {
                    addSpace(12)
                    addView(button("Clear filters") {
                        filters.clear()
                        updateControls()
                        render()
                    })
                }
            })
            return
        }
        results.visibility = View.GONE
        resultList.visibility = View.VISIBLE
        val rows = mutableListOf<ResultRow>()
        CardQuery.group(visible, if (compact) null else groupBy).forEach { (name, members) ->
            if (!compact && groupBy != null) rows.add(ResultRow.Heading(name))
            members.forEach { rows.add(ResultRow.Card(it)) }
        }
        resultAdapter.submitList(rows)
    }

    private sealed class ResultRow(val key: String) {
        data class Heading(val title: String) : ResultRow("heading/$title")
        data class Card(val card: CardRecord) : ResultRow("card/${card.id}")
    }

    private inner class ResultsAdapter : ListAdapter<ResultRow, RecyclerView.ViewHolder>(RowDiff) {
        private val ids = mutableMapOf<String, Long>()
        private var nextId = 0L

        init { setHasStableIds(true) }

        override fun getItemId(position: Int): Long = ids.getOrPut(getItem(position).key) { nextId++ }

        override fun getItemViewType(position: Int): Int = when {
            getItem(position) is ResultRow.Heading -> 0
            compact -> 2
            else -> 1
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            return when (viewType) {
                0 -> HeadingHolder(activity.label("", 16f, Palette.blue, true).apply {
                    layoutParams = RecyclerView.LayoutParams(-1, -2).apply {
                        topMargin = activity.dp(8)
                        bottomMargin = activity.dp(12)
                    }
                })
                1 -> CardHolder()
                else -> DetailHolder(FrameLayout(activity).apply {
                    layoutParams = RecyclerView.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(12) }
                })
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (holder) {
                is HeadingHolder -> holder.title.text = (getItem(position) as ResultRow.Heading).title
                is CardHolder -> holder.bind((getItem(position) as ResultRow.Card).card)
                is DetailHolder -> {
                    clearResultView(holder.container)
                    holder.container.removeAllViews()
                    holder.container.addView(detailedResult((getItem(position) as ResultRow.Card).card))
                }
            }
        }

        override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
            when (holder) {
                is CardHolder -> holder.clear()
                is DetailHolder -> {
                    clearResultView(holder.container)
                    holder.container.removeAllViews()
                }
            }
            super.onViewRecycled(holder)
        }
    }

    private class HeadingHolder(val title: TextView) : RecyclerView.ViewHolder(title)
    private class DetailHolder(val container: FrameLayout) : RecyclerView.ViewHolder(container)

    private inner class CardHolder : RecyclerView.ViewHolder(activity.row()) {
        private val line = itemView as LinearLayout
        private val title = activity.label("", 16f, bold = true)
        private val classification = activity.label("", 12f, Palette.muted)
        private val number = activity.label("", 12f, Palette.muted)
        private var recordId: String? = null
        private val share = button("Share") { recordId?.let(onShare) }

        init {
            line.pad(14)
            line.ripple()
            line.pressMotion()
            line.layoutParams = RecyclerView.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(12) }
            line.addView(Glyph(activity, "card"), LayoutParams(activity.dp(30), activity.dp(30)))
            line.addView(activity.column().apply {
                addView(title)
                addSpace(6)
                addView(classification)
                addSpace(5)
                addView(number)
            }, LayoutParams(0, -2, 1f).apply { marginStart = activity.dp(12) })
            line.addView(share, LayoutParams(activity.dp(74), activity.dp(48)))
            line.setOnClickListener { recordId?.let(onOpen) }
        }

        fun bind(card: CardRecord) {
            recordId = card.id
            title.text = CardQuery.displayName(card)
            classification.text = listOf(card.bank, card.network, card.tier)
                .filter(String::isNotBlank).joinToString(" · ").ifBlank { "Card" }
            number.text = "••••  ${card.number.takeLast(4)}${if (card.cardType.isBlank()) "" else "  ·  ${card.cardType}"}${if (card.securityGrid.isEmpty()) "" else "  ·  Grid"}"
            share.contentDescription = "Share ${CardQuery.displayName(card)}, ending ${card.number.takeLast(4)}"
            line.contentDescription = "Open ${CardQuery.displayName(card)}, ending ${card.number.takeLast(4)}"
        }

        fun clear() {
            recordId = null
            title.text = ""
            classification.text = ""
            number.text = ""
            line.contentDescription = ""
            share.contentDescription = "Share"
        }
    }

    private object RowDiff : DiffUtil.ItemCallback<ResultRow>() {
        override fun areItemsTheSame(oldItem: ResultRow, newItem: ResultRow): Boolean = oldItem.key == newItem.key
        override fun areContentsTheSame(oldItem: ResultRow, newItem: ResultRow): Boolean = oldItem == newItem
    }

    private fun detailedResult(card: CardRecord): View = activity.column().apply {
        pad(16)
        background = activity.shape(Palette.surface, 20, true)
        val heading = activity.row()
        heading.addView(activity.column().apply {
            addView(activity.label(CardQuery.displayName(card), 17f, bold = true))
            val classification = listOf(card.bank, card.product, card.network, card.tier, card.cardType)
                .filter(String::isNotBlank).distinct().joinToString(" · ")
            if (classification.isNotEmpty()) {
                addSpace(6)
                addView(activity.label(classification, 11f, Palette.muted))
            }
        }, LayoutParams(0, -2, 1f))
        heading.addView(button("Share") { onShare(card.id) }.apply {
            contentDescription = "Share ${CardQuery.displayName(card)}, ending ${card.number.takeLast(4)}"
        }, LayoutParams(activity.dp(74), activity.dp(48)))
        addView(heading)
        addSpace(12)
        addView(copyLine(card, "number", "Card number", card.number.chunked(4).joinToString(" ")))
        val shortFields = activity.row()
        shortFields.addView(copyLine(card, "expiry", "Expiry", card.expiry), LayoutParams(0, -2, 1f))
        shortFields.addView(copyLine(card, "cvv", "CVV", card.cvv), LayoutParams(0, -2, 1f).apply { marginStart = activity.dp(8) })
        addView(shortFields)
        addView(copyLine(card, "holder", "Name on card", card.holder))
        addView(copyLine(card, "label", "Nickname", card.label))
        if (card.securityGrid.isNotEmpty()) {
            addSpace(8)
            addView(securityGridChooser(card), LayoutParams(-1, -2))
        }
    }

    private fun securityGridChooser(card: CardRecord): View = activity.column().apply {
        val body = activity.column().apply { visibility = View.GONE }
        var openedGrid: SecurityGridView? = null
        lateinit var toggle: MaterialButton
        val title = "Security grid · ${card.securityGrid.size} ${if (card.securityGrid.size == 1) "cell" else "cells"}"
        toggle = button(title) {
            val visible = openedGrid
            if (visible == null) {
                val grid = SecurityGridView(activity, card.securityGrid, masked = true) { letter ->
                    onCopy(card.id, "grid:$letter")
                }
                openedGrid = grid
                activeGridViews += grid
                body.removeAllViews()
                body.addSpace(10)
                body.addView(activity.label("Choose a letter. Authenticate to copy its value.", 12f, Palette.muted))
                body.addSpace(10)
                body.addView(grid, LayoutParams(-1, -2))
                body.visibility = View.VISIBLE
                toggle.text = "Hide security grid"
                toggle.stateDescription = "Expanded"
            } else {
                visible.clear()
                activeGridViews -= visible
                openedGrid = null
                body.removeAllViews()
                body.visibility = View.GONE
                toggle.text = title
                toggle.stateDescription = "Collapsed"
            }
        }.apply {
            contentDescription = "Choose a security grid letter for card ending ${card.number.takeLast(4)}, ${card.securityGrid.size} cells"
            stateDescription = "Collapsed"
        }
        addView(toggle, LayoutParams(-1, -2))
        addView(body, LayoutParams(-1, -2))
    }

    private fun clearResultView(view: View) {
        if (view is SecurityGridView) {
            activeGridViews -= view
            view.clear()
        } else if (view is ViewGroup) {
            for (index in 0 until view.childCount) clearResultView(view.getChildAt(index))
        }
        view.setOnClickListener(null)
        view.isClickable = false
        view.setOnTouchListener(null)
        view.contentDescription = null
        if (view is TextView) view.text = ""
    }

    private fun copyLine(card: CardRecord, key: String, title: String, value: String): View = activity.row().apply {
        pad(8, 8)
        val copyValue = CardShareSheet.value(card, key)
        addView(activity.column().apply {
            addView(activity.label(title.uppercase(), 9f, Palette.muted, true))
            addSpace(6)
            addView(activity.label(value.ifBlank { "Not added" }, if (key == "number") 17f else 14f).apply {
                if (key == "number") typeface = Typeface.MONOSPACE
                isSaveEnabled = false
            })
        }, LayoutParams(0, -2, 1f))
        val copy = activity.iconButton("copy", "Copy $title from card ending ${card.number.takeLast(4)}") { onCopy(card.id, key) }.apply {
            isEnabled = copyValue.isNotBlank()
            alpha = if (isEnabled) 1f else .3f
        }
        addView(copy, LayoutParams(activity.dp(48), activity.dp(48)))
    }

    private fun chooseDenseControls() {
        if (cleared) return
        val options = mutableListOf("Group cards", "Filter cards")
        if (filters.isNotEmpty()) options += "Clear filters"
        showSecure(MaterialAlertDialogBuilder(activity).setTitle("Group and filter cards")
            .setItems(options.toTypedArray()) { active, position ->
                active.dismiss()
                if (cleared) return@setItems
                when (position) {
                    0 -> chooseGroup()
                    1 -> chooseFilterField()
                    2 -> {
                        filters.clear()
                        updateControls()
                        render()
                    }
                }
            }.setNegativeButton("Close", null).create())
    }

    private fun chooseGroup() {
        val fields = CardField.values()
        val titles = arrayOf("All cards") + fields.map(::fieldTitle)
        val selected = groupBy?.let { fields.indexOf(it) + 1 } ?: 0
        showSecure(MaterialAlertDialogBuilder(activity).setTitle("Group cards")
            .setSingleChoiceItems(titles, selected) { active, position ->
                groupBy = fields.getOrNull(position - 1)
                updateControls()
                render()
                active.dismiss()
            }.setNegativeButton("Cancel", null).create())
    }

    private fun chooseFilterField() {
        val fields = CardField.values()
        val titles = fields.map { field ->
            val count = filters[field].orEmpty().size
            fieldTitle(field) + if (count == 0) "" else " · $count selected"
        }.toTypedArray()
        val builder = MaterialAlertDialogBuilder(activity).setTitle("Filter cards")
            .setItems(titles) { active, position ->
                active.dismiss()
                chooseFilterValues(fields[position])
            }.setNegativeButton("Close", null)
        if (filters.isNotEmpty()) builder.setNeutralButton("Clear all") { _, _ ->
            filters.clear()
            updateControls()
            render()
        }
        showSecure(builder.create())
    }

    private fun chooseFilterValues(field: CardField) {
        val present = cardData.cards.map { fieldValue(it, field) }.filter(String::isNotBlank).toSet()
        val options = CardCatalog.options(field, cardData).filter { option ->
            present.any { it.equals(option, ignoreCase = true) }
        }.toTypedArray()
        if (options.isEmpty()) {
            showSecure(MaterialAlertDialogBuilder(activity).setTitle(fieldTitle(field))
                .setMessage("Add this detail to a card to filter by it.").setPositiveButton("Done", null).create())
            return
        }
        val chosen = filters[field].orEmpty().toMutableSet()
        val checked = options.map { it in chosen }.toBooleanArray()
        showSecure(MaterialAlertDialogBuilder(activity).setTitle("Filter by ${fieldTitle(field).lowercase()}")
            .setMultiChoiceItems(options, checked) { _, index, selected ->
                if (selected) chosen.add(options[index]) else chosen.remove(options[index])
            }.setPositiveButton("Apply") { _, _ ->
                if (chosen.isEmpty()) filters.remove(field) else filters[field] = chosen.toSet()
                updateControls()
                render()
            }.setNeutralButton("Clear") { _, _ ->
                filters.remove(field)
                updateControls()
                render()
            }.setNegativeButton("Cancel", null).create())
    }

    private fun updateControls() {
        groupButton.text = "Group · ${groupBy?.let(::fieldTitle) ?: "All cards"}"
        val count = filters.values.sumOf { it.size }
        filterButton.text = if (count == 0) "Filters" else "Filters · $count"
        denseControlsButton?.apply {
            isSelected = groupBy != null || count > 0
            stateDescription = "${groupBy?.let { "Grouped by ${fieldTitle(it).lowercase()}" } ?: "All cards"}, " +
                if (count == 0) "no filters" else "$count ${if (count == 1) "filter" else "filters"} selected"
        }
    }

    private fun showSecure(value: Dialog) {
        dialog?.dismiss()
        dialog = value
        value.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        value.setOnDismissListener { if (dialog === value) dialog = null }
        value.show()
        value.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        value.window?.setHideOverlayWindows(true)
    }

    private fun button(title: String, action: () -> Unit): MaterialButton = MaterialButton(activity).apply {
        text = title
        isAllCaps = false
        textSize = 12f
        minWidth = 0
        minimumWidth = 0
        minHeight = activity.dp(48)
        minimumHeight = activity.dp(48)
        insetTop = 0
        insetBottom = 0
        cornerRadius = activity.dp(15)
        setPadding(activity.dp(10), 0, activity.dp(10), 0)
        setTextColor(Palette.teal)
        backgroundTintList = ColorStateList.valueOf(Palette.raised)
        contentDescription = title
        isSaveEnabled = false
        pressMotion()
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            action()
        }
    }

    private fun fieldTitle(field: CardField): String = when (field) {
        CardField.BANK -> "Bank"
        CardField.PRODUCT -> "Card product"
        CardField.TYPE -> "Card type"
        CardField.NETWORK -> "Network"
        CardField.TIER -> "Tier"
    }

    private fun fieldValue(card: CardRecord, field: CardField): String = when (field) {
        CardField.BANK -> card.bank
        CardField.PRODUCT -> card.product
        CardField.TYPE -> card.cardType
        CardField.NETWORK -> card.network
        CardField.TIER -> card.tier
    }
}
