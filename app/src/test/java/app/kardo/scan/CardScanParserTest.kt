package app.kardo.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CardScanParserTest {
    @Test
    fun readsGroupedCardNumberAndExpiryWithoutGuessingUnlabelledSecurityCode() {
        val fields = CardScanParser.parse("4111 1111 1111 1111 08 / 2030 123\nCARDHOLDER")

        assertEquals("4111111111111111", fields.number)
        assertEquals("08/30", fields.expiry)
        assertNull(fields.cvv)
        assertNull(fields.name)
    }

    @Test
    fun readsExplicitNameAndSecurityCode() {
        val fields = CardScanParser.parse("CARD NUMBER 4111 1111 1111 1111\nEXP 01/29\nNAME ON CARD: Jane D’Souza\nCVV: 123")

        assertEquals("4111111111111111", fields.number)
        assertEquals("01/29", fields.expiry)
        assertEquals("Jane D’Souza", fields.name)
        assertEquals("123", fields.cvv)
    }

    @Test
    fun readsLabelsOnPreviousLines() {
        val fields = CardScanParser.parse("CARDHOLDER NAME\nRATNAKAR RAVADA\nSECURITY CODE\n321\nEXPIRY DATE\n08-2030")

        assertEquals("RATNAKAR RAVADA", fields.name)
        assertEquals("321", fields.cvv)
        assertEquals("08/30", fields.expiry)
    }

    @Test
    fun prefersLabeledExpiryWhenTwoDatesAppear() {
        val fields = CardScanParser.parse("5555-5555-5555-4444\nVALID FROM 01/25\nVALID THRU\n12/30")

        assertEquals("5555555555554444", fields.number)
        assertEquals("12/30", fields.expiry)
    }

    @Test
    fun supportsExpiryFormatsAndLabelConstrainedSpacedDates() {
        for (text in listOf("EXP 08/30", "EXP 08-30", "EXP 08 / 2030", "EXP 08-2030", "EXP 08.2030", "EXP 08 30", "EXPIRATION DATE: 08 2030", "EXP O8/3O")) {
            assertEquals(text, "08/30", CardScanParser.parse(text).expiry)
        }
        assertNull(CardScanParser.parse("08 30").expiry)
        assertNull(CardScanParser.parse("EXP 08/1930").expiry)
    }

    @Test
    fun doesNotTreatValidFromOrIssueDateAsExpiry() {
        for (text in listOf("VALID FROM\n12/25", "ISSUED 12/25", "MEMBER SINCE 12/25", "START DATE 12-2025")) {
            assertNull(text, CardScanParser.parse(text).expiry)
        }
    }

    @Test
    fun usesColumnGeometryForSeparateStartAndExpiryLabels() {
        val fields = CardScanParser.parse(listOf(
            box("VALID FROM", .13f, .52f, .36f, .56f),
            box("VALID THRU", .60f, .52f, .83f, .56f),
            box("01/25", .15f, .58f, .34f, .64f),
            box("08/30", .62f, .58f, .81f, .64f),
        ))

        assertEquals("08/30", fields.expiry)
    }

    @Test
    fun repairsOnlyConstrainedNumericOcrErrorsWithValidLuhn() {
        assertEquals("4111111111111111", CardScanParser.parse("4I11 1111 1111 1111").number)
        assertEquals("378282246310005", CardScanParser.parse("37B2 822463 10005").number)
        assertNull(CardScanParser.parse("4I11 1111 1111 1110").number)
        assertNull(CardScanParser.parse("IIII IIII IIII IIII").number)
        assertNull(CardScanParser.parse("BILL IS SO BOLD").number)
    }

    @Test
    fun readsPanSplitOverTwoRows() {
        assertEquals("4111111111111111", CardScanParser.parse("4111 1111\n1111 1111").number)
        assertEquals("378282246310005", CardScanParser.parse("3782\n822463\n10005").number)
    }

    @Test
    fun readsContiguousPanAcrossTwoThreeAndFourRows() {
        for (parts in listOf(
            listOf("41111111", "11111111"),
            listOf("4111", "1111", "11111111"),
            listOf("411111", "111111", "1111"),
            listOf("4111", "1111", "1111", "1111"),
            listOf("4111", "111111111111"),
        )) {
            assertEquals(parts.toString(), "4111111111111111", CardScanParser.parse(parts.joinToString("\n")).number)
            assertEquals(parts.toString(), "4111111111111111", CardScanParser.parse(panRows(parts)).number)
        }
        assertEquals("378282246310005", CardScanParser.parse(panRows(listOf("3782", "822463", "10005"))).number)
    }

    @Test
    fun readsUnevenUnknownIssuerLengthsWithoutChangingManualValidation() {
        for ((number, parts) in listOf(
            "911111111116" to listOf("911", "1111", "11116"),
            "91111111111111118" to listOf("911111", "111111", "11118"),
            "911111111111111117" to listOf("911111", "111111", "111117"),
            "9111111111111111115" to listOf("911111", "111111", "1111115"),
            "4222222222222" to listOf("42222", "22222222"),
        )) {
            assertEquals(number, CardScanParser.parse(parts.joinToString("\n")).number)
            assertEquals(number, CardScanParser.parse(panRows(parts)).number)
        }
        assertEquals("911111111116", CardScanParser.parse("911111111116").number)
    }

    @Test
    fun readsCenteredRightAlignedAndSlightlyOffsetNumberRows() {
        val parts = listOf("4111", "1111", "11111111")
        assertEquals("4111111111111111", CardScanParser.parse(panRows(parts, "center")).number)
        assertEquals("4111111111111111", CardScanParser.parse(panRows(parts, "right")).number)
        val offset = panRows(parts).mapIndexed { index, row -> row.copy(left = row.left + index * .02f, right = row.right + index * .02f) }
        assertEquals("4111111111111111", CardScanParser.parse(offset).number)
    }

    @Test
    fun readsMeasuredTopToBottomOrderInsteadOfOcrIterationOrder() {
        val rows = panRows(listOf("3782", "822463", "10005"))
        assertEquals("378282246310005", CardScanParser.parse(listOf(rows[2], rows[0], rows[1])).number)
        assertNull(CardScanParser.parse("3782\n10005\n822463").number)
    }

    @Test
    fun measuredSupportContextUsesVisualProximityInsteadOfOcrIterationOrder() {
        val footer = box("CUSTOMER SERVICE", .10f, .90f, .60f, .95f)
        val rows = panRows(listOf("41111111", "11111111"))
        assertEquals("4111111111111111", CardScanParser.parse(listOf(footer) + rows).number)
        assertEquals("4111111111111111", CardScanParser.parse(listOf(footer, box("4111111111111111", .10f, .40f, .80f, .46f))).number)
        val distantHeader = footer.copy(top = .02f, bottom = .06f)
        assertEquals("4111111111111111", CardScanParser.parse(listOf(distantHeader) + rows.map { it.copy(top = it.top + .3f, bottom = it.bottom + .3f) }).number)
        val nearHeader = box("CUSTOMER SERVICE", .10f, .12f, .60f, .16f)
        assertNull(CardScanParser.parse(listOf(rows[1], nearHeader, rows[0])).number)
        assertNull(CardScanParser.parse("CUSTOMER SERVICE\n41111111\n11111111").number)
    }

    @Test
    fun completeRowRunWinsOverChecksumValidInternalFragments() {
        assertEquals("911111111116", CardScanParser.parse("911111111116").number)
        assertEquals("4002911111111116", CardScanParser.parse("4002\n911111111116").number)
        assertEquals("4002911111111116", CardScanParser.parse(panRows(listOf("4002", "911111111116"))).number)
        assertEquals("4000000000020000", CardScanParser.parse("400000000002\n0000").number)
        assertNull(CardScanParser.parse("400000000002").number)
    }

    @Test
    fun neverStopsAtAValidPrefixWhileAlignedRowsContinue() {
        assertNull(CardScanParser.parse("41111111\n11111111\n11111111").number)
        assertNull(CardScanParser.parse(panRows(listOf("41111111", "11111111", "11111111"))).number)
        assertNull(CardScanParser.parse("4111\n1111\n1111\n1111\n003").number)
        assertNull(CardScanParser.parse(panRows(listOf("4111", "1111", "1111", "1111", "003"))).number)
        assertEquals("4111111111111111003", CardScanParser.parse("411111\n111111\n1111003").number)
    }

    @Test
    fun rejectsDistantMisalignedOrDifferentlySizedRows() {
        val rows = panRows(listOf("41111111", "11111111"))
        assertNull(CardScanParser.parse(listOf(rows[0], rows[1].copy(top = .65f, bottom = .705f))).number)
        assertNull(CardScanParser.parse(listOf(rows[0], rows[1].copy(left = .61f, right = .914f))).number)
        assertNull(CardScanParser.parse(listOf(rows[0], rows[1].copy(bottom = rows[1].top + .02f))).number)
    }

    @Test
    fun neverBridgesLabelsGridCellsOrSupportPhoneRows() {
        for (separator in listOf("VALID THRU", "CVV", "CARDHOLDER NAME", "CUSTOMER SERVICE", "SECURITY GRID", "A B C D")) {
            assertNull(separator, CardScanParser.parse("41111111\n$separator\n11111111").number)
        }
        assertNull(CardScanParser.parse("CUSTOMER SERVICE\n41111111\n11111111").number)
        assertNull(CardScanParser.parse("CVV\n41111111\n11111111").number)
        assertNull(CardScanParser.parse("41\n11\n1111\n11111111").number)
        assertNull(CardScanParser.parse("SECURITY GRID\n41111111\n11111111").number)
        assertEquals("4111111111111111", CardScanParser.parse("CUSTOMER SERVICE\n12345678\n87654321\nCARD NUMBER\n41111111\n11111111").number)
    }

    @Test
    fun neverAppendsASmallerOrLabelledCvvToCompletePan() {
        val fields = CardScanParser.parse(listOf(
            box("4111111111111111", .1f, .25f, .85f, .33f),
            box("003", .1f, .38f, .20f, .41f),
        ))
        assertEquals("4111111111111111", fields.number)
        assertNull(fields.cvv)
        val labelled = CardScanParser.parse("41111111\n11111111\nCVV 003")
        assertEquals("4111111111111111", labelled.number)
        assertEquals("003", labelled.cvv)
        // Both the16-digitPAN and its19-digit concatenation passLuhn.
        assertNull(CardScanParser.parse("4111111111111111\n003").number)
    }

    @Test
    fun leadingBareCodeAndWholeAmexStayAmbiguousWhenCombinedNumberAlsoPassesLuhn() {
        assertNull(CardScanParser.parse("4003\n378282246310005").number)
        assertNull(CardScanParser.parse(panRows(listOf("4003", "378282246310005"), "right")).number)
        assertEquals("4002911111111116", CardScanParser.parse("4002\n911111111116").number)
    }

    @Test
    fun completedInlineCidDoesNotConsumeThePanBelowIt() {
        val text = CardScanParser.parse("CID 4003\n378282246310005")
        assertEquals("378282246310005", text.number)
        assertEquals("4003", text.cvv)
        val measured = CardScanParser.parse(listOf(
            box("CID 4003", .60f, .20f, .90f, .255f),
            box("378282246310005", .30f, .31f, .90f, .365f),
        ))
        assertEquals("378282246310005", measured.number)
        assertEquals("4003", measured.cvv)
    }

    @Test
    fun standaloneCidStopsAfterOneValidCodeAndLeavesTheNextPanAvailable() {
        val text = CardScanParser.parse("CID\n4003\n378282246310005")
        assertEquals("378282246310005", text.number)
        assertEquals("4003", text.cvv)
        val label = box("CID", .78f, .10f, .90f, .145f)
        val code = box("4003", .74f, .20f, .90f, .255f)
        val pan = box("378282246310005", .30f, .31f, .90f, .365f)
        val measured = CardScanParser.parse(listOf(pan, label, code))
        assertEquals("378282246310005", measured.number)
        assertEquals("4003", measured.cvv)
        assertNull(CardScanParser.parse("CVV\n41111111\n11111111").number)
        assertNull(CardScanParser.parse("CUSTOMER SERVICE\n4003\n378282246310005").number)
    }

    @Test
    fun rejectsTwoIndependentValidMultilineCardNumbers() {
        val first = panRows(listOf("41111111", "11111111"))
        val second = panRows(listOf("55555555", "55554444")).map { it.copy(top = it.top + .4f, bottom = it.bottom + .4f) }
        assertNull(CardScanParser.parse(first + second).number)
        assertNull(CardScanParser.parse("41111111\n11111111\nANOTHER CARD\n55555555\n55554444").number)
    }

    @Test
    fun joinsIndividualNumberTilesOnOneRow() {
        val fields = CardScanParser.parse(listOf(
            box("HDFC BANK", .08f, .08f, .40f, .16f),
            box("4111", .08f, .40f, .25f, .48f),
            box("1111", .29f, .40f, .46f, .48f),
            box("1111", .50f, .40f, .67f, .48f),
            box("1111", .71f, .40f, .88f, .48f),
            box("08/30", .60f, .59f, .79f, .65f),
            box("RATNAKAR RAVADA", .08f, .77f, .61f, .84f),
        ))

        assertEquals("4111111111111111", fields.number)
        assertEquals("RATNAKAR RAVADA", fields.name)
        assertEquals("HDFC Bank", fields.suggestions.bank)
    }

    @Test
    fun joinsTilesAcrossTwoAlignedRows() {
        val fields = CardScanParser.parse(listOf(
            box("4111", .10f, .35f, .28f, .43f),
            box("1111", .33f, .35f, .51f, .43f),
            box("1111", .10f, .49f, .28f, .57f),
            box("1111", .33f, .49f, .51f, .57f),
        ))
        assertEquals("4111111111111111", fields.number)
    }

    @Test
    fun readsMultilineTilesDespiteSmallBaselineJitter() {
        val fields = CardScanParser.parse(listOf(
            box("4111", .10f, .351f, .28f, .431f),
            box("1111", .33f, .350f, .51f, .430f),
            box("1111", .10f, .491f, .28f, .571f),
            box("1111", .33f, .490f, .51f, .570f),
        ))
        assertEquals("4111111111111111", fields.number)
    }

    @Test
    fun readsTiledPanWithNearbyCodeWithoutAppendingCodeToNumber() {
        val fields = CardScanParser.parse(listOf(
            box("4111", .05f, .40f, .22f, .47f),
            box("1111", .25f, .40f, .42f, .47f),
            box("1111", .45f, .40f, .62f, .47f),
            box("1111", .65f, .40f, .82f, .47f),
            box("CVC", .10f, .51f, .23f, .56f),
            box("123", .10f, .59f, .23f, .66f),
        ))
        assertEquals("4111111111111111", fields.number)
        assertEquals("123", fields.cvv)
    }

    @Test
    fun readsIndividuallySegmentedDigitsInOneRow() {
        val fields = CardScanParser.parse("4111111111111111".mapIndexed { index, digit ->
            val left = .04f + index * .055f
            box(digit.toString(), left, .40f, left + .04f, .47f)
        })
        assertEquals("4111111111111111", fields.number)
    }

    @Test
    fun neverJoinsNumberFragmentsAcrossLabelsOrDistantRegions() {
        assertNull(CardScanParser.parse("4111 1111\nCONTACT BANK\n1111 1111").number)
        assertNull(CardScanParser.parse(listOf(
            box("4111 1111", .05f, .10f, .45f, .18f),
            box("1111 1111", .55f, .85f, .95f, .93f),
        )).number)
    }

    @Test
    fun rejectsAmbiguousNumbersAndDates() {
        val fields = CardScanParser.parse("4111111111111111\n5555555555554444\n04/30 05/30")

        assertTrue(fields.isEmpty)
    }

    @Test
    fun rejectsAmbiguousCorrectedAndExactNumbersTogether() {
        assertNull(CardScanParser.parse("4I11 1111 1111 1111\n5555 5555 5555 4444").number)
    }

    @Test
    fun rejectsSupportNumbersEvenWhenTheyPassLuhn() {
        val fields = CardScanParser.parse("CUSTOMER SERVICE 4111111111111111\nPHONE 5555 5555 5555 4444\nEXP 08/30")
        assertNull(fields.number)
        assertEquals("08/30", fields.expiry)
        assertNull(CardScanParser.parse("CUSTOMER SERVICE\n4111 1111 1111 1111").number)
    }

    @Test
    fun ignoresSecurityGridRowsAndCellsEvenIfTheirConcatenationPassesLuhn() {
        for (header in listOf("SECURITY GRID", "SECURITY MATRIX", "A B C D E F G H")) {
            val fields = CardScanParser.parse("$header\n41 11 11 11 11 11 11 11")
            assertNull(header, fields.number)
            assertNull(header, fields.cvv)
        }
        val cells = listOf(box("SECURITY GRID", .10f, .20f, .70f, .28f), box("A B C D E F G H", .10f, .35f, .90f, .40f)) +
            listOf("41", "11", "11", "11", "11", "11", "11", "11").mapIndexed { index, value ->
                val left = .08f + index * .11f
                box(value, left, .46f, left + .07f, .52f)
            }
        assertNull(CardScanParser.parse(cells).number)
        assertNull(CardScanParser.parse("41 11 11 11 11 11 11 11").number)
    }

    @Test
    fun preservesRealNumberAndLabelledCodeOutsideSecurityGrid() {
        val fields = CardScanParser.parse("4111 1111 1111 1111\nSECURITY GRID\nA B C D E F G H\n41 11 11 11 11 11 11 11\nCVC: 123")
        assertEquals("4111111111111111", fields.number)
        assertEquals("123", fields.cvv)
        val labelled = CardScanParser.parse("SECURITY GRID\nA B C D E F G H\n41 11 11 11 11 11 11 11\nCARD NUMBER\n4111 1111 1111 1111\nCVV\n123")
        assertEquals("4111111111111111", labelled.number)
        assertEquals("123", labelled.cvv)
        assertNull(CardScanParser.parse("4111 1111 1111 1111\nMATRIX A B C D\n41 11 11 11").name)
    }

    @Test
    fun ignoresDocumentVersionsAndCommonMarketingSlogans() {
        assertNull(CardScanParser.parse("TERMS AND CONDITIONS\nVERSION 08/30").expiry)
        assertNull(CardScanParser.parse("TERMS AND CONDITIONS\n08/30").expiry)
        assertEquals("08/30", CardScanParser.parse("TERMS AND CONDITIONS\nEXP 08/30").expiry)
        for (slogan in listOf("THE PERFECT COMPANION", "YOUR TRAVEL COMPANION", "THANK YOU", "A WORLD OF REWARDS")) {
            assertNull(slogan, CardScanParser.parse("4111 1111 1111 1111\n$slogan").name)
        }
    }

    @Test
    fun returnsOnlyFieldsThatPassedValidation() {
        val fields = CardScanParser.parse("4111111111111110\nEXP 01/29\nCVV 1234")

        assertNull(fields.number)
        assertEquals("01/29", fields.expiry)
        assertEquals("1234", fields.cvv)
    }

    @Test
    fun acceptsProtectedOptionalCodeEvenWhenOtherFieldsAreMissing() {
        val fields = CardScanParser.parse("CID 1234\nEXP 13/27")
        assertNull(fields.expiry)
        assertEquals("1234", fields.cvv)
        assertFalse(fields.isEmpty)
    }

    @Test
    fun neverInfersCvvFromYearPanTailPhoneOrBareDigits() {
        for (text in listOf("123", "1234", "EXP 08/2030", "4111 1111 1111 1111", "CALL 1234", "CVV\nEXP 08/2030", "CVV 4111 1111 1111 1111")) {
            assertNull(text, CardScanParser.parse(text).cvv)
        }
    }

    @Test
    fun neverRepairsSecurityCodesWithoutAChecksum() {
        for (text in listOf("CVV\nB123", "CVV S12", "CVC 12O", "CID I234")) {
            assertNull(text, CardScanParser.parse(text).cvv)
        }
    }

    @Test
    fun rejectsConflictingSecurityCodes() {
        assertNull(CardScanParser.parse("CVV 123\nCVC 321").cvv)
    }

    @Test
    fun readsSignatureStripOnlyWithStrongContext() {
        assertEquals("123", CardScanParser.parse("AUTHORIZED SIGNATURE\n1111 123").cvv)
        assertNull(CardScanParser.parse("1111 123").cvv)
        assertNull(CardScanParser.parse("AUTHORIZED SIGNATURE\n1111").cvv)
        assertEquals("321", CardScanParser.parse(listOf(
            box("AUTHORISED SIGNATURE", .10f, .53f, .55f, .58f),
            box("321", .32f, .62f, .46f, .69f),
        )).cvv)
    }

    @Test
    fun readsTailAndCodeBeforeSignatureInstructionsWithoutGuessingBareTextCode() {
        for (text in listOf(
            "1111 007 AUTHORIZED SIGNATURE",
            "1111 007\nAUTHORISED SIGNATURE",
            "SIGNATURE PANEL\n1111 007",
            "1111-007\nSIGNATURE STRIP",
        )) assertEquals(text, "007", CardScanParser.parse(text).cvv)
        for (text in listOf(
            "007\nAUTHORIZED SIGNATURE", "2030\nAUTHORIZED SIGNATURE", "1111\nAUTHORIZED SIGNATURE",
            "1111 007\nUNRELATED INSTRUCTIONS\nAUTHORIZED SIGNATURE",
            "CUSTOMER SERVICE\n1111 007\nAUTHORIZED SIGNATURE",
        )) assertNull(text, CardScanParser.parse(text).cvv)
    }

    @Test
    fun readsCloseUpperRightSignaturePanelAndPreservesLeadingZero() {
        val label = box("AUTHORIZED SIGNATURE", .10f, .58f, .55f, .63f)
        assertEquals("007", CardScanParser.parse(listOf(
            box("007", .66f, .48f, .78f, .54f), label,
        )).cvv)
        assertEquals("007", CardScanParser.parse(listOf(
            box("1111 007", .48f, .48f, .79f, .54f), label,
        )).cvv)
        // Existing below-label layouts remain supported.
        assertEquals("321", CardScanParser.parse(listOf(
            box("AUTHORIZED SIGNATURE", .10f, .45f, .55f, .50f),
            box("321", .32f, .54f, .44f, .60f),
        )).cvv)
    }

    @Test
    fun readsFarRightCodeAboveShortLeftAlignedSignatureInstructions() {
        val label = box("AUTHORIZED SIGNATURE", .067f, .58f, .33f, .62f)
        assertEquals("736", CardScanParser.parse(listOf(
            box("1111 736", .667f, .47f, .83f, .51f), label,
        )).cvv)
        assertEquals("007", CardScanParser.parse(listOf(
            box("007", .78f, .47f, .86f, .51f), label,
        )).cvv)
        for (candidate in listOf(
            box("007", .04f, .47f, .12f, .51f),
            box("1111 736", .667f, .20f, .83f, .24f),
            box("2030", .78f, .47f, .89f, .51f),
            box("1111", .78f, .47f, .89f, .51f),
        )) assertNull(CardScanParser.parse(listOf(candidate, label)).cvv)
        assertNull(CardScanParser.parse(listOf(
            box("CUSTOMER SERVICE", .067f, .47f, .45f, .51f),
            box("1111 736", .667f, .47f, .83f, .51f), label,
        )).cvv)
        assertNull(CardScanParser.parse(listOf(
            box("007", .78f, .44f, .86f, .48f),
            box("OTHER TEXT", .74f, .50f, .90f, .54f), label,
        )).cvv)
    }

    @Test
    fun signaturePanelDoesNotAbsorbDistantYearPanTailOrUnrelatedCode() {
        val label = box("AUTHORIZED SIGNATURE", .10f, .58f, .55f, .63f)
        for (candidate in listOf(
            box("007", .66f, .20f, .78f, .26f), // A different part of the card.
            box("2030", .66f, .48f, .81f, .54f),
            box("1111", .66f, .48f, .81f, .54f),
            box("007", .06f, .48f, .18f, .54f), // A bare number outside the right panel.
            box("007", .87f, .48f, .99f, .54f), // Too far beyond the signature panel.
        )) assertNull(CardScanParser.parse(listOf(candidate, label)).cvv)
        assertNull(CardScanParser.parse(listOf(
            box("007", .66f, .42f, .78f, .48f),
            box("OTHER TEXT", .62f, .50f, .82f, .55f), label,
        )).cvv)
        assertNull(CardScanParser.parse(listOf(
            box("007", .66f, .48f, .78f, .54f),
            box("123", .45f, .48f, .57f, .54f), label,
        )).cvv)
    }

    @Test
    fun signaturePanelNeverPromotesContactNumbersOrSecurityGridCellsToCvv() {
        val label = box("AUTHORIZED SIGNATURE", .10f, .58f, .55f, .63f)
        assertNull(CardScanParser.parse(listOf(
            box("CUSTOMER SERVICE", .10f, .48f, .58f, .54f),
            box("007", .66f, .48f, .78f, .54f), label,
        )).cvv)
        assertNull(CardScanParser.parse(listOf(
            box("SECURITY GRID", .10f, .30f, .70f, .35f),
            box("A B C D", .10f, .39f, .80f, .43f),
            box("007", .66f, .48f, .78f, .54f), label,
        )).cvv)
        assertNull(CardScanParser.parse("SECURITY GRID\nA B C D\n1111 007\nAUTHORIZED SIGNATURE").cvv)
    }

    @Test
    fun resolvesLabelsAboveNameAndCvvUsingGeometry() {
        val fields = CardScanParser.parse(listOf(
            box("NAME ON CARD", .08f, .50f, .42f, .55f),
            box("CVC", .76f, .50f, .87f, .55f),
            box("JANE DOE", .08f, .59f, .46f, .66f),
            box("123", .76f, .59f, .89f, .66f),
        ))
        assertEquals("JANE DOE", fields.name)
        assertEquals("123", fields.cvv)
    }

    @Test
    fun readsSeparateLabelAndValueBoxesOnSameRow() {
        val fields = CardScanParser.parse(listOf(
            box("VALID FROM", .05f, .30f, .28f, .36f),
            box("01/25", .31f, .30f, .46f, .36f),
            box("EXP", .57f, .30f, .66f, .36f),
            box("08/30", .69f, .30f, .85f, .36f),
            box("CVV", .58f, .62f, .69f, .68f),
            box("123", .73f, .62f, .88f, .68f),
        ))
        assertEquals("08/30", fields.expiry)
        assertEquals("123", fields.cvv)
    }

    @Test
    fun recognizesCredibleLowerCardNameWithoutLabel() {
        val fields = CardScanParser.parse("HDFC BANK\n4111 1111 1111 1111\nVALID THRU 08/30\nRATNAKAR RAVADA\nVISA PLATINUM")
        assertEquals("RATNAKAR RAVADA", fields.name)
        assertEquals("Visa", fields.suggestions.network)
        assertEquals("Platinum", fields.suggestions.tier)
    }

    @Test
    fun rejectsBankNetworkTierAndBoilerplateAsCardholder() {
        for (text in listOf("HDFC BANK", "AMERICAN EXPRESS", "STATE BANK OF INDIA", "REGALIA GOLD", "WORLD ELITE", "AUTHORIZED SIGNATURE", "FOR ELECTRONIC USE ONLY", "NOT TRANSFERABLE", "CUSTOMER SERVICE", "NAME ON CARD")) {
            assertNull(text, CardScanParser.parse("4111 1111 1111 1111\n$text").name)
        }
        assertNull(CardScanParser.parse("JANE DOE").name)
        assertNull(CardScanParser.parse("4111 1111 1111 1111\nJANE DOE\nJOHN DOE").name)
    }

    @Test
    fun supportsMetadataOnlySideWithoutInventingSensitiveFields() {
        val fields = CardScanParser.parse("HDFC BANK\nVISA\nPLATINUM")
        assertTrue(fields.isEmpty)
        assertEquals("HDFC Bank", fields.suggestions.bank)
        assertEquals("Visa", fields.suggestions.network)
        assertEquals("Platinum", fields.suggestions.tier)
    }

    @Test
    fun sensitiveModelsNeverExposeTextInToString() {
        assertEquals("CardTextLine(redacted)", CardTextLine("4111 1111 1111 1111").toString())
        assertEquals("CardScanFields(redacted)", CardScanFields("4111111111111111", "08/30", name = "JANE DOE", cvv = "123").toString())
    }

    private fun panRows(parts: List<String>, alignment: String = "left"): List<CardTextLine> = parts.mapIndexed { index, part ->
        val width = part.length * .038f
        val left = when (alignment) { "center" -> .5f - width / 2f; "right" -> .88f - width; else -> .12f }
        box(part, left, .20f + index * .11f, left + width, .255f + index * .11f)
    }

    private fun box(text: String, left: Float, top: Float, right: Float, bottom: Float) = CardTextLine(text, left, top, right, bottom)
}
