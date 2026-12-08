package app.kardo.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CardGridParserTest {
    @Test
    fun readsInterleavedPairsAndPreservesLeadingZeros() {
        val fields = CardScanParser.parse("SECURITY GRID\nA12 / B034 / C0007 / D8")
        assertEquals(mapOf("A" to "12", "B" to "034", "C" to "0007", "D" to "8"), fields.securityGrid)
        assertFalse(fields.isEmpty)
        assertNull(fields.number)
        assertNull(fields.cvv)
        assertEquals(mapOf("A" to "0001"), parse("GRID A0001"))
    }

    @Test
    fun acceptsFourSequentialPairsAsContextWithoutHeading() {
        assertEquals(mapOf("A" to "12", "B" to "34", "C" to "56", "D" to "78"), parse("A12 B34 C56 D78"))
        assertEquals(mapOf("A" to "12", "B" to "34", "C" to "56", "D" to "78"), parse("A12B34C56D78"))
        assertTrue(parse("A12 B34 C56").isEmpty())
        assertTrue(parse("A12 F34 K56 P78").isEmpty())
    }

    @Test
    fun readsCompleteHeaderRowsWithMatchingNumericRows() {
        val grid = parse("SECURITY GRID\nA B C D\n01 22 003 4\nE F G H\n05 6 007 88")
        assertEquals(mapOf("A" to "01", "B" to "22", "C" to "003", "D" to "4", "E" to "05", "F" to "6", "G" to "007", "H" to "88"), grid)
    }

    @Test
    fun neverShiftsAnIncompleteTextOnlyValueRow() {
        assertTrue(parse("SECURITY GRID\nA B C D\n11 22 33").isEmpty())
        assertTrue(parse("SECURITY GRID\nA B C D\n11 22 33 44 55").isEmpty())
    }

    @Test
    fun readsSeparateLabelValueRowsUsingMeasuredColumns() {
        val grid = CardGridParser.parse(listOf(
            box("GRID", .1f, .2f, .3f, .24f),
            box("A", .1f, .4f, .13f, .44f), box("B", .3f, .4f, .33f, .44f),
            box("C", .5f, .4f, .53f, .44f), box("D", .7f, .4f, .73f, .44f),
            box("001", .08f, .48f, .15f, .53f), box("22", .29f, .48f, .34f, .53f),
            box("3", .50f, .48f, .53f, .53f), box("0044", .68f, .48f, .75f, .53f),
        ))
        assertEquals(mapOf("A" to "001", "B" to "22", "C" to "3", "D" to "0044"), grid)
    }

    @Test
    fun readsLabelAndValueColumnsOnSameRows() {
        val grid = CardGridParser.parse(listOf(
            box("GRID", .1f, .1f, .3f, .15f),
            box("A", .1f, .3f, .13f, .35f), box("12", .18f, .3f, .24f, .35f),
            box("B", .1f, .4f, .13f, .45f), box("034", .18f, .4f, .27f, .45f),
            box("C", .1f, .5f, .13f, .55f), box("56", .18f, .5f, .24f, .55f),
            box("D", .1f, .6f, .13f, .65f), box("78", .18f, .6f, .24f, .65f),
        ))
        assertEquals(mapOf("A" to "12", "B" to "034", "C" to "56", "D" to "78"), grid)
    }

    @Test
    fun repeatedConflictingLettersAreOmitted() {
        val grid = parse("SECURITY GRID\nA12 B34 C56 D78\nA99 B34")
        assertEquals(mapOf("B" to "34", "C" to "56", "D" to "78"), grid)
        assertFalse(grid.containsKey("A"))
    }

    @Test
    fun leavesEqualDistanceConflictingCellsEmpty() {
        val grid = CardGridParser.parse(listOf(
            box("GRID", .1f, .1f, .3f, .15f),
            box("A", .40f, .3f, .44f, .35f),
            box("12", .37f, .4f, .41f, .45f),
            box("34", .43f, .4f, .47f, .45f),
        ))
        assertFalse(grid.containsKey("A"))
    }

    @Test
    fun oneNumericCellCannotBeAssignedToTwoLabels() {
        val grid = CardGridParser.parse(listOf(
            box("GRID", .1f, .1f, .3f, .15f),
            box("A", .40f, .3f, .42f, .35f), box("B", .44f, .3f, .46f, .35f),
            box("12", .40f, .4f, .46f, .45f),
        ))
        assertTrue(grid.isEmpty())
    }

    @Test
    fun neverRepairsGridDigitsOrLabelsFromLookalikeLetters() {
        val grid = parse("SECURITY GRID\nA0I B3O CO7 DSB E22 F0000")
        assertEquals(mapOf("E" to "22", "F" to "0000"), grid)
        assertEquals(mapOf("A" to "12", "B" to "34"), parse("SECURITY GRID\na12 b34"))
        assertTrue(parse("SECURITY GRID\nA12345 B-12.30").isEmpty())
    }

    @Test
    fun bankNamesPanExpiryAndCvvCannotBecomeGridCells() {
        for (text in listOf("ICICI BANK\n4111 1111 1111 1111\nCVV 123", "VISA12 MASTERCARD34", "EXP 08/30\nCID 1234", "NAME R RAVADA")) {
            assertTrue(text, parse(text).isEmpty())
        }
    }

    @Test
    fun supportsAllLettersButNeverMoreThanTwentySixCells() {
        val text = ('A'..'Z').joinToString(" ") { "$it${(it.code - 'A'.code + 1).toString().padStart(2, '0')}" }
        val grid = parse(text)
        assertEquals(26, grid.size)
        assertEquals("01", grid["A"])
        assertEquals("26", grid["Z"])
    }

    @Test
    fun incompleteGridHasBoundedRegionForOneFocusedRetry() {
        val analysis = CardGridParser.analyze(listOf(
            box("SECURITY GRID", .1f, .4f, .6f, .45f),
            box("A", .1f, .5f, .13f, .54f), box("B", .3f, .5f, .33f, .54f),
            box("C", .5f, .5f, .53f, .54f), box("D", .7f, .5f, .73f, .54f),
            box("11", .09f, .59f, .14f, .63f),
        ))
        assertTrue(analysis.hasContext)
        assertTrue(analysis.isIncomplete)
        assertEquals(setOf("A", "B", "C", "D"), analysis.expectedLabels)
        assertTrue(analysis.region!!.top in 0f..1f)
        assertTrue(analysis.region!!.bottom in analysis.region!!.top..1f)
    }

    @Test
    fun rolePassesExcludeForcedLettersAndDigitsFromTheWrongRow() {
        val heading = box("GRID", .1f, .2f, .3f, .24f)
        val labels = listOf("A", "B", "C", "D").mapIndexed { index, key ->
            val left = .1f + index * .2f
            box(key, left, .4f, left + .03f, .44f)
        }
        val values = listOf("007", "22", "33", "44").mapIndexed { index, value ->
            val left = .09f + index * .2f
            box(value, left, .5f, left + .06f, .55f)
        }
        val primary = listOf(heading) + labels.take(2) + values
        val forcedLetter = box("I", .09f, .5f, .15f, .55f)
        val forcedDigits = labels.map { it.copy(text = "1") }
        assertEquals(mapOf("A" to "007", "B" to "22", "C" to "33", "D" to "44"),
            CardGridParser.fromRolePasses(primary, labels + forcedLetter, values + forcedDigits))
    }

    @Test
    fun rolePassesRejectRowsThatContradictMeasuredLabelIdentities() {
        val heading = box("GRID", .1f, .2f, .3f, .24f)
        val primaryLabels = listOf("A", "B").mapIndexed { index, key -> box(key, .1f + index * .2f, .4f, .13f + index * .2f, .44f) }
        val forcedLabels = listOf("C", "D", "A", "B").mapIndexed { index, key -> box(key, .1f + index * .2f, .4f, .13f + index * .2f, .44f) }
        val values = listOf("11", "22", "33", "44").mapIndexed { index, value -> box(value, .09f + index * .2f, .5f, .15f + index * .2f, .55f) }
        val reversedMissing = listOf("A", "B", "D", "C").mapIndexed { index, key -> box(key, .1f + index * .2f, .4f, .13f + index * .2f, .44f) }
        assertTrue(CardGridParser.fromRolePasses(listOf(heading) + primaryLabels + values, reversedMissing, values).isEmpty())
        for (shift in listOf(0f, .025f)) {
            val shifted = forcedLabels.map { it.copy(left = it.left + shift, right = it.right + shift) }
            assertTrue(CardGridParser.fromRolePasses(listOf(heading) + primaryLabels + values, shifted, values).isEmpty())
        }
    }

    @Test
    fun rolePassesOmitValuesThatContradictUnrestrictedNumericAnchors() {
        val heading = box("GRID", .1f, .2f, .3f, .24f)
        val labels = listOf("A", "B", "C", "D").mapIndexed { index, key -> box(key, .1f + index * .2f, .4f, .13f + index * .2f, .44f) }
        val values = listOf("11", "22", "33", "44").mapIndexed { index, value -> box(value, .09f + index * .2f, .5f, .15f + index * .2f, .55f) }
        val conflicting = values.mapIndexed { index, value -> if (index == 2) value.copy(text = "3") else value }
        val result = CardGridParser.analyzeRolePasses(listOf(heading) + labels.take(2) + values, labels, conflicting)
        assertEquals(mapOf("A" to "11", "B" to "22", "D" to "44"), result.values)
        assertEquals(setOf("C"), result.conflicts)
    }

    @Test
    fun resolvesOnlyObservedIOGlyphsInAUniqueAscendingHeaderLayout() {
        val (primary, header, values) = ambiguousHeaderFixture()
        val grid = CardGridParser.fromRolePasses(primary, header, values)
        assertEquals("100", grid["I"])
        assertEquals("106", grid["O"])
        assertEquals(8, grid.size)
        val noPrintedGlyphs = header.filter { it.text != "0" && it.text != "1" }
        val incomplete = CardGridParser.fromRolePasses(primary, noPrintedGlyphs, values)
        assertFalse(incomplete.containsKey("I"))
        assertFalse(incomplete.containsKey("O"))
    }

    @Test
    fun doesNotResolveIOInSkippedIrregularOrContradictoryHeaders() {
        val (primary, header, values) = ambiguousHeaderFixture()
        val skipped = header.filter { it.text != "0" }.mapIndexed { index, line ->
            line.copy(left = .10f + index * .10f, right = .13f + index * .10f)
        }
        assertFalse(CardGridParser.fromRolePasses(primary, skipped, values).containsKey("I"))
        val irregular = header.map { if (it.text == "K") it.copy(left = it.left + .04f, right = it.right + .04f) else it }
        assertFalse(CardGridParser.fromRolePasses(primary, irregular, values).containsKey("I"))
        assertFalse(CardGridParser.fromRolePasses(primary, irregular, values).containsKey("O"))
        val contradictory = primary.map { if (it.text == "J") it.copy(text = "Q") else it }
        assertTrue(CardGridParser.fromRolePasses(contradictory, header, values).isEmpty())
        val ambiguousPitch = header.filter { it.text in setOf("J", "L", "N", "P", "1") }
        assertFalse(CardGridParser.fromRolePasses(primary, ambiguousPitch, values).containsKey("I"))
    }

    @Test
    fun neverResolves01TokensInTheNumericValueRowAsLabels() {
        val (primary, header, values) = ambiguousHeaderFixture()
        val withoutIO = header.filter { it.text != "0" && it.text != "1" }
        val ghost = values.take(2).mapIndexed { index, line -> line.copy(text = index.toString()) }
        val grid = CardGridParser.fromRolePasses(primary, withoutIO + ghost, values)
        assertFalse(grid.containsKey("I"))
        assertFalse(grid.containsKey("O"))
    }

    @Test
    fun singleMissingLabelProbeNeverStoresAnUnobservedGlyph() {
        val labels = ('A'..'P').mapIndexed { index, key ->
            box(if (key == 'O') "0" else key.toString(), .10f + (index % 8) * .10f,
                .30f + (index / 8) * .25f, .13f + (index % 8) * .10f, .34f + (index / 8) * .25f)
        }.filter { it.text != "I" }
        val values = List(16) { index -> box(index.toString().padStart(2, '0'), .09f + (index % 8) * .10f,
            .40f + (index / 8) * .25f, .15f + (index % 8) * .10f, .45f + (index / 8) * .25f) }
        val primary = listOf(box("GRID", .1f, .1f, .3f, .14f)) + labels.filter { it.text in setOf("A", "B", "D", "J", "K", "L") } + values
        val probe = CardGridParser.missingLabelProbe(primary, labels)!!
        assertEquals("I", probe.key)
        assertFalse(CardGridParser.fromRolePasses(primary, labels, emptyList()).containsKey("I"))
        val observed = box("I", .10f, .55f, .13f, .59f)
        assertEquals("08", CardGridParser.fromRolePasses(primary, labels + observed, emptyList())["I"])
        assertNull(CardGridParser.missingLabelProbe(primary.filter { it.text != "15" }, labels))
        val conflictingHeaderValues = values.map { if (it.text == "03") it.copy(text = "3") else it }
        assertNull(CardGridParser.missingLabelProbe(primary, labels + conflictingHeaderValues))
    }

    @Test
    fun noisyOversizedTextIsBoundedAndDoesNotCreateCells() {
        val noisy = List(256) { CardTextLine("INVALID ".repeat(100)) }
        assertTrue(CardGridParser.parse(noisy).isEmpty())
    }

    @Test
    fun rolePassesNeedMeasuredUnrestrictedAnchors() {
        val labels = listOf("A", "B", "C", "D").mapIndexed { index, key -> box(key, .1f + index * .2f, .4f, .13f + index * .2f, .44f) }
        val values = listOf("11", "22", "33", "44").mapIndexed { index, value -> box(value, .09f + index * .2f, .5f, .15f + index * .2f, .55f) }
        assertTrue(CardGridParser.fromRolePasses(listOf(box("GRID", .1f, .2f, .3f, .24f)), labels, values).isEmpty())
    }

    @Test
    fun analysisNeverExposesValuesInToString() {
        assertEquals("CardGridAnalysis(redacted)", CardGridParser.analyze(listOf(CardTextLine("GRID A1234"))).toString())
    }

    private fun ambiguousHeaderFixture(): Triple<List<CardTextLine>, List<CardTextLine>, List<CardTextLine>> {
        val header = listOf("1", "J", "K", "L", "M", "N", "0", "P").mapIndexed { index, text ->
            box(text, .10f + index * .10f, .4f, .13f + index * .10f, .44f)
        }
        val values = List(8) { index -> box((100 + index).toString(), .09f + index * .10f, .5f, .15f + index * .10f, .55f) }
        val primary = listOf(box("GRID", .1f, .2f, .3f, .24f)) + header.filter { it.text in setOf("J", "K", "L") } + values
        return Triple(primary, header, values)
    }

    private fun parse(text: String) = CardGridParser.parse(text.lines().map { CardTextLine(it) })
    private fun box(text: String, left: Float, top: Float, right: Float, bottom: Float) = CardTextLine(text, left, top, right, bottom)
}
