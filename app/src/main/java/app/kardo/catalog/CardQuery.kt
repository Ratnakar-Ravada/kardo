package app.kardo.catalog

import app.kardo.vault.CardRecord
import app.kardo.vault.CardValidation
import java.text.Normalizer
import java.util.Locale

object CardQuery {
    fun displayName(card: CardRecord): String = card.label.trim().ifEmpty {
        card.product.trim().ifEmpty { card.bank.trim().ifEmpty { card.network.trim().ifEmpty { "Card" } } }
    }

    fun filter(
        cards: List<CardRecord>,
        query: String,
        filters: Map<CardField, Set<String>> = emptyMap(),
    ): List<CardRecord> {
        val trimmed = query.trim()
        val digitQuery = CardValidation.normalizeNumber(trimmed).takeIf {
            it.isNotEmpty() && it.all { character -> character in '0'..'9' }
        }
        val terms = normalize(trimmed).split(Regex("\\s+")).filter(String::isNotEmpty)
        return cards.filter { card ->
            val matchesFilters = filters.all { (field, values) ->
                values.isEmpty() || values.any { it.trim().equals(field.value(card).trim(), ignoreCase = true) }
            }
            val searchable = normalize(listOf(card.label, card.bank, card.product, card.cardType, card.network,
                card.tier, card.holder, card.owner, card.number, card.expiry, card.cvv).joinToString(" "))
            val matchesText = if (digitQuery != null) {
                card.number.contains(digitQuery) || terms.all(searchable::contains)
            } else terms.all(searchable::contains)
            matchesFilters && matchesText
        }.sortedWith(cardOrder)
    }

    fun group(cards: List<CardRecord>, field: CardField?): Map<String, List<CardRecord>> {
        if (field == null) return linkedMapOf("All cards" to cards.sortedWith(cardOrder))
        val grouped = cards.groupBy { field.value(it).trim().ifEmpty { "Unspecified" } }
        val combined = linkedMapOf<String, MutableList<CardRecord>>()
        for ((name, records) in grouped) {
            val existing = combined.keys.firstOrNull { it.equals(name, ignoreCase = true) }
            combined.getOrPut(existing ?: name) { mutableListOf() }.addAll(records)
        }
        return combined.keys.sortedWith(String.CASE_INSENSITIVE_ORDER).associateWithTo(linkedMapOf()) {
            combined.getValue(it).sortedWith(cardOrder)
        }
    }

    private val cardOrder = compareBy<CardRecord, String>(String.CASE_INSENSITIVE_ORDER, ::displayName)
        .thenBy { it.number.takeLast(4) }
        .thenBy { it.id }

    private fun normalize(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT)
}
