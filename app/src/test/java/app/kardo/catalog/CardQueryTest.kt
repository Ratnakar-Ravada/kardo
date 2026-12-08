package app.kardo.catalog

import app.kardo.vault.CardRecord
import app.kardo.vault.VaultData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CardQueryTest {
    private val hdfc = CardRecord(
        number = "4111111111111111", expiry = "12/30", holder = "SAMPLE HOLDER", label = "Everyday",
        owner = "Family", bank = "HDFC Bank", product = "Millennia", cardType = "Credit", network = "Visa", tier = "Signature",
    )
    private val sbi = CardRecord(
        number = "5555555555554444", expiry = "01/31", label = "Travel", bank = "SBI Card", cardType = "Credit", network = "Mastercard", tier = "World",
    )

    @Test
    fun searchesMetadataOwnersAndFormattedPartialNumbers() {
        val cards = listOf(hdfc, sbi)
        assertEquals(listOf(hdfc), CardQuery.filter(cards, "family millennia"))
        assertEquals(listOf(hdfc), CardQuery.filter(cards, "4111 1111"))
        assertEquals(listOf(hdfc), CardQuery.filter(cards, "１１１１-１１１１"))
        assertEquals(listOf(sbi), CardQuery.filter(cards, "4444"))
        assertEquals(emptyList<CardRecord>(), CardQuery.filter(cards, "hdfc travel"))
    }

    @Test
    fun filtersUseOrWithinEachFieldAndAndAcrossFields() {
        val cards = listOf(hdfc, sbi)
        val filters = mapOf(CardField.NETWORK to setOf("visa", "mastercard"), CardField.TIER to setOf("signature"))
        assertEquals(listOf(hdfc), CardQuery.filter(cards, "", filters))
        assertEquals(emptyList<CardRecord>(), CardQuery.filter(cards, "travel", filters))
        assertEquals(listOf(hdfc, sbi), CardQuery.filter(cards, "", mapOf(CardField.NETWORK to emptySet())))
    }

    @Test
    fun groupsAndCardsAreSortedAndCaseEquivalentGroupsMerge() {
        val extra = hdfc.copy(id = java.util.UUID.randomUUID().toString(), bank = "hdfc bank", label = "alpha")
        val unknown = hdfc.copy(id = java.util.UUID.randomUUID().toString(), bank = "", label = "zebra")
        val grouped = CardQuery.group(listOf(sbi, hdfc, unknown, extra), CardField.BANK)
        assertEquals(listOf("HDFC Bank", "SBI Card", "Unspecified"), grouped.keys.toList())
        assertEquals(listOf(extra, hdfc), grouped.getValue("HDFC Bank"))
        assertEquals(listOf(extra, hdfc, sbi, unknown), CardQuery.group(listOf(sbi, hdfc, unknown, extra), null).getValue("All cards"))
    }

    @Test
    fun catalogAddsReusableCustomValuesAndRetainsValuesFromSavedCards() {
        val initial = VaultData(listOf(hdfc.copy(tier = "Rare custom tier")))
        val updated = CardCatalog.addCustomOption(initial, CardField.TIER, "  Private tier  ")
        assertEquals(listOf("Private tier"), updated.customOptions["tier"])
        assertTrue(CardCatalog.options(CardField.TIER, updated).containsAll(listOf("Private tier", "Rare custom tier")))
        assertEquals(updated, CardCatalog.addCustomOption(updated, CardField.TIER, "private TIER"))
        val options = CardCatalog.options(CardField.TIER, updated)
        assertEquals(options.sortedWith(String.CASE_INSENSITIVE_ORDER), options)
        val persistedRecordValue = CardCatalog.addCustomOption(initial, CardField.TIER, "Rare custom tier")
        val afterDeletingCard = persistedRecordValue.copy(cards = emptyList())
        assertTrue(CardCatalog.options(CardField.TIER, afterDeletingCard).contains("Rare custom tier"))
    }

    @Test
    fun prefixSuggestionsHaveNoUnverifiedBankTypeOrTier() {
        val visa = CardCatalog.detect("4111111111111111")
        assertEquals("Visa", visa.network)
        assertTrue(listOf(visa.bank, visa.product, visa.cardType, visa.tier).all(String::isBlank))
        assertEquals("Mastercard", CardCatalog.detect("2221000000000000").network)
        assertEquals("", CardCatalog.detect("2220000000000000").network)
        assertEquals("American Express", CardCatalog.detect("378282246310005").network)
        assertEquals("", CardCatalog.detect("6521123456789012").network)
    }

    @Test
    fun textDetectionPrefersLongestTierAndBankNames() {
        val detected = CardCatalog.detect("", "HDFC BANK\nMillennia\nVISA SIGNATURE\nCREDIT")
        assertEquals(CardSuggestions("HDFC Bank", "Millennia", "Credit", "Visa", "Signature"), detected)
        assertEquals("World Elite", CardCatalog.detect("", "MASTERCARD WORLD ELITE").tier)
        assertEquals("", CardCatalog.detect("", "GOLDEN SAMPLE HOLDER").tier)
        assertEquals("RuPay", CardCatalog.detect("", "RUPAY PLATINUM").network)
    }
}
