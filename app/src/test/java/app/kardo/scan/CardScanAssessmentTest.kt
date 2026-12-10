package app.kardo.scan

import app.kardo.catalog.CardSuggestions
import org.junit.Assert.assertEquals
import org.junit.Test

class CardScanAssessmentTest {
    @Test
    fun acceptsValidatedCardNumberEvenWhenOtherDetailsAreMissing() {
        assertEquals(CardScanAssessment.Result.CARD_DETAILS,
            assess("4111 1111 1111 1111"))
        assertEquals(CardScanAssessment.Result.CARD_DETAILS,
            assess("3782 822463 10005"))
    }

    @Test
    fun keepsUsefulBackSideWithOnlyALabelledSecurityCode() {
        assertEquals(CardScanAssessment.Result.PARTIAL_CARD, assess("CVV: 007"))
        assertEquals(CardScanAssessment.Result.PARTIAL_CARD, assess("CID: 0123"))
        assertEquals(CardScanAssessment.Result.PARTIAL_CARD,
            assess("1111 007\nAUTHORIZED SIGNATURE"))
    }

    @Test
    fun keepsAnIncompleteSecurityGridWithExplicitContext() {
        assertEquals(CardScanAssessment.Result.PARTIAL_CARD,
            assess("SECURITY GRID\nA 007"))
        assertEquals(CardScanAssessment.Result.PARTIAL_CARD,
            assess("A12 B034 C5 D0007"))
    }

    @Test
    fun rejectsUnrelatedPhotosAndOrdinaryText() {
        for (text in listOf("", "A family picnic in the park", "PLEASE ENJOY YOUR DAY", "007", "08/30", "JANE DOE")) {
            assertEquals(CardScanAssessment.Result.UNRECOGNIZED, assess(text))
        }
    }

    @Test
    fun isolatedCatalogWordsAreNotCardIdentification() {
        for (text in listOf("Visa", "HDFC BANK", "Mastercard Platinum", "Debit card offers")) {
            assertEquals(CardScanAssessment.Result.UNRECOGNIZED, assess(text))
        }
    }

    @Test
    fun nameAndDateOnADocumentDoNotCountAsCardIdentification() {
        assertEquals(CardScanAssessment.Result.UNRECOGNIZED,
            assess("NAME: JANE DOE\n08/30"))
        assertEquals(CardScanAssessment.Result.UNRECOGNIZED,
            assess("NAME: JANE DOE\nEXPIRY: 08/30\nVisa"))
    }

    @Test
    fun ordinaryPaymentReceiptWithMaskedPanIsUnrecognized() {
        assertEquals(CardScanAssessment.Result.UNRECOGNIZED,
            assess("PAYMENT RECEIPT\nVISA **** **** **** 1111\nNAME: JANE DOE\n08/30\nTOTAL 599.00"))
    }

    @Test
    fun describesDetailsRatherThanClaimingToClassifyThePhoto() {
        // OCR alone cannot distinguish a printed PAN on a receipt from one on a card.
        assertEquals(CardScanAssessment.Result.CARD_DETAILS,
            assess("PAYMENT RECEIPT\nCARD NUMBER: 4111 1111 1111 1111"))
    }

    @Test
    fun invalidOrShortNumbersDoNotCountAsCardCredentials() {
        for (number in listOf("4111111111111112", "0000000000000000", "79927398713", "not a number")) {
            assertEquals(CardScanAssessment.Result.UNRECOGNIZED,
                CardScanAssessment.assess(CardScanFields(number, null)))
        }
    }

    @Test
    fun emptyOrInvalidSecurityValuesDoNotMakeAPartialCard() {
        for (cvv in listOf("", "12", "12345", "00A")) {
            assertEquals(CardScanAssessment.Result.UNRECOGNIZED,
                CardScanAssessment.assess(CardScanFields(null, null, cvv = cvv)))
        }
        for (grid in listOf(mapOf("AA" to "12"), mapOf("a" to "12"), mapOf("A" to ""), mapOf("A" to "12345"))) {
            assertEquals(CardScanAssessment.Result.UNRECOGNIZED,
                CardScanAssessment.assess(CardScanFields(null, null, securityGrid = grid)))
        }
    }

    @Test
    fun catalogSuggestionsAndWeakFieldsCannotBypassTheDecision() {
        val suggestions = CardSuggestions(bank = "HDFC Bank", network = "Visa", tier = "Platinum")
        assertEquals(CardScanAssessment.Result.UNRECOGNIZED,
            CardScanAssessment.assess(CardScanFields(null, "08/30", suggestions, name = "JANE DOE")))
    }

    @Test
    fun assessmentDoesNotMutateFieldsOrSession() {
        val fields = CardScanFields(null, null, securityGrid = mapOf("A" to "007"))
        val session = CardScanSession()
        session.merge(CardScanFields("4111111111111111", null))

        assertEquals(CardScanAssessment.Result.PARTIAL_CARD, CardScanAssessment.assess(fields))
        assertEquals(mapOf("A" to "007"), fields.securityGrid)
        assertEquals(CardScanFields("4111111111111111", null), session.fields)
    }

    private fun assess(text: String) = CardScanAssessment.assess(CardScanParser.parse(text))
}
