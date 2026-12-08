package app.kardo.scan

import app.kardo.catalog.CardSuggestions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardScanSessionTest {
    @Test
    fun mergesGridOnlySidePreservesZerosAndRejectsConflictingCell() {
        val session = CardScanSession()
        session.merge(CardScanFields("4111111111111111", null, securityGrid = mapOf("A" to "01", "B" to "20")))
        val result = session.merge(CardScanFields(null, null, securityGrid = mapOf("A" to "99", "C" to "007")))
        assertEquals(mapOf("A" to "01", "B" to "20", "C" to "007"), session.fields.securityGrid)
        assertEquals(setOf(CardScanSession.Field.SECURITY_GRID), result.conflicts)
        assertEquals(setOf("A"), result.gridConflicts)
        assertTrue(session.hasDetails)
        session.clear()
        assertTrue(session.fields.securityGrid.isEmpty())
        assertFalse(session.hasDetails)
    }

    @Test
    fun gridOnlyScanIsUsefulAndDifferentCardCannotReplaceIt() {
        val session = CardScanSession()
        session.merge(CardScanFields(null, null, securityGrid = mapOf("A" to "00")))
        assertTrue(session.hasDetails)
        session.merge(CardScanFields("4111111111111111", null))
        assertTrue(session.merge(CardScanFields("5555555555554444", null, securityGrid = mapOf("B" to "12"))).differentCard)
        assertEquals(mapOf("A" to "00"), session.fields.securityGrid)
    }

    @Test
    fun combinesBothSidesWithoutReplacingEarlierSuggestions() {
        val session = CardScanSession()
        session.merge(CardScanFields("4111111111111111", "08/30", CardSuggestions(bank = "First Bank"), name = "JANE DOE"))

        val result = session.merge(CardScanFields(null, null, CardSuggestions(bank = "Other Bank", network = "Visa"), cvv = "012"))

        assertFalse(result.differentCard)
        assertEquals(setOf(CardScanSession.Field.BANK), result.conflicts)
        assertEquals("4111111111111111", session.fields.number)
        assertEquals("08/30", session.fields.expiry)
        assertEquals("JANE DOE", session.fields.name)
        assertEquals("012", session.fields.cvv)
        assertEquals("First Bank", session.fields.suggestions.bank)
        assertEquals("Visa", session.fields.suggestions.network)
    }

    @Test
    fun rejectsEveryFieldFromADifferentCard() {
        val session = CardScanSession()
        session.merge(CardScanFields("4111111111111111", null))

        val result = session.merge(CardScanFields("5555555555554444", "09/31", CardSuggestions(bank = "Other Bank"), "OTHER PERSON", "123"))

        assertTrue(result.differentCard)
        assertEquals(CardScanFields("4111111111111111", null), session.fields)
    }

    @Test
    fun warnsAboutConflictsAndKeepsEarlierValues() {
        val session = CardScanSession()
        val first = CardScanFields("4111111111111111", "08/30", name = "JANE DOE", cvv = "012")
        session.merge(first)

        val result = session.merge(CardScanFields(null, "09/31", name = "JANE ROE", cvv = "345"))

        assertEquals(setOf(CardScanSession.Field.EXPIRY, CardScanSession.Field.NAME, CardScanSession.Field.CVV), result.conflicts)
        assertEquals(first, session.fields)
    }

    @Test
    fun preservesSecurityCodeOnlySideBeforeTheFrontIsScanned() {
        val session = CardScanSession()
        session.merge(CardScanFields(null, null, cvv = "0123"))
        assertFalse(session.fields.isEmpty)

        session.merge(CardScanFields("378282246310005", "08/30", name = "JANE DOE"))

        assertEquals("378282246310005", session.fields.number)
        assertEquals("0123", session.fields.cvv)
    }

    @Test
    fun equivalentNameFormattingIsNotAConflict() {
        val session = CardScanSession()
        session.merge(CardScanFields(null, null, name = "Jane  Doe"))

        assertTrue(session.merge(CardScanFields(null, null, name = "JANE DOE")).conflicts.isEmpty())
        assertEquals("Jane  Doe", session.fields.name)
    }

    @Test
    fun metadataOnlySideCanAugmentACardAndClearDropsAllFields() {
        val session = CardScanSession()
        session.merge(CardScanFields("4111111111111111", "08/30", CardSuggestions(bank = "First Bank"), "JANE DOE", "012"))
        session.merge(CardScanFields(null, null, CardSuggestions(network = "Visa", tier = "Platinum")))

        assertTrue(session.hasDetails)
        assertEquals("Visa", session.fields.suggestions.network)
        assertEquals("Platinum", session.fields.suggestions.tier)

        session.clear()
        assertEquals(CardScanFields(null, null), session.fields)
        assertFalse(session.hasDetails)
    }

    @Test
    fun metadataOnlyFirstSideIsUsefulAndConflictingTierIsFlagged() {
        val session = CardScanSession()
        session.merge(CardScanFields(null, null, CardSuggestions(network = "Visa", tier = "Gold")))
        assertTrue(session.hasDetails)

        val result = session.merge(CardScanFields("4111111111111111", null, CardSuggestions(network = "Visa", tier = "Platinum")))

        assertEquals(setOf(CardScanSession.Field.TIER), result.conflicts)
        assertEquals("Gold", session.fields.suggestions.tier)
        assertEquals("4111111111111111", session.fields.number)
    }
}
