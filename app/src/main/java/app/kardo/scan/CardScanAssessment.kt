package app.kardo.scan

import app.kardo.vault.CardValidation

/**
 * Decides whether imported-photo OCR found useful card credentials, not whether the
 * image definitely depicts a physical card. Every accepted value still needs review.
 *
 * Input must come from [CardScanParser] / [CardOcr]: those parsers require explicit
 * security-code or grid context before emitting a CVV or security-grid value. A name,
 * date or catalog match alone also appears on ordinary documents and is insufficient.
 */
internal object CardScanAssessment {
    enum class Result { CARD_DETAILS, PARTIAL_CARD, UNRECOGNIZED }

    fun assess(fields: CardScanFields): Result {
        val number = fields.number?.let(CardValidation::normalizeNumber)
        if (number != null && number.length in 12..19 && CardValidation.isValidNumber(number)) {
            return Result.CARD_DETAILS
        }
        val hasSecurityCode = !fields.cvv.isNullOrEmpty() && CardValidation.isValidCvv(fields.cvv)
        val hasGrid = fields.securityGrid.isNotEmpty() && CardValidation.isValidSecurityGrid(fields.securityGrid)
        return if (hasSecurityCode || hasGrid) Result.PARTIAL_CARD else Result.UNRECOGNIZED
    }
}
