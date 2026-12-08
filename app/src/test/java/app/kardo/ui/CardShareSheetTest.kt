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
}
