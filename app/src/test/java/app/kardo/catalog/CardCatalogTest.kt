package app.kardo.catalog

import org.junit.Assert.assertEquals
import org.junit.Test

class CardCatalogTest {
    @Test
    fun signatureInstructionsDoNotEstablishTierEvenWithVisaOnTheBack() {
        val backs = listOf(
            "VISA\nAUTHORIZED SIGNATURE\nNOT VALID UNLESS SIGNED",
            "VISA\nAUTHORISED SIGNATURE\nCVV 012",
            "VISA\nSIGNATURE PANEL",
            "Visa signature panel · 012",
            "VISA SIGNATURE STRIP",
            "Visa signature box",
            "VISA\nCARDHOLDER SIGNATURE",
            "VISA\nCARD HOLDER'S SIGNATURE",
            "VISA\nSIGNATURE OF THE CARDHOLDER",
        )

        backs.forEach { text ->
            val detected = CardCatalog.detect("", text)
            assertEquals("Signature instructions must stay out of tier suggestions", "", detected.tier)
            assertEquals("Visa", detected.network)
        }
    }

    @Test
    fun bareSignatureDoesNotBorrowVisaFromPanOrAnotherOcrLine() {
        assertEquals("", CardCatalog.detect("4111111111111111", "SIGNATURE").tier)
        assertEquals("", CardCatalog.detect("", "VISA\nSIGNATURE").tier)
        assertEquals("Visa", CardCatalog.detect("4111111111111111", "SIGNATURE").network)
    }

    @Test
    fun explicitVisaSignatureStillQualifiesAlongsideBackInstructions() {
        val detected = CardCatalog.detect(
            "4111111111111111",
            "HDFC BANK\nVisa Signature\nDEBIT\nAUTHORISED SIGNATURE\nSIGNATURE PANEL",
        )

        assertEquals(CardSuggestions(bank = "HDFC Bank", cardType = "Debit", network = "Visa", tier = "Signature"), detected)
        assertEquals("Signature", CardCatalog.detect("", "VISA—SIGNATURE").tier)
    }

    @Test
    fun frontAndBackMetadataKeepPrintedTierAndDoNotInventOneOnTheBack() {
        val front = "ICICI BANK\nVISA PLATINUM\nDEBIT"
        val back = "ICICI BANK\nVISA\nSIGNATURE PANEL\nAUTHORISED SIGNATURE\nCVV 012"
        val frontFields = CardCatalog.detect("4111111111111111", front)
        val backFields = CardCatalog.detect("", back)

        assertEquals("Platinum", frontFields.tier)
        assertEquals("", backFields.tier)
        assertEquals("ICICI Bank", backFields.bank)
        assertEquals("Visa", backFields.network)
        assertEquals(frontFields, CardCatalog.detect("4111111111111111", "$front\n$back"))
    }

    @Test
    fun otherPrintedTiersAndCardNumberNetworksRetainTheirBehavior() {
        listOf("GOLD" to "Gold", "PLATINUM" to "Platinum", "WORLD ELITE" to "World Elite").forEach { (printed, expected) ->
            assertEquals(expected, CardCatalog.detect("", "$printed\nAUTHORISED SIGNATURE\nSIGNATURE PANEL").tier)
        }
        assertEquals("Mastercard", CardCatalog.detect("5555555555554444", "SIGNATURE PANEL").network)
        assertEquals("American Express", CardCatalog.detect("378282246310005", "AUTHORISED SIGNATURE").network)
    }
}
