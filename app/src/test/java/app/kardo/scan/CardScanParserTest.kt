package app.kardo.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CardScanParserTest {
    @Test
    fun readsGroupedCardNumberAndExpiryWithoutSecurityCode() {
        val fields = CardScanParser.parse("4111 1111 1111 1111 08 / 2030 123\nCARDHOLDER")

        assertEquals("4111111111111111", fields.number)
        assertEquals("08/30", fields.expiry)
    }

    @Test
    fun prefersLabeledExpiryWhenTwoDatesAppear() {
        val fields = CardScanParser.parse("5555-5555-5555-4444\nVALID FROM 01/25\nVALID THRU\n12/30")

        assertEquals("5555555555554444", fields.number)
        assertEquals("12/30", fields.expiry)
    }

    @Test
    fun rejectsAmbiguousNumbersAndDates() {
        val fields = CardScanParser.parse("4111111111111111\n5555555555554444\n04/30 05/30")

        assertTrue(fields.isEmpty)
    }

    @Test
    fun returnsOnlyTheFieldThatPassedValidation() {
        val fields = CardScanParser.parse("4111111111111110\nEXP 01/29\nCVV 1234")

        assertNull(fields.number)
        assertEquals("01/29", fields.expiry)
    }

    @Test
    fun dropsOutOfRangeMonthAndSecurityCodeOnlyText() {
        assertTrue(CardScanParser.parse("CVV 1234\nEXP 13/27").isEmpty)
    }

    @Test
    fun doesNotTreatTheValidFromDateAsExpiry() {
        assertNull(CardScanParser.parse("VALID FROM\n12/25\n4111 1111 1111 1111").expiry)
    }
}
