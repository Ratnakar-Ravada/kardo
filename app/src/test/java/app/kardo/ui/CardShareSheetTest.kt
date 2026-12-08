package app.kardo.ui

import app.kardo.vault.CardRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardShareSheetTest {
    private val card = CardRecord(
        number = "4111111111111111",
        expiry = "12/30",
        holder = "Test Person",
        label = "Travel",
        bank = "Example Bank",
        product = "Everyday",
        cardType = "Credit",
        network = "Visa",
        tier = "Platinum",
        cvv = "123",
    )

    @Test
    fun sharesOnlyTheSelectedFieldsInStableOrder() {
        val text = CardShareSheet.text(card, setOf("network", "label", "number"))
        assertEquals("Card number · 4111111111111111\nNickname · Travel\nNetwork · Visa", text)
        assertFalse(text.contains("123"))
        assertFalse(text.contains("Test Person"))
    }

    @Test
    fun allFieldsIncludesCvvAndClassificationButSkipsBlankOwner() {
        val text = CardShareSheet.text(card, CardShareSheet.fields.mapTo(mutableSetOf()) { it.key })
        assertTrue(text.contains("CVV · 123"))
        assertTrue(text.contains("Bank · Example Bank"))
        assertTrue(text.contains("Tier · Platinum"))
        assertFalse(text.contains("Belongs to"))
    }

    @Test
    fun emptyOrUnknownSelectionsProduceNoText() {
        assertEquals("", CardShareSheet.text(card, emptySet()))
        assertEquals("", CardShareSheet.text(card, setOf("not-a-field")))
    }

    @Test
    fun securityGridSharesOnlyChosenCellsInAlphabeticalOrderAndPreservesZeros() {
        val withGrid = card.copy(securityGrid = linkedMapOf("Z" to "0097", "B" to "83", "A" to "0005"))

        assertEquals("Grid A", CardShareSheet.label("grid:A"))
        assertEquals("0005", CardShareSheet.value(withGrid, "grid:A"))
        assertEquals("Grid A · 0005\nGrid Z · 0097", CardShareSheet.text(withGrid, setOf("grid:Z", "grid:A")))
        assertEquals(listOf("grid:A", "grid:B", "grid:Z"), CardShareSheet.fieldsFor(withGrid)
            .filter { it.key.startsWith("grid:") }.map { it.key })
        assertEquals("", CardShareSheet.text(withGrid, setOf("grid:C", "grid:a", "grid:AA", "securityGrid")))
        assertEquals("", CardShareSheet.label("grid:AA"))
    }

    @Test
    fun selectingAllAvailableDetailsIncludesEveryGridCellAndUnselectingDoesNotLeakIt() {
        val withGrid = card.copy(securityGrid = mapOf("A" to "07", "B" to "120"))
        val allKeys = CardShareSheet.fieldsFor(withGrid).mapTo(mutableSetOf()) { it.key }
        val all = CardShareSheet.text(withGrid, allKeys)
        assertTrue(all.contains("CVV · 123"))
        assertTrue(all.contains("Grid A · 07"))
        assertTrue(all.contains("Grid B · 120"))
        val withoutGrid = CardShareSheet.text(withGrid, allKeys.filterNot { it.startsWith("grid:") }.toSet())
        assertFalse(withoutGrid.contains("Grid "))
        assertEquals("Card number · 4111111111111111", CardShareSheet.text(withGrid, setOf("number")))
    }

    @Test
    fun invalidUnstoredGridDataIsNeverOfferedOrShared() {
        val withGrid = card.copy(securityGrid = mapOf("A" to "07", "aa" to "12", "B" to "12\n34", "C" to "١٢"))
        assertEquals(listOf("grid:A"), CardShareSheet.fieldsFor(withGrid)
            .filter { it.key.startsWith("grid:") }.map { it.key })
        assertEquals("", CardShareSheet.value(withGrid, "grid:B"))
        assertEquals("", CardShareSheet.value(withGrid, "grid:C"))
    }
}
