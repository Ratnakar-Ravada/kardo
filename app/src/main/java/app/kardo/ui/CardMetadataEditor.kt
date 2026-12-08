package app.kardo.ui

import android.content.Context
import android.content.res.ColorStateList
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import app.kardo.catalog.CardCatalog
import app.kardo.catalog.CardField
import app.kardo.catalog.CardSuggestions
import app.kardo.vault.CardRecord
import app.kardo.vault.CardValidation
import app.kardo.vault.VaultData
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputLayout

/** Optional classification stays collapsed and accepts user corrections to every suggestion. */
class CardMetadataEditor(
    context: Context,
    private val vault: VaultData,
    initial: CardRecord?,
    detected: CardSuggestions,
) : LinearLayout(context) {
    private val fields = linkedMapOf<CardField, MaterialAutoCompleteTextView>()
    private val edited = mutableSetOf<CardField>()
    private var applyingSuggestion = false
    private val summary = context.label("", 13f, Palette.teal)

    init {
        orientation = VERTICAL
        isSaveEnabled = false
        val values = mapOf(
            CardField.BANK to if (initial != null) initial.bank else detected.bank,
            CardField.PRODUCT to if (initial != null) initial.product else detected.product,
            CardField.TYPE to if (initial != null) initial.cardType else detected.cardType,
            CardField.NETWORK to if (initial != null) initial.network else detected.network,
            CardField.TIER to if (initial != null) initial.tier else detected.tier,
        )
        if (initial != null) edited.addAll(CardField.entries)
        val content = context.column().apply { visibility = View.GONE }
        val toggle = context.label("Bank, product & tier  ⌄", 14f, Palette.text, true).apply {
            pad(0, 16)
            minHeight = context.dp(48)
            isClickable = true
            setOnClickListener {
                content.visibility = if (content.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                text = if (content.visibility == View.VISIBLE) "Bank, product & tier  ⌃" else "Bank, product & tier  ⌄"
            }
        }
        addView(toggle, LayoutParams(-1, -2))
        addView(summary, LayoutParams(-1, -2))
        content.addSpace(12)
        for (field in CardField.entries) {
            val layout = TextInputLayout(context).apply {
                hint = "${field.displayLabel} · optional"
                boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
                setBoxCornerRadii(14f * resources.displayMetrics.density, 14f * resources.displayMetrics.density,
                    14f * resources.displayMetrics.density, 14f * resources.displayMetrics.density)
                boxStrokeColor = Palette.teal
                defaultHintTextColor = ColorStateList.valueOf(Palette.muted)
                endIconMode = TextInputLayout.END_ICON_DROPDOWN_MENU
            }
            val edit = MaterialAutoCompleteTextView(context).apply {
                isSaveEnabled = false
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_ACTION_NEXT
                setTextColor(Palette.text)
                textSize = 15f
                setSingleLine(true)
                threshold = 0
                filters = arrayOf(InputFilter.LengthFilter(CardValidation.MAX_TEXT_LENGTH))
                setAdapter(ArrayAdapter(context, android.R.layout.simple_dropdown_item_1line, CardCatalog.options(field, vault)))
                setText(values[field].orEmpty(), false)
                setOnClickListener { showDropDown() }
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        if (!applyingSuggestion) edited.add(field)
                        updateSummary()
                    }
                    override fun afterTextChanged(s: Editable?) = Unit
                })
            }
            fields[field] = edit
            layout.addView(edit, LayoutParams(-1, -2))
            content.addView(layout, LayoutParams(-1, -2))
            content.addSpace(12)
        }
        content.addView(context.label("Choose a suggestion or type your own. New options can be saved for reuse.", 12f, Palette.muted))
        addView(content, LayoutParams(-1, -2))
        updateSummary()
    }

    fun suggest(number: String) {
        val suggestions = CardCatalog.detect(number)
        val values = mapOf(
            CardField.BANK to suggestions.bank,
            CardField.PRODUCT to suggestions.product,
            CardField.TYPE to suggestions.cardType,
            CardField.NETWORK to suggestions.network,
            CardField.TIER to suggestions.tier,
        )
        applyingSuggestion = true
        for ((field, value) in values) {
            if (value.isNotBlank() && field !in edited && (field == CardField.NETWORK || fields[field]?.text.isNullOrBlank())) {
                fields[field]?.setText(value, false)
            }
        }
        applyingSuggestion = false
        updateSummary()
    }

    fun applyTo(card: CardRecord): CardRecord = card.copy(
        bank = value(CardField.BANK), product = value(CardField.PRODUCT),
        cardType = value(CardField.TYPE), network = value(CardField.NETWORK), tier = value(CardField.TIER),
    )

    fun customEntries(): Map<CardField, String> = fields.keys.mapNotNull { field ->
        val value = value(field)
        if (value.isNotBlank() && CardCatalog.options(field, vault).none { it.equals(value, ignoreCase = true) }) field to value else null
    }.toMap()

    fun saveOptions(data: VaultData): VaultData = customEntries().entries.fold(data) { result, (field, value) ->
        CardCatalog.addCustomOption(result, field, value)
    }

    private fun value(field: CardField): String = fields[field]?.text?.toString()?.trim().orEmpty()

    private fun updateSummary() {
        val values = listOf(CardField.BANK, CardField.NETWORK, CardField.TYPE, CardField.TIER)
            .map(::value).filter(String::isNotBlank)
        summary.text = values.joinToString(" · ").ifBlank { "Optional details for grouping and filters" }
    }
}
