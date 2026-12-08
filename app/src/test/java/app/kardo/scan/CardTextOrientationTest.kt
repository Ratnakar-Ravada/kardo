package app.kardo.scan

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardTextOrientationTest {
    private val noGrid = CardGridAnalysis(emptyMap(), emptySet(), null, false)

    @Test
    fun keepsAValidatedPanDespiteLowRecognitionConfidence() {
        assertTrue(CardTextOrientation.isCredible(CardScanFields("4111111111111111", null),
            listOf(word("4111 1111 1111 1111", .1f)), noGrid))
    }

    @Test
    fun partialSidesNeedReliableExplicitLabelsRatherThanBareGuesses() {
        val cvv = CardScanFields(null, null, cvv = "007")
        assertTrue(CardTextOrientation.isCredible(cvv, listOf(word("CVV"), word("007")), noGrid))
        assertTrue(CardTextOrientation.isCredible(cvv, listOf(word("AUTHORIZED"), word("SIGNATURE")), noGrid))
        assertFalse(CardTextOrientation.isCredible(cvv, listOf(word("007")), noGrid))
        assertFalse(CardTextOrientation.isCredible(cvv, listOf(word("CVV", .1f)), noGrid))
        val name = CardScanFields(null, null, name = "JANE DOE")
        assertTrue(CardTextOrientation.isCredible(name, listOf(word("NAME ON CARD"), word("JANE DOE")), noGrid))
        assertTrue(CardTextOrientation.isCredible(name, listOf(word("NAME"), word("JANE DOE")), noGrid))
        assertFalse(CardTextOrientation.isCredible(name, listOf(word("JANE DOE")), noGrid))
    }

    @Test
    fun isolatedDateAndMetadataCannotBlockOrientationProbes() {
        val date = CardScanFields(null, "08/30")
        assertFalse(CardTextOrientation.isCredible(date, listOf(word("08/30")), noGrid))
        assertFalse(CardTextOrientation.isCredible(date, listOf(word("EXP", .2f), word("08/30")), noGrid))
        assertTrue(CardTextOrientation.isCredible(date, listOf(word("EXP"), word("08/30")), noGrid))
        assertFalse(CardTextOrientation.isCredible(CardScanFields(null, null), listOf(word("HDFC BANK")), noGrid))
    }

    @Test
    fun measuredGridDoesNotChaseAnUnprintedPan() {
        val fields = CardScanFields(null, null, securityGrid = mapOf("A" to "07", "B" to "44"))
        val grid = CardGridAnalysis(fields.securityGrid, setOf("A", "B", "C", "D"), CardGridRegion(0f, .3f, 1f, .8f), true)
        assertTrue(CardTextOrientation.isCredible(fields, emptyList(), grid))
        assertFalse(CardTextOrientation.isCredible(fields, emptyList(), noGrid))
    }

    @Test
    fun missingNumberCanRequestProbesDespiteACrediblePartialSide() {
        val fields = CardScanFields(null, null, cvv = "007")
        val words = listOf(word("CVV"), word("007"))
        assertTrue(CardTextOrientation.canUse(fields, words, noGrid, needNumber = false))
        assertFalse(CardTextOrientation.canUse(fields, words, noGrid, needNumber = true))
        assertTrue(CardTextOrientation.canUse(CardScanFields("4111111111111111", null), emptyList(), noGrid, needNumber = true))
        assertTrue(CardTextOrientation.partialScore(fields, words, noGrid) > 0)
        assertTrue(CardTextOrientation.partialScore(CardScanFields(null, "08/30"), listOf(word("08/30")), noGrid) == 0)
    }

    private fun word(text: String, confidence: Float = .95f) = CardTextLine(text, confidence = confidence)
}
