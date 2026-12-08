package app.kardo.ui

import android.app.Dialog
import android.content.res.ColorStateList
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import app.kardo.vault.CardRecord
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Builds selected text only for an authenticated caller. The activity owns the share intent. */
object CardShareSheet {
    data class Field(val key: String, val title: String)

    val fields = listOf(
        Field("number", "Card number"),
        Field("expiry", "Expiry"),
        Field("cvv", "CVV"),
        Field("holder", "Name on card"),
        Field("label", "Nickname"),
        Field("owner", "Belongs to"),
        Field("bank", "Bank"),
        Field("product", "Card product"),
        Field("cardType", "Card type"),
        Field("network", "Network"),
        Field("tier", "Tier"),
    )

    fun fieldsFor(card: CardRecord): List<Field> = fields + card.securityGrid.keys.sorted()
        .map { "grid:$it" }
        .filter { value(card, it).isNotEmpty() }
        .map { Field(it, label(it)) }

    fun label(key: String): String = fields.firstOrNull { it.key == key }?.title
        ?: gridLetter(key)?.let { "Grid $it" }.orEmpty()

    fun value(card: CardRecord, key: String): String = when (key) {
        "number" -> card.number
        "expiry" -> card.expiry
        "cvv" -> card.cvv
        "holder" -> card.holder
        "label" -> card.label
        "owner" -> card.owner
        "bank" -> card.bank
        "product" -> card.product
        "cardType" -> card.cardType
        "network" -> card.network
        "tier" -> card.tier
        else -> gridLetter(key)?.let { card.securityGrid[it] }
            ?.takeIf { it.length in 1..4 && it.all { digit -> digit in '0'..'9' } }.orEmpty()
    }

    private fun gridLetter(key: String): String? = key.takeIf {
        it.length == 6 && it.startsWith("grid:") && it.last() in 'A'..'Z'
    }?.takeLast(1)

    fun text(card: CardRecord, selectedKeys: Set<String>): String = fieldsFor(card)
        .filter { it.key in selectedKeys && value(card, it.key).isNotBlank() }
        .joinToString("\n") { field -> "${field.title} · ${value(card, field.key)}" }

    fun show(activity: AppCompatActivity, card: CardRecord, onShare: (Set<String>) -> Unit): Dialog {
        val available = fieldsFor(card).filter { value(card, it.key).isNotBlank() }
        val selected = available.mapTo(linkedSetOf()) { it.key }
        val body = activity.column().apply { pad(4, 8) }
        body.addView(activity.label("Choose the details to share. The selected app receives readable text.", 14f, Palette.muted))
        body.addSpace(16)
        val selectAll = MaterialCheckBox(activity).apply {
            text = "Select all"
            textSize = 15f
            setTextColor(Palette.teal)
            buttonTintList = ColorStateList.valueOf(Palette.teal)
            minHeight = activity.dp(48)
            isChecked = true
            isSaveEnabled = false
        }
        body.addView(selectAll)
        val checks = linkedMapOf<String, MaterialCheckBox>()
        available.forEach { field ->
            val visible = if (field.key == "number") value(card, field.key).chunked(4).joinToString(" ") else value(card, field.key)
            val checkbox = MaterialCheckBox(activity).apply {
                text = "${field.title}\n$visible"
                textSize = 14f
                setTextColor(Palette.text)
                buttonTintList = ColorStateList.valueOf(Palette.teal)
                setPadding(0, activity.dp(7), 0, activity.dp(7))
                minHeight = activity.dp(56)
                isChecked = true
                isSaveEnabled = false
            }
            checks[field.key] = checkbox
            body.addView(checkbox)
        }
        body.addSpace(18)
        body.addView(activity.label("TEXT PREVIEW", 10f, Palette.muted, true).apply { letterSpacing = .12f })
        body.addSpace(10)
        val preview = activity.label(text(card, selected), 13f).apply {
            pad(16)
            background = activity.shape(Palette.raised, 16)
            isSaveEnabled = false
        }
        body.addView(preview)
        body.addSpace(18)
        val shareButton = MaterialButton(activity).apply {
            text = "Choose an app"
            isAllCaps = false
            textSize = 15f
            cornerRadius = activity.dp(16)
            backgroundTintList = ColorStateList.valueOf(Palette.teal)
            setTextColor(Palette.background)
            isSaveEnabled = false
        }
        body.addView(shareButton, LinearLayout.LayoutParams(-1, activity.dp(54)))
        val scroll = ScrollView(activity).apply {
            setPadding(activity.dp(20), 0, activity.dp(20), activity.dp(12))
            isSaveEnabled = false
            defaultFocusHighlightEnabled = false
            addView(body)
        }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("Share card details")
            .setView(scroll)
            .setNegativeButton("Cancel", null)
            .create()
        var updating = false
        fun updatePreview() {
            preview.text = text(card, selected).ifBlank { "Select at least one detail to share." }
            shareButton.isEnabled = selected.isNotEmpty()
        }
        checks.forEach { (key, checkbox) ->
            checkbox.setOnCheckedChangeListener { _, checked ->
                if (updating) return@setOnCheckedChangeListener
                if (checked) selected.add(key) else selected.remove(key)
                updating = true
                selectAll.isChecked = selected.size == available.size
                updating = false
                updatePreview()
            }
        }
        selectAll.setOnCheckedChangeListener { _, checked ->
            if (updating) return@setOnCheckedChangeListener
            updating = true
            selected.clear()
            if (checked) selected.addAll(available.map { it.key })
            checks.values.forEach { it.isChecked = checked }
            updating = false
            updatePreview()
        }
        shareButton.setOnClickListener {
            if (selected.isNotEmpty()) {
                val keys = selected.toSet()
                dialog.dismiss()
                onShare(keys)
            }
        }
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.window?.setHideOverlayWindows(true)
        return dialog
    }
}
