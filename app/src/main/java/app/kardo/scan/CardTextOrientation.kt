package app.kardo.scan

/** Select one orientation; values from different angles are never combined. */
internal object CardTextOrientation {
    val fallbackAngles: List<Int> = listOf(90, 270, 180)
    private val codeLabel = Regex("\\b(?:CVV2?|CVC2?|CID|CVN|CSC|SECURITY (?:CODE|NUMBER)|(?:CARD )?(?:VERIFICATION|VALIDATION) (?:CODE|VALUE)|AUTHORI[ZS]ED SIGNATURE|SIGNATURE (?:PANEL|STRIP))\\b")
    private val nameLabel = Regex("\\b(?:CARD ?HOLDER(?:'S)?(?: NAME)?|CARD ?MEMBER(?:'S)?(?: NAME)?|NAME)\\b")
    private val expiryLabel = Regex("\\b(?:EXP(?:IRY|IRES|IRATION)?(?: DATE)?|VALID (?:THRU|THROUGH|UNTIL|TO)|THRU|THROUGH)\\b")

    fun canUse(fields: CardScanFields, words: List<CardTextLine>, grid: CardGridAnalysis, needNumber: Boolean): Boolean =
        fields.number != null || (!needNumber && isCredible(fields, words, grid))

    fun partialScore(fields: CardScanFields, words: List<CardTextLine>, grid: CardGridAnalysis): Int {
        if (!isCredible(fields, words, grid)) return 0
        return when {
            grid.hasContext && fields.securityGrid.size >= 2 -> 1_000 + fields.securityGrid.size
            fields.cvv != null -> 300
            fields.name != null -> 200
            else -> 100
        }
    }

    fun isCredible(fields: CardScanFields, words: List<CardTextLine>, grid: CardGridAnalysis): Boolean {
        // The parser already requires one unambiguous, Luhn-valid PAN. Preserve it even
        // when recognition confidence is low rather than replacing it with a partial side.
        if (fields.number != null) return true
        if (grid.hasContext && (fields.securityGrid.size >= 4 ||
                (fields.securityGrid.size >= 2 && grid.expectedLabels.size >= 4))) return true
        val reliableText = words.asSequence().filter { (it.confidence ?: 0f) >= .60f }
            .joinToString(" ") { it.text }.uppercase(java.util.Locale.ROOT).replace(Regex("\\s+"), " ")
        return (fields.cvv != null && codeLabel.containsMatchIn(reliableText)) ||
            (fields.name != null && nameLabel.containsMatchIn(reliableText)) ||
            (fields.expiry != null && expiryLabel.containsMatchIn(reliableText))
    }
}
