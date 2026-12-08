package app.kardo.scan

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Parses only printed A–Z security grids. Numeric OCR substitutions are never guessed. */
internal object CardGridParser {
    private val context = Regex("\\b(?:GRID|MATRIX)\\b", RegexOption.IGNORE_CASE)
    private val pair = Regex("(?<![A-Za-z0-9])([A-Za-z])[ \\t]*[:=.-]?[ \\t]*([0-9]{1,4})(?![A-Za-z0-9])")
    private val compactPairs = Regex("(?:[A-Za-z][0-9]{1,4}){4,26}")
    private val compactPair = Regex("([A-Za-z])([0-9]{1,4})")
    private val word = Regex("[A-Za-z0-9]+")
    private val letter = Regex("[A-Z]")
    private val digits = Regex("[0-9]{1,4}")
    private val punctuation = Regex("[\\s|,:;=./_\\-]*")

    fun parse(lines: List<CardTextLine>): Map<String, String> = analyze(lines).values

    fun analyze(input: List<CardTextLine>): CardGridAnalysis {
        val lines = input.take(256).mapNotNull { line ->
            val text = line.text.take(512).trim()
            if (text.isBlank()) null else line.copy(text = text)
        }
        val geometry = lines.any { it.left != 0f || it.top != 0f || it.right != 1f || it.bottom != 1f }
        val explicit = lines.filter { context.containsMatchIn(it.text) }
        val evidence = mutableListOf<Cell>()
        val labels = mutableListOf<Token>()
        val values = mutableListOf<Token>()
        val headerLabels = mutableSetOf<String>()
        var tokenId = 0
        for ((lineIndex, line) in lines.withIndex()) {
            if (tokenId >= 512) break
            val inline = if (compactPairs.matches(line.text)) compactPair.findAll(line.text).toList() else pair.findAll(line.text).filter { match ->
                // A date beside a letter is not a grid cell.
                !Regex("^[/.][0-9]").containsMatchIn(line.text.substring(match.range.last + 1))
            }.toList()
            val acceptedInline = inline.filter { match ->
                explicit.isNotEmpty() || inline.size >= 2 || punctuation.matches(line.text.removeRange(match.range))
            }
            for (match in acceptedInline.take(512 - tokenId)) {
                evidence += Cell(match.groupValues[1].uppercase(Locale.ROOT), match.groupValues[2], tokenId++, lineIndex)
            }
            val rowLabels = mutableListOf<String>()
            for (match in word.findAll(line.text)) {
                if (tokenId >= 512) break
                if (acceptedInline.any { overlaps(it.range, match.range) }) continue
                val raw = match.value
                val value = if (raw.length == 1 && raw.single() in 'a'..'z') raw.uppercase(Locale.ROOT) else raw
                val token = Token(value, tokenId++, lineIndex,
                    xAt(line, match.range.first.toFloat()), line.top,
                    xAt(line, match.range.last + 1f), line.bottom)
                when {
                    letter.matches(value) -> { labels += token; rowLabels += value }
                    digits.matches(value) -> values += token
                }
            }
            if (consecutive(rowLabels.toSet()) >= 4) headerLabels += rowLabels
        }

        if (geometry) {
            // Words have measured positions in the native recognizer. Match a label only
            // to one clearly closest cell to its right or immediately below it.
            for (label in labels) {
                val candidates = values.mapNotNull { value ->
                    val height = max(label.height, value.height)
                    val sameRow = abs(label.centerY - value.centerY) <= max(.014f, min(label.height, value.height) * .6f) &&
                        value.left >= label.right - .008f && value.left - label.right <= .12f
                    val below = value.top >= label.bottom - .008f && value.top - label.bottom <= .13f &&
                        abs(value.centerX - label.centerX) <= max(.035f, max(label.width, value.width) * .55f)
                    if (!sameRow && !below) null else {
                        val score = if (sameRow) max(0f, value.left - label.right) + abs(value.centerY - label.centerY) * 2f
                        else max(0f, value.top - label.bottom) + abs(value.centerX - label.centerX) * 2f
                        value to score / max(.025f, height)
                    }
                }.sortedBy { it.second }
                val best = candidates.firstOrNull() ?: continue
                // Equal-distance alternatives are ambiguous, even when OCR likes one more.
                if (candidates.drop(1).any { abs(it.second - best.second) <= .18f && it.first.value != best.first.value }) continue
                evidence += Cell(label.value, best.first.value, best.first.id, label.line)
            }
        } else {
            // Text-only compatibility: complete alphabet headers followed by a complete
            // numeric row can be paired by position. Incomplete rows cannot be shifted.
            for (lineIndex in lines.indices) {
                val rowLabels = labels.filter { it.line == lineIndex }
                if (rowLabels.size < 2 || rowLabels.size != word.findAll(lines[lineIndex].text).count()) continue
                val rowValues = values.filter { it.line == lineIndex + 1 }
                if (rowLabels.size != rowValues.size || rowValues.size != word.findAll(lines.getOrNull(lineIndex + 1)?.text.orEmpty()).count()) continue
                rowLabels.zip(rowValues).forEach { (label, value) -> evidence += Cell(label.value, value.value, value.id, lineIndex) }
            }
        }

        val credible = consecutive(evidence.map { it.label }.toSet()) >= 4
        val structuredHeader = consecutive(headerLabels) >= 4 || (geometry && hasAlphabetRow(labels))
        val hasContext = explicit.isNotEmpty() || credible || structuredHeader
        if (!hasContext) return CardGridAnalysis(emptyMap(), emptySet(), null, false)

        // One printed number cannot belong to two different labels. A repeated label with
        // conflicting printed values is omitted rather than resolved by reading order.
        val sharedValues = evidence.groupBy { it.source }.filterValues { cells -> cells.map { it.label }.distinct().size > 1 }.keys
        val unshared = evidence.filter { it.source !in sharedValues }
        val parsed = unshared.groupBy { it.label }.mapNotNull { (key, cells) ->
            cells.map { it.value }.distinct().singleOrNull()?.let { key to it }
        }.sortedBy { it.first }.take(26).toMap()
        val knownLabels = (labels.map { it.value } + evidence.map { it.label } + headerLabels).toSet()
        val sequential = knownLabels.sorted().let { known ->
            // Missing labels inside a clearly sequential A-based grid remain missing cells.
            if (known.firstOrNull() == "A" && knownLabels.size >= 4) ('A'..known.last().single()).map(Char::toString).toSet()
            else knownLabels
        }
        val region = region(labels, values, explicit, geometry)
        return CardGridAnalysis(parsed, sequential, region, true)
    }

    /** Combine role-constrained OCR only inside bands confirmed by unrestricted OCR.
     * The recognizer can otherwise turn values into letters or letters into digits. */
    fun fromRolePasses(primary: List<CardTextLine>, labelPass: List<CardTextLine>, digitPass: List<CardTextLine>): Map<String, String> =
        analyzeRolePasses(primary, labelPass, digitPass).values

    fun analyzeRolePasses(primary: List<CardTextLine>, labelPass: List<CardTextLine>, digitPass: List<CardTextLine>): CardGridRoleResult {
        val original = analyze(primary)
        val region = original.region ?: return CardGridRoleResult(emptyMap(), emptySet())
        if (!original.hasContext) return CardGridRoleResult(emptyMap(), emptySet())
        fun inRegion(line: CardTextLine) = centerY(line) in region.top..region.bottom
        fun asLetter(line: CardTextLine): CardTextLine? {
            val text = line.text.trim()
            return if (text.length == 1 && (text.single() in 'A'..'Z' || text.single() in 'a'..'z')) line.copy(text = text.uppercase(Locale.ROOT)) else null
        }
        val anchors = primary.mapNotNull(::asLetter).filter(::inRegion)
        val labelIdentityTolerance = max(.035f, (primary + labelPass + digitPass).filter {
            digits.matches(it.text.trim()) || (it.text.length == 1 && it.text.single() in 'A'..'Z')
        }.maxOfOrNull { width(it) * .55f } ?: .035f)
        val letters = recoverLabelGlyphs(primary, labelPass).mapNotNull(::asLetter).filter(::inRegion)
        val labelBands = mutableListOf<Band>()
        for (anchor in letters) {
            val row = letters.filter { abs(centerY(it) - centerY(anchor)) <= max(.015f, min(height(it), height(anchor)) * .7f) }
            val column = letters.filter { abs(centerX(it) - centerX(anchor)) <= max(.015f, min(width(it), width(anchor)) * .7f) }
            for ((group, horizontal) in listOf(row to true, column to false)) {
                if (consecutive(group.map { it.text }.toSet()) < 4) continue
                val ordered = group.sortedBy { if (horizontal) centerX(it) else centerY(it) }.map { it.text }
                if (ordered.zipWithNext().any { (a, b) -> a > b }) continue
                val band = if (horizontal) Band(0f, group.minOf { it.top } - .012f, 1f, group.maxOf { it.bottom } + .012f)
                else Band(group.minOf { it.left } - .012f, region.top, group.maxOf { it.right } + .012f, region.bottom)
                val anchored = anchors.filter(band::contains)
                val contradicted = group.any { forced ->
                    val nearest = anchored.minByOrNull { abs(centerX(forced) - centerX(it)) }
                    nearest != null && abs(centerX(forced) - centerX(nearest)) <= labelIdentityTolerance && forced.text != nearest.text
                }
                if (anchored.size >= 2 && !contradicted) labelBands += band
            }
        }
        if (labelBands.isEmpty()) return CardGridRoleResult(emptyMap(), emptySet())
        val acceptedLetters = letters.filter { line -> labelBands.any { it.contains(line) } }
        val numericAnchors = primary.filter { digits.matches(it.text.trim()) && inRegion(it) && labelBands.none { band -> band.contains(it) } }
        val valueBands = mutableListOf<Band>()
        for (anchor in numericAnchors) {
            val row = numericAnchors.filter { abs(centerY(it) - centerY(anchor)) <= max(.018f, min(height(it), height(anchor)) * .8f) }
            val column = numericAnchors.filter { abs(centerX(it) - centerX(anchor)) <= max(.018f, min(width(it), width(anchor)) * .8f) }
            if (row.size >= 3) valueBands += Band(0f, row.minOf { it.top } - .015f, 1f, row.maxOf { it.bottom } + .015f)
            if (column.size >= 3) valueBands += Band(column.minOf { it.left } - .015f, region.top, column.maxOf { it.right } + .015f, region.bottom)
        }
        val acceptedDigits = digitPass.filter { line ->
            digits.matches(line.text.trim()) && valueBands.any { it.contains(line) } && labelBands.none { it.contains(line) }
        }
        val heading = primary.filter { context.containsMatchIn(it.text) }
        val observedValues = parse(heading + acceptedLetters + numericAnchors)
        val constrainedValues = parse(heading + acceptedLetters + acceptedDigits)
        val conflicts = observedValues.keys.intersect(constrainedValues.keys).filter { observedValues[it] != constrainedValues[it] }.toSet()
        return CardGridRoleResult((observedValues + constrainedValues).filterKeys { it !in conflicts }, conflicts)
    }

    /** Resolve only an observed glyph in a uniquely measured alphabet slot. */
    private fun recoverLabelGlyphs(primary: List<CardTextLine>, header: List<CardTextLine>): List<CardTextLine> {
        val alphabet = header.filter { it.text.matches(Regex("[A-Z]")) }
        return header.map { token ->
            val expected = when (token.text.trim()) { "1", "|" -> 'I'; "0" -> 'O'; else -> return@map token }
            val row = alphabet.filter { abs(centerY(it) - centerY(token)) <= max(.012f, min(height(it), height(token)) * .65f) }
            val axis = alphabetAxis(primary, row) ?: return@map token
            if (!axis.contains(expected, centerX(token))) return@map token
            if (primary.any { it.text.matches(Regex("[A-Z]")) && samePosition(token, it) && it.text != expected.toString() }) return@map token
            token.copy(text = expected.toString())
        }
    }

    /** A probe proposes a crop, never a stored key. OCR must still observe its glyph.
     * It is used instead of the third digit pass only when all other values are literal. */
    fun missingLabelProbe(primary: List<CardTextLine>, header: List<CardTextLine>): CardGridLabelProbe? {
        val recovered = recoverLabelGlyphs(primary, header)
        val alphabet = recovered.filter { it.text.matches(Regex("[A-Z]")) }
        val keys = alphabet.map { it.text }.toSet()
        if ("A" !in keys) return null
        val last = keys.maxOrNull()?.single() ?: return null
        val expected = ('A'..last).map(Char::toString).toSet()
        val missing = (expected - keys).singleOrNull() ?: return null
        if (missing != "I" && missing != "O") return null
        val known = fromRolePasses(primary, recovered, recovered)
        if (known.keys != expected - missing) return null
        val minX = alphabet.minOf(::centerX)
        val maxX = alphabet.maxOf(::centerX)
        val probes = mutableListOf<CardGridRegion>()
        for (anchor in alphabet) {
            val row = alphabet.filter { abs(centerY(it) - centerY(anchor)) <= .02f }
            val axis = alphabetAxis(primary, row) ?: continue
            val x = axis.origin + axis.pitch * (missing.single() - 'A')
            if (x !in minX - axis.tolerance..maxX + axis.tolerance || !axis.contains(missing.single(), x)) continue
            val top = (row.minOf { it.top } - .012f).coerceAtLeast(0f)
            val bottom = (row.maxOf { it.bottom } + .012f).coerceAtMost(1f)
            // Keep a modest character border: excessive whitespace can make a
            // one-letter Tesseract crop look like an empty page.
            val halfWidth = axis.pitch * (if (missing == "I") .14f else .24f)
            val box = CardGridRegion((x - halfWidth).coerceAtLeast(0f), top,
                (x + halfWidth).coerceAtMost(1f), bottom)
            if (probes.none { abs(it.top - box.top) < .02f }) probes += box
        }
        return probes.singleOrNull()?.let { CardGridLabelProbe(missing, it) }
    }

    private fun alphabetAxis(primary: List<CardTextLine>, input: List<CardTextLine>): AlphabetAxis? {
        val row = input.sortedBy(::centerX)
        if (row.size < 4 || row.map { it.text }.distinct().size != row.size) return null
        val center = row.map(::centerY).average().toFloat()
        val aligned = primary.filter { it.text.matches(Regex("[A-Z]")) && abs(centerY(it) - center) <= .02f }
        if (aligned.size < 2 || row.any { known -> aligned.any { samePosition(known, it) && known.text != it.text } }) return null
        val pairs = row.zipWithNext()
        if (pairs.any { (a, b) -> b.text.single() <= a.text.single() } || pairs.count { (a, b) -> b.text.single() - a.text.single() == 1 } < 2) return null
        val indexes = row.map { (it.text.single() - 'A').toFloat() }
        val meanIndex = indexes.average().toFloat()
        val meanX = row.map(::centerX).average().toFloat()
        val variance = indexes.sumOf { ((it - meanIndex) * (it - meanIndex)).toDouble() }.toFloat()
        if (variance <= 0f) return null
        val pitch = row.indices.sumOf { ((indexes[it] - meanIndex) * (centerX(row[it]) - meanX)).toDouble() }.toFloat() / variance
        if (pitch !in .025f.. .35f) return null
        val origin = meanX - pitch * meanIndex
        val tolerance = max(.004f, pitch * .075f)
        if (row.indices.any { abs(centerX(row[it]) - (origin + pitch * indexes[it])) > tolerance }) return null
        return AlphabetAxis(origin, pitch, tolerance, centerX(row.first()), centerX(row.last()))
    }

    private class AlphabetAxis(val origin: Float, val pitch: Float, val tolerance: Float, val firstX: Float, val lastX: Float) {
        fun contains(key: Char, x: Float): Boolean = abs(x - (origin + pitch * (key - 'A'))) <= tolerance &&
            ((x - origin) / pitch).roundToInt() == key - 'A' && x >= firstX - pitch * 1.1f && x <= lastX + pitch * 1.1f
    }

    private fun samePosition(a: CardTextLine, b: CardTextLine): Boolean =
        abs(centerX(a) - centerX(b)) <= max(.018f, min(width(a), width(b)) * .7f) &&
            abs(centerY(a) - centerY(b)) <= max(.015f, min(height(a), height(b)) * .7f)

    private class Band(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        fun contains(line: CardTextLine): Boolean = centerX(line) in left..right && centerY(line) in top..bottom
    }
    private fun centerX(line: CardTextLine) = (line.left + line.right) / 2f
    private fun centerY(line: CardTextLine) = (line.top + line.bottom) / 2f
    private fun width(line: CardTextLine) = max(.005f, line.right - line.left)
    private fun height(line: CardTextLine) = max(.005f, line.bottom - line.top)

    private fun hasAlphabetRow(labels: List<Token>): Boolean = labels.any { anchor ->
        consecutive(labels.filter { abs(it.centerY - anchor.centerY) <= max(.015f, min(it.height, anchor.height) * .6f) }.map { it.value }.toSet()) >= 4
    }

    private fun region(labels: List<Token>, values: List<Token>, explicit: List<CardTextLine>, geometry: Boolean): CardGridRegion? {
        if (!geometry) return null
        val relevantTop = (labels.map { it.top } + explicit.map { it.top }).minOrNull() ?: return null
        val lowerValues = values.filter { it.top >= relevantTop - .02f }
        val bottom = (labels.map { it.bottom } + lowerValues.map { it.bottom }).maxOrNull() ?: relevantTop + .3f
        // Keep all columns; missing edge labels are common in small print. The vertical
        // padding also retains the context heading so retries cannot reinterpret cells as PAN.
        return CardGridRegion(0f, (relevantTop - .04f).coerceAtLeast(0f), 1f, max(bottom + .08f, relevantTop + .25f).coerceAtMost(1f))
    }

    private fun consecutive(keys: Set<String>): Int {
        var longest = 0
        var current = 0
        for (key in 'A'..'Z') {
            current = if (key.toString() in keys) current + 1 else 0
            longest = max(longest, current)
        }
        return longest
    }

    private fun xAt(line: CardTextLine, character: Float): Float = line.left + (line.right - line.left) * character / max(1, line.text.length)
    private fun overlaps(a: IntRange, b: IntRange): Boolean = a.first <= b.last && b.first <= a.last

    private class Token(val value: String, val id: Int, val line: Int, val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val centerX get() = (left + right) / 2f
        val centerY get() = (top + bottom) / 2f
        val width get() = max(.005f, right - left)
        val height get() = max(.005f, bottom - top)
        override fun toString() = "GridToken(redacted)"
    }
    private class Cell(val label: String, val value: String, val source: Int, val line: Int) {
        override fun toString() = "GridCell(redacted)"
    }
}

internal class CardGridAnalysis(
    val values: Map<String, String>,
    val expectedLabels: Set<String>,
    val region: CardGridRegion?,
    val hasContext: Boolean,
) {
    val isIncomplete: Boolean get() = hasContext && (values.size < 4 || !values.keys.containsAll(expectedLabels))
    override fun toString() = "CardGridAnalysis(redacted)"
}

internal data class CardGridRegion(val left: Float, val top: Float, val right: Float, val bottom: Float)

internal class CardGridRoleResult(val values: Map<String, String>, val conflicts: Set<String>) {
    override fun toString() = "CardGridRoleResult(redacted)"
}

internal class CardGridLabelProbe(val key: String, val region: CardGridRegion) {
    override fun toString() = "CardGridLabelProbe(redacted)"
}
