package app.kardo.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import app.kardo.R
import app.kardo.vault.CardRecord
import com.google.android.material.button.MaterialButton
import java.util.Locale
import kotlin.math.abs

/**
 * A session-only card surface. Paging never authenticates or copies a value: the owner receives a
 * field key and remains responsible for authenticating, looking up the current card and copying.
 */
class CardDetailsView(
    context: Context,
    card: CardRecord,
    private val favorite: Boolean = false,
    private val compact: Boolean = false,
    onCopy: (String) -> Unit,
    onOpen: (() -> Unit)? = null,
    onRevealChanged: (Boolean) -> Unit = {},
) : LinearLayout(context) {
    private enum class Page(val title: Int) {
        CARD(R.string.card_details_tab_card),
        DETAILS(R.string.card_details_tab_details),
        GRID(R.string.card_details_tab_grid),
        ABOUT(R.string.card_details_tab_about),
    }

    private var record: CardRecord? = card
    private var copyAction: ((String) -> Unit)? = onCopy
    private var openAction: (() -> Unit)? = onOpen
    private var revealChanged: ((Boolean) -> Unit)? = onRevealChanged
    private var cleared = false
    private var selectedPage = 0
    private var revealed = false
    private var settledPage = 0
    private val pages = buildList {
        add(Page.CARD)
        add(Page.DETAILS)
        if (!compact) {
            if (card.securityGrid.isNotEmpty()) add(Page.GRID)
            add(Page.ABOUT)
        }
    }
    private val holders = linkedSetOf<PageHolder>()
    private val tabs = mutableListOf<MaterialButton>()
    private val tabRow = context.row().apply { gravity = Gravity.CENTER }
    private val tabScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        isFillViewport = true
        overScrollMode = OVER_SCROLL_NEVER
        addView(tabRow, LayoutParams(-1, -2))
    }
    private val hint = context.label("", 11f, Palette.muted).apply {
        gravity = Gravity.CENTER
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setPadding(0, context.dp(6), 0, 0)
    }
    private val pager = ViewPager2(context).apply {
        orientation = ViewPager2.ORIENTATION_HORIZONTAL
        overScrollMode = OVER_SCROLL_NEVER
        offscreenPageLimit = ViewPager2.OFFSCREEN_PAGE_LIMIT_DEFAULT
        (getChildAt(0) as? RecyclerView)?.apply {
            itemAnimator = null
            overScrollMode = OVER_SCROLL_NEVER
            recycledViewPool.setMaxRecycledViews(0, 4)
        }
    }
    private val hideRevealed = Runnable { hide() }
    private val scrollSelectedTab = Runnable {
        if (!cleared) {
            val chosen = tabs.getOrNull(selectedPage)
            if (chosen != null) {
                val x = (chosen.left + chosen.width / 2 - tabScroll.width / 2).coerceAtLeast(0)
                if (ValueAnimator.areAnimatorsEnabled()) tabScroll.smoothScrollTo(x, 0)
                else tabScroll.scrollTo(x, 0)
            }
        }
    }
    private val pageCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            if (cleared) return
            changePage(position)
            if (pager.scrollState == ViewPager2.SCROLL_STATE_IDLE) settlePage()
        }

        override fun onPageScrollStateChanged(state: Int) {
            if (cleared) return
            // Remove sensitive text before a drag can move it into an off-screen page.
            if (state == ViewPager2.SCROLL_STATE_DRAGGING) hide()
            if (state == ViewPager2.SCROLL_STATE_IDLE) settlePage()
        }
    }

    val currentPage: Int get() = selectedPage
    val isRevealed: Boolean get() = revealed && !cleared

    init {
        orientation = VERTICAL
        protectCardView()
        filterTouchesWhenObscured = true
        pages.forEachIndexed { index, page ->
            val tab = MaterialButton(context).apply {
                text = context.getString(page.title)
                isAllCaps = false
                textSize = 13f
                cornerRadius = context.dp(14)
                minHeight = context.dp(48)
                minimumHeight = context.dp(48)
                minWidth = context.dp(64)
                minimumWidth = context.dp(64)
                insetTop = context.dp(4)
                insetBottom = context.dp(4)
                setPadding(context.dp(12), 0, context.dp(12), 0)
                rippleColor = ColorStateList.valueOf(0x308FE4D2)
                contentDescription = context.getString(R.string.card_details_show_page, text)
                setOnClickListener { selectPage(index) }
                protectCardView()
            }
            tabs += tab
            tabRow.addView(tab, LayoutParams(-2, -2))
        }
        addView(tabScroll, LayoutParams(-1, -2))
        addSpace(6)
        addView(pager, LayoutParams(-1, 0, 1f))
        addView(hint, LayoutParams(-1, -2))
        pager.adapter = PageAdapter()
        pager.registerOnPageChangeCallback(pageCallback)
        pager.setPageTransformer { page, position ->
            val distance = abs(position).coerceAtMost(1f)
            val enabled = ValueAnimator.areAnimatorsEnabled()
            page.alpha = if (enabled) 1f - distance * .12f else 1f
            page.scaleY = if (enabled) 1f - distance * .025f else 1f
        }
        protectTree(this)
        updateNavigation()
    }

    /** Also used by the labelled tabs, keyboard and screen-reader accessible navigation. */
    fun selectPage(index: Int, smooth: Boolean = true) {
        if (cleared || index !in pages.indices) return
        changePage(index)
        pager.setCurrentItem(index, smooth && ValueAnimator.areAnimatorsEnabled())
        if (pager.scrollState == ViewPager2.SCROLL_STATE_IDLE) settlePage()
    }

    /** The caller must authenticate immediately before supplying the latest record. */
    fun reveal(card: CardRecord) {
        if (cleared || record?.id != card.id) return
        record = card
        if (pages[selectedPage] !in setOf(Page.DETAILS, Page.GRID)) selectPage(1, smooth = false)
        removeCallbacks(hideRevealed)
        revealed = true
        renderPages()
        revealChanged?.invoke(true)
        postDelayed(hideRevealed, REVEAL_DURATION_MILLIS)
    }

    fun hide() {
        removeCallbacks(hideRevealed)
        if (!revealed || cleared) return
        revealed = false
        renderPages()
        revealChanged?.invoke(false)
    }

    /** Scrubs even already-recycled/held child views and makes stale actions inert. */
    fun clear() {
        if (cleared) return
        cleared = true
        removeCallbacks(hideRevealed)
        tabScroll.removeCallbacks(scrollSelectedTab)
        revealed = false
        record = null
        copyAction = null
        openAction = null
        revealChanged = null
        pager.unregisterOnPageChangeCallback(pageCallback)
        holders.toList().forEach { scrub(it.container) }
        pager.adapter = null
        holders.clear()
        scrub(this)
        tabs.clear()
        selectedPage = 0
    }

    override fun onDetachedFromWindow() {
        clear()
        super.onDetachedFromWindow()
    }

    private fun changePage(index: Int) {
        if (index !in pages.indices) return
        if (selectedPage != index) {
            hide()
            selectedPage = index
            // Pages keep their scroll position while browsing. Only reveal/hide or a new binding
            // rebuilds sensitive content; dragging never rebuilds the pager on every frame.
            holders.forEach { holder ->
                holder.container.importantForAccessibility = if (holder.pageIndex == selectedPage)
                    IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
        }
        updateNavigation()
    }

    private fun settlePage() {
        if (selectedPage == settledPage) return
        settledPage = selectedPage
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    private fun updateNavigation() {
        if (cleared) return
        tabs.forEachIndexed { index, tab ->
            val selected = index == selectedPage
            tab.isSelected = selected
            tab.setTextColor(if (selected) Palette.background else Palette.muted)
            tab.backgroundTintList = ColorStateList.valueOf(if (selected) Palette.teal else Palette.background)
            ViewCompat.setStateDescription(tab, if (selected) context.getString(R.string.card_details_selected) else null)
        }
        val instruction = when (pages[selectedPage]) {
            Page.CARD -> if (openAction != null) R.string.card_details_hint_open else R.string.card_details_hint_swipe
            Page.GRID -> R.string.card_details_hint_grid
            else -> R.string.card_details_hint_copy
        }
        hint.text = context.getString(R.string.card_details_page_hint, context.getString(instruction), selectedPage + 1, pages.size)
        ViewCompat.setStateDescription(pager, context.getString(R.string.card_details_page_state,
            context.getString(pages[selectedPage].title), selectedPage + 1, pages.size))
        tabScroll.removeCallbacks(scrollSelectedTab)
        tabScroll.post(scrollSelectedTab)
    }

    private fun renderPages() {
        holders.toList().forEach { holder ->
            if (holder.pageIndex in pages.indices) renderPage(holder, holder.pageIndex)
        }
    }

    private fun renderPage(holder: PageHolder, position: Int) {
        scrub(holder.container)
        holder.container.removeAllViews()
        val current = record ?: return
        holder.container.isEnabled = true
        holder.container.importantForAccessibility = if (position == selectedPage) IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val page = pages[position]
        val showSecrets = revealed && position == selectedPage
        val content = when (page) {
            Page.CARD -> artPage(current)
            Page.DETAILS -> detailsPage(current, showSecrets)
            Page.GRID -> gridPage(current, showSecrets)
            Page.ABOUT -> aboutPage(current)
        }
        holder.container.addView(content, FrameLayout.LayoutParams(-1, -1))
        protectTree(holder.container)
    }

    private fun artPage(card: CardRecord): View = FrameLayout(context).apply {
        val art = CardArtView(context).apply {
            bind(card, favorite)
            if (openAction != null) {
                contentDescription = context.getString(R.string.card_details_open_card, card.number.takeLast(4))
                isFocusable = true
                setOnClickListener { if (!cleared) openAction?.invoke() }
            }
        }
        addView(art, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
    }

    private fun detailsPage(card: CardRecord, showSecrets: Boolean): View = scrollPage {
        addView(field(card, "number", if (showSecrets) card.number.chunked(4).joinToString(" ")
            else context.getString(R.string.card_details_masked_number, card.number.takeLast(4)), number = true))
        addSpace(if (compact) 4 else 8)
        addView(pair(field(card, "expiry", card.expiry), field(card, "cvv", when {
            card.cvv.isBlank() -> ""
            showSecrets -> card.cvv
            else -> "•".repeat(card.cvv.length)
        })))
        addSpace(if (compact) 4 else 8)
        if (compact) addView(pair(field(card, "holder", card.holder), field(card, "label", card.label)))
        else {
            addView(field(card, "holder", card.holder))
            addSpace(8)
            addView(field(card, "label", card.label))
            if (card.owner.isNotBlank()) {
                addSpace(8)
                addView(field(card, "owner", card.owner))
            }
        }
    }

    private fun aboutPage(card: CardRecord): View = scrollPage {
        val keys = listOf("bank", "product", "cardType", "network", "tier")
            .filter { CardShareSheet.value(card, it).isNotBlank() }
        if (keys.isEmpty()) {
            addView(context.label(context.getString(R.string.card_details_about_empty), 15f, Palette.muted).apply { pad(16) })
        }
        keys.forEachIndexed { index, key ->
            if (index > 0) addSpace(8)
            addView(field(card, key, CardShareSheet.value(card, key)))
        }
        if (card.owner.isNotBlank()) {
            addSpace(8)
            addView(field(card, "owner", card.owner))
        }
    }

    private fun gridPage(card: CardRecord, showSecrets: Boolean): View = scrollPage {
        addView(context.label(context.getString(if (showSecrets) R.string.card_details_grid_revealed
            else R.string.card_details_grid_intro), 13f, Palette.muted).apply { pad(8, 4) })
        addSpace(8)
        addView(SecurityGridView(context, card.securityGrid, masked = !showSecrets) { letter -> requestCopy("grid:$letter") })
    }

    private fun pair(first: View, second: View): View = context.row().apply {
        gravity = Gravity.TOP
        addView(first, LayoutParams(0, -2, 1f))
        addView(second, LayoutParams(0, -2, 1f).apply { marginStart = context.dp(if (compact) 6 else 8) })
    }

    private fun field(card: CardRecord, key: String, value: String, number: Boolean = false): View {
        val title = context.getString(when (key) {
            "number" -> R.string.card_details_field_number
            "expiry" -> R.string.card_details_field_expiry
            "cvv" -> R.string.card_details_field_cvv
            "holder" -> R.string.card_details_field_holder
            "label" -> R.string.card_details_field_label
            "owner" -> R.string.card_details_field_owner
            "bank" -> R.string.card_details_field_bank
            "product" -> R.string.card_details_field_product
            "cardType" -> R.string.card_details_field_type
            "network" -> R.string.card_details_field_network
            else -> R.string.card_details_field_tier
        })
        val available = CardShareSheet.value(card, key).isNotBlank()
        val displayed = value.ifBlank { context.getString(R.string.card_details_not_added) }
        return context.row().apply {
            tag = "card-copy:$key"
            pad(if (compact) 10 else 14, if (compact) 7 else 10)
            minimumHeight = context.dp(if (compact) 52 else 64)
            ripple(Palette.surface, if (compact) 14 else 18)
            isFocusable = available
            isEnabled = available
            filterTouchesWhenObscured = true
            val words = context.column().apply {
                addView(context.label(title, if (compact) 10f else 11f, Palette.muted, true))
                addSpace(if (compact) 3 else 5)
                addView(context.label(displayed, if (compact) 14f else if (number) 20f else 16f,
                    if (available) Palette.text else Palette.muted, number).apply {
                    if (number || key == "cvv" || key == "expiry") {
                        typeface = Typeface.MONOSPACE
                        textDirection = TEXT_DIRECTION_LTR
                    }
                    if (compact && !number) {
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    }
                })
            }
            addView(words, LayoutParams(0, -2, 1f))
            if (available) {
                addView(Glyph(context, "copy", Palette.teal), LayoutParams(context.dp(if (compact) 16 else 20), context.dp(if (compact) 16 else 20)).apply {
                    marginStart = context.dp(if (compact) 6 else 12)
                })
                contentDescription = context.getString(R.string.card_details_copy_field,
                    title.lowercase(Locale.getDefault()), displayed)
                setOnClickListener { requestCopy(key) }
            } else contentDescription = context.getString(R.string.card_details_missing_field, title)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            for (index in 0 until childCount) getChildAt(index).importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
    }

    private fun scrollPage(build: LinearLayout.() -> Unit): View = ScrollView(context).apply {
        isFillViewport = false
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        addView(context.column().apply {
            pad(if (compact) 0 else 2, if (compact) 0 else 4)
            build()
        }, LayoutParams(-1, -2))
    }

    private fun requestCopy(key: String) {
        if (!cleared) copyAction?.invoke(key)
    }

    private inner class PageAdapter : RecyclerView.Adapter<PageHolder>() {
        override fun getItemCount(): Int = if (cleared) 0 else pages.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageHolder = PageHolder(
            FrameLayout(context).apply { layoutParams = ViewGroup.LayoutParams(-1, -1) },
        ).also { holders += it }

        override fun onBindViewHolder(holder: PageHolder, position: Int) {
            holder.pageIndex = position
            renderPage(holder, position)
        }

        override fun onViewRecycled(holder: PageHolder) {
            scrub(holder.container)
            holder.container.removeAllViews()
            holder.pageIndex = RecyclerView.NO_POSITION
        }
    }

    private class PageHolder(val container: FrameLayout) : RecyclerView.ViewHolder(container) {
        var pageIndex = RecyclerView.NO_POSITION
    }

    private fun protectTree(view: View) {
        view.protectCardView()
        if (view is ViewGroup) for (index in 0 until view.childCount) protectTree(view.getChildAt(index))
    }

    private fun View.protectCardView() {
        isSaveEnabled = false
        isSaveFromParentEnabled = false
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        importantForContentCapture = IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
    }

    private fun scrub(view: View) {
        view.animate().cancel()
        view.clearAnimation()
        view.setOnClickListener(null)
        view.setOnTouchListener(null)
        view.isClickable = false
        view.isEnabled = false
        view.contentDescription = null
        ViewCompat.setStateDescription(view, null)
        when (view) {
            is CardArtView -> {
                view.bind(null)
                view.contentDescription = null
            }
            is SecurityGridView -> view.clear()
            is TextView -> view.text = ""
        }
        if (view is ViewGroup) for (index in 0 until view.childCount) scrub(view.getChildAt(index))
    }

    private companion object {
        const val REVEAL_DURATION_MILLIS = 15_000L
    }
}
