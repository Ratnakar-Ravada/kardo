package app.kardo.scan

import app.kardo.vault.CardValidation
import app.kardo.catalog.CardCatalog
import app.kardo.catalog.CardSuggestions

internal data class CardScanFields(
    val number: String?,
    val expiry: String?,
    val suggestions: CardSuggestions = CardSuggestions(),
) {
    val isEmpty: Boolean get() = number == null && expiry == null
    override fun toString() = "CardScanFields(redacted)"
}

internal object CardScanParser {
    private val numberRuns = Regex("[0-9]+(?:[ \\t-]+[0-9]+)*")
    private val date = Regex("(?<![0-9])(0[1-9]|1[0-2])[ \\t]*/[ \\t]*(?:20)?([0-9]{2})(?![0-9])")
    private val dateLabel = Regex(
        "\\b(?:(?<start>VALID\\s+FROM|MEMBER\\s+SINCE)|EXP(?:IRY|IRES)?|THRU|THROUGH|VALID\\s+TO)\\b",
        RegexOption.IGNORE_CASE,
    )

    fun parse(text: String): CardScanFields {
        val lines = text.lines()
        val numbers = lines.asSequence()
            .flatMap { numberRuns.findAll(date.replace(it, "|")) }
            .map { match -> CardValidation.normalizeNumber(match.value) }
            .filter { it.length in 12..19 && CardValidation.isValidNumber(it) }
            .distinct()
            .toList()

        val labeledDates = mutableSetOf<String>()
        val dates = mutableSetOf<String>()
        for ((index, line) in lines.withIndex()) {
            val previousLine = lines.getOrNull(index - 1).orEmpty()
            val previousLabel = if (date.containsMatchIn(previousLine)) null else dateLabel.findAll(previousLine).lastOrNull()
            for (match in date.findAll(line)) {
                val label = dateLabel.findAll(line.substring(0, match.range.first)).lastOrNull() ?: previousLabel
                if (label?.groups?.get("start") != null) continue
                val candidate = "${match.groupValues[1]}/${match.groupValues[2]}"
                dates += candidate
                if (label != null) labeledDates += candidate
            }
        }
        val number = numbers.singleOrNull()
        return CardScanFields(number, (labeledDates.ifEmpty { dates }).singleOrNull(), CardCatalog.detect(number.orEmpty(), text))
    }
}
