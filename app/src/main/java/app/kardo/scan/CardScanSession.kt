package app.kardo.scan

import app.kardo.catalog.CardSuggestions

/** One foreground-only scan. No image or recognized value is persisted. */
internal class CardScanSession {
    var fields = CardScanFields(null, null)
        private set

    val hasDetails: Boolean get() = fields.hasDetails()

    enum class Field { EXPIRY, NAME, CVV, BANK, PRODUCT, TYPE, NETWORK, TIER, SECURITY_GRID }

    data class MergeResult(
        val differentCard: Boolean = false,
        val conflicts: Set<Field> = emptySet(),
        val gridConflicts: Set<String> = emptySet(),
    )

    fun merge(incoming: CardScanFields): MergeResult {
        if (!incoming.hasDetails()) return MergeResult()
        val previous = fields
        if (previous.number != null && incoming.number != null && previous.number != incoming.number) {
            // A different PAN invalidates the entire incoming side, including its suggestions.
            return MergeResult(differentCard = true)
        }
        val conflicts = linkedSetOf<Field>()
        fun keepFirst(old: String?, new: String?, field: Field): String? {
            if (old == null) return new
            if (new != null && comparable(old) != comparable(new)) conflicts += field
            return old
        }
        fun keepSuggestion(old: String, new: String, field: Field) =
            keepFirst(old.takeIf { it.isNotBlank() }, new.takeIf { it.isNotBlank() }, field).orEmpty()
        val gridConflicts = linkedSetOf<String>()
        val grid = previous.securityGrid.toSortedMap()
        for ((letter, value) in incoming.securityGrid) {
            val old = grid[letter]
            if (old == null) grid[letter] = value
            else if (old != value) gridConflicts += letter
        }
        if (gridConflicts.isNotEmpty()) conflicts += Field.SECURITY_GRID
        fields = CardScanFields(
            number = previous.number ?: incoming.number,
            expiry = keepFirst(previous.expiry, incoming.expiry, Field.EXPIRY),
            suggestions = CardSuggestions(
                bank = keepSuggestion(previous.suggestions.bank, incoming.suggestions.bank, Field.BANK),
                product = keepSuggestion(previous.suggestions.product, incoming.suggestions.product, Field.PRODUCT),
                cardType = keepSuggestion(previous.suggestions.cardType, incoming.suggestions.cardType, Field.TYPE),
                network = keepSuggestion(previous.suggestions.network, incoming.suggestions.network, Field.NETWORK),
                tier = keepSuggestion(previous.suggestions.tier, incoming.suggestions.tier, Field.TIER),
            ),
            name = keepFirst(previous.name, incoming.name, Field.NAME),
            cvv = keepFirst(previous.cvv, incoming.cvv, Field.CVV),
            securityGrid = java.util.Collections.unmodifiableMap(grid),
        )
        return MergeResult(conflicts = conflicts, gridConflicts = gridConflicts.toSet())
    }

    fun clear() {
        fields = CardScanFields(null, null)
    }

    private fun comparable(value: String) = value.trim().replace(WHITESPACE, " ").uppercase(java.util.Locale.ROOT)

    private fun CardScanFields.hasDetails() = !isEmpty || suggestions.run {
        bank.isNotBlank() || product.isNotBlank() || cardType.isNotBlank() || network.isNotBlank() || tier.isNotBlank()
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")
    }
}
