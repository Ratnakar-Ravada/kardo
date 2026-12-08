package app.kardo.vault

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.kardo.catalog.CardField
import app.kardo.catalog.CardQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VaultDataCompatibilityTest {
    @Test
    fun originalWalletPayloadRetainsEveryCardField() {
        val legacy = """{"cards":[{"id":"11111111-1111-1111-1111-111111111111","number":"4111111111111111","expiry":"12/30","holder":"SAMPLE HOLDER","label":"Everyday","owner":"Family","color":1,"cvv":"123"}],"favoriteId":"11111111-1111-1111-1111-111111111111"}"""
        val result = VaultDataCodec.decode(legacy.toByteArray())
        val card = result.cards.single()
        assertEquals("Everyday", card.label)
        assertEquals("123", card.cvv)
        assertEquals("", card.bank)
        assertEquals("", card.product)
        assertEquals("Visa", card.network)
        assertEquals(emptyMap<String, String>(), card.securityGrid)
        assertEquals(listOf(card), CardQuery.filter(result.cards, "", mapOf(CardField.NETWORK to setOf("Visa"))))
        assertEquals(emptyMap<String, List<String>>(), result.customOptions)
        assertEquals(result, VaultDataCodec.decode(VaultDataCodec.encode(result)))
    }

    @Test
    fun newFieldsAndCustomCatalogSurviveRoundTripAndSnapshotCannotBeMutated() {
        val record = CardRecord(number = "4111111111111111", expiry = "", bank = "Custom Bank", product = "Travel", cardType = "Debit", network = "Visa", tier = "Custom tier")
        val expected = VaultData(listOf(record), record.id, mapOf("tier" to listOf("Custom tier"), "bank" to listOf("Custom Bank")))
        assertEquals(expected, VaultDataCodec.decode(VaultDataCodec.encode(VaultDataCodec.snapshot(expected))))
        val snapshot = VaultDataCodec.snapshot(expected)
        assertThrows(UnsupportedOperationException::class.java) { (snapshot.customOptions as MutableMap<String, List<String>>).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (snapshot.customOptions.getValue("tier") as MutableList<String>).clear() }
    }

    @Test
    fun malformedCustomCatalogIsRejected() {
        val prefix = """{"cards":[],"favoriteId":null,"customOptions": """
        assertThrows(IllegalArgumentException::class.java) {
            VaultDataCodec.decode((prefix + """{"cvv":["123"]}}""").toByteArray())
        }
        assertThrows(IllegalArgumentException::class.java) {
            VaultDataCodec.decode((prefix + """{"tier":[" "]}}""").toByteArray())
        }
        assertThrows(IllegalArgumentException::class.java) {
            VaultDataCodec.decode((prefix + """{"tier":[],"tier":[]}}""").toByteArray())
        }
    }

    @Test
    fun explicitlyEmptyNetworkInCurrentSchemaIsNotInferredAgain() {
        val original = VaultData(listOf(CardRecord(number = "4111111111111111", expiry = "12/30", network = "")))
        assertEquals("", VaultDataCodec.decode(VaultDataCodec.encode(original)).cards.single().network)
    }

    @Test
    fun gridRoundTripRetainsPartialCellsAndLeadingZerosInImmutableOrder() {
        val card = CardRecord(number = "4111111111111111", expiry = "12/30",
            securityGrid = linkedMapOf("Z" to "0097", "B" to "03", "A" to "0005"))
        val data = VaultDataCodec.decode(VaultDataCodec.encode(VaultData(listOf(card))))

        assertEquals(card, data.cards.single())
        assertEquals(listOf("A", "B", "Z"), data.cards.single().securityGrid.keys.toList())
        assertThrows(UnsupportedOperationException::class.java) {
            (data.cards.single().securityGrid as MutableMap<String, String>).clear()
        }
    }

    @Test
    fun malformedGridObjectsDuplicateCellsAndDuplicateGridFieldsAreRejected() {
        val cardPrefix = """{"cards":[{"id":"11111111-1111-1111-1111-111111111111","number":"4111111111111111","expiry":"12/30","holder":"","label":"","owner":"","color":0,"cvv":"","securityGrid": """
        val suffix = """}],"favoriteId":null}"""
        for (invalid in listOf(
            "null", "[]", "\"09\"", """{"A":9}""", """{"A":null}""", """{"A":true}""",
            """{"a":"09"}""", """{"AA":"09"}""", """{"A":""}""", """{"A":"12345"}""",
            """{"A":"٠٩"}""", """{"A":"0 9"}""", """{"A":"09","A":"10"}""",
            """{},"securityGrid":{}""",
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                VaultDataCodec.decode((cardPrefix + invalid + suffix).toByteArray())
            }
        }
    }
}
