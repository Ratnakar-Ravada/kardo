package app.kardo.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityGridValidationTest {
    @Test
    fun acceptsPartialAndFullAlphabeticalGridsWithLeadingZeros() {
        assertTrue(CardValidation.isValidSecurityGrid(emptyMap()))
        assertTrue(CardValidation.isValidSecurityGrid(mapOf("A" to "0", "B" to "007", "Z" to "0000")))
        assertTrue(CardValidation.isValidSecurityGrid(('A'..'Z').associate { it.toString() to "09" }))
    }

    @Test
    fun rejectsNonCanonicalLettersAndNonAsciiOrOversizeValues() {
        for (grid in listOf(
            mapOf("" to "09"), mapOf("a" to "09"), mapOf("AA" to "09"), mapOf("1" to "09"),
            mapOf("Å" to "09"), mapOf("A" to ""), mapOf("A" to "12345"), mapOf("A" to " 09"),
            mapOf("A" to "0 9"), mapOf("A" to "0\n9"), mapOf("A" to "٠٩"), mapOf("A" to "-09"),
        )) assertFalse(CardValidation.isValidSecurityGrid(grid))
    }

    @Test
    fun vaultSnapshotDetachesSortsAndProtectsGridMap() {
        val source = linkedMapOf("Z" to "0097", "B" to "03", "A" to "0005")
        val record = CardRecord(number = "4111111111111111", expiry = "", securityGrid = source)
        val saved = VaultDataCodec.snapshot(VaultData(listOf(record))).cards.single()
        source["A"] = "9999"
        source["C"] = "123"

        assertEquals(listOf("A", "B", "Z"), saved.securityGrid.keys.toList())
        assertEquals(mapOf("A" to "0005", "B" to "03", "Z" to "0097"), saved.securityGrid)
        assertThrows(UnsupportedOperationException::class.java) {
            (saved.securityGrid as MutableMap<String, String>)["A"] = "9999"
        }
        assertEquals("CardRecord(redacted)", saved.toString())
    }

    @Test
    fun snapshotRejectsInvalidGridBeforeItCanEnterVault() {
        val record = CardRecord(number = "4111111111111111", expiry = "", securityGrid = mapOf("a" to "09"))
        assertThrows(IllegalArgumentException::class.java) { VaultDataCodec.snapshot(VaultData(listOf(record))) }
    }
}
