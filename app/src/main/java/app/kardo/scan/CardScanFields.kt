package app.kardo.scan

import app.kardo.catalog.CardCatalog
import app.kardo.catalog.CardSuggestions
import app.kardo.vault.CardValidation
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Coordinates are relative to the original card image, including for cropped OCR passes. */
internal data class CardTextLine(
    val text: String,
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
    val confidence: Float? = null,
) {
    override fun toString() = "CardTextLine(redacted)"
}

internal data class CardScanFields(
    val number: String?,
    val expiry: String?,
    val suggestions: CardSuggestions = CardSuggestions(),
    val name: String? = null,
    val cvv: String? = null,
    val securityGrid: Map<String, String> = emptyMap(),
) {
    val isEmpty: Boolean get() = number == null && expiry == null && name == null && cvv == null && securityGrid.isEmpty()
    override fun toString() = "CardScanFields(redacted)"
}

/** Small, bounded parser. Ambiguous values stay empty for the user to review. */
internal object CardScanParser {
    private val numericRun = Regex("(?<![\\p{L}\\p{N}])[0-9OoIlSBZ]+(?:[ \\t-]+[0-9OoIlSBZ]+)*(?![\\p{L}\\p{N}])")
    private val numericGroup = Regex("[0-9OoIlSBZ]+")
    private val date = Regex("(?<![\\p{L}\\p{N}])([0-9OoIl]{1,2})[ \\t]*[/.-][ \\t]*([0-9OoIl]{4}|[0-9OoIl]{2})(?![\\p{L}\\p{N}])")
    private val spacedDate = Regex("(?<![0-9])([0-9]{2})[ \\t]+([0-9]{4}|[0-9]{2})(?![0-9])")
    private val dateLabel = Regex(
        "\\b(?:(?<start>VALID\\s+FROM|MEMBER\\s+SINCE|FROM(?=\\s*$)|ISSUED?(?:\\s+(?:ON|DATE))?|START(?:\\s+DATE)?)|EXP(?:IRY|IRES|IRATION)?(?:\\s+DATE)?|THRU|THROUGH|VALID\\s+(?:TO|THRU|THROUGH|UNTIL))\\b",
        RegexOption.IGNORE_CASE,
    )
    private val cvvLabel = Regex(
        "\\b(?:CVV2?|CVC2?|CID|CVN|CSC|SECURITY\\s+(?:CODE|NUMBER)|(?:CARD\\s+)?(?:VERIFICATION|VALIDATION)\\s+(?:CODE|VALUE))\\b",
        RegexOption.IGNORE_CASE,
    )
    private val nameLabel = Regex(
        "\\b(?:CARD\\s*HOLDER(?:'S)?(?:\\s+NAME)?|CARD\\s*MEMBER(?:'S)?(?:\\s+NAME)?|NAME\\s+ON\\s+(?:THE\\s+)?CARD|NAME(?=\\s*[:=]|\\s*$))\\b",
        RegexOption.IGNORE_CASE,
    )
    private val numberLabel = Regex("\\b(?:CARD|ACCOUNT|ACCT)\\s*(?:NO\\.?|NUMBER|#)\\s*[:=-]?", RegexOption.IGNORE_CASE)
    private val contact = Regex("\\b(?:CALL|TEL(?:EPHONE)?|PHONE|HELPLINE|CUSTOMER|TOLL|FAX|CONTACT|WHATSAPP|SUPPORT)\\b", RegexOption.IGNORE_CASE)
    private val gridLabel = Regex("\\b(?:GRID|MATRIX)\\b", RegexOption.IGNORE_CASE)
    private val alphabetHeader = Regex("(?:[A-Z][ \\t|,:-]+){3,}[A-Z]")
    private val dateBoilerplate = Regex("\\b(?:VERSION|VER|TERMS|CONDITIONS|COPYRIGHT|REVISION|REVISED|DOCUMENT|PRINTED|PRINTING)\\b", RegexOption.IGNORE_CASE)
    private val slogan = Regex("^(?:THE|YOUR|OUR|FOR|WITH|WELCOME|THANK|THANKS|PLEASE|ENJOY|EXPERIENCE|POWER|MORE|EVERY|A WORLD)\\b|\\bAND\\b", RegexOption.IGNORE_CASE)
    private val signature = Regex("\\bAUTHORI[ZS]ED\\s+SIGNATURE\\b|\\bSIGNATURE\\s+(?:PANEL|STRIP)\\b", RegexOption.IGNORE_CASE)
    private val notName = Regex(
        "\\b(?:BANK|BANKING|CREDIT|DEBIT|PREPAID|CARD|CARDHOLDER|CARDMEMBER|NAME|VALID|THRU|THROUGH|EXPIRY|EXPIRES|EXPIRATION|ISSUE|ISSUED|MEMBER|SINCE|SIGNATURE|AUTHORIZED|AUTHORISED|ELECTRONIC|ONLY|USE|NOT|TRANSFERABLE|SERVICE|SERVICES|CUSTOMER|INTERNATIONAL|DOMESTIC|PLATINUM|GOLD|SILVER|SIGNATURE|SECURITY|CODE|CVV|CVC|CID|WORLD|ELITE|INFINITE|REWARDS|REWARD|PAYMENT|PAYMENTS|VISA|MASTERCARD|RUPAY|AMEX|DISCOVER|UNIONPAY|JCB|CONTACTLESS|BUSINESS|CORPORATE)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val separators = Regex("[\\s:;=#/()\\-]*")
    private val plainCode = Regex("[0-9]{3,4}")
    private val signatureCode = Regex("[0-9]{4}[ \\t-]+([0-9]{3})")
    private val threeDigitCode = Regex("[0-9]{3}")
    private val nameCharacters = Regex("[\\p{L}\\p{M} .’'\\-]+")

    fun parse(text: String): CardScanFields = parse(text.lineSequence().take(128).map { CardTextLine(it) }.toList())

    fun parse(lines: List<CardTextLine>): CardScanFields {
        val hasGeometry = lines.any { it.left != 0f || it.top != 0f || it.right != 1f || it.bottom != 1f }
        val clean = lines.take(128).mapNotNull { source ->
            val text = source.text.take(512).replace('\u00a0', ' ').trim()
            if (text.isBlank()) null else source.copy(text = text)
        }
        val positioned = clean.mapIndexed { index, line ->
            if (hasGeometry && listOf(line.left, line.top, line.right, line.bottom).all(Float::isFinite)) {
                Line(line.text, index, line.left.coerceIn(0f, 1f), line.top.coerceIn(0f, 1f), line.right.coerceIn(0f, 1f), line.bottom.coerceIn(0f, 1f))
            } else {
                Line(line.text, index, 0f, index.toFloat() / max(1, clean.size), 1f, (index + 0.7f) / max(1, clean.size))
            }
        }.sortedWith(compareBy<Line> { it.top }.thenBy { it.left })
        // Security grids are a different credential. Their cells must never become a
        // Luhn-valid card number or a guessed CVV, even when laid out in neat tiles.
        val sensitiveLines = withoutGridCells(positioned, hasGeometry)
        val dates = positioned.filterNot { line ->
            dateBoilerplate.containsMatchIn(line.text) ||
                (!dateLabel.containsMatchIn(line.text) && positioned.any { it.index == line.index - 1 && dateBoilerplate.containsMatchIn(it.text) })
        }.flatMap { line -> readDates(line) }
        val numbers = readNumbers(sensitiveLines, dates, hasGeometry)
        val number = numbers.map { it.value }.distinct().singleOrNull()
        val labels = positioned.flatMap { line -> dateLabel.findAll(line.text).map { Label(line, it.range, it.groups["start"] != null) }.toList() }
        val acceptedDates = dates.mapNotNull { token ->
            val label = closestLabel(token.line, token.range, labels, hasGeometry)
            if (label?.isStart == true) null else token to (label != null)
        }
        val labelled = acceptedDates.filter { it.second }.map { it.first.value }
        val expiry = (labelled.ifEmpty { acceptedDates.map { it.first.value } }).distinct().singleOrNull()
        val cvv = readCvv(sensitiveLines, dates, hasGeometry)
        val name = readName(positioned, number, numbers, hasGeometry)
        return CardScanFields(number, expiry, CardCatalog.detect(number.orEmpty(), positioned.joinToString("\n") { it.text }), name, cvv, CardGridParser.parse(clean))
    }

    private fun readDates(line: Line): List<DateValue> {
        val matches = date.findAll(line.text).toMutableList()
        // A separator-free date is accepted only immediately after an expiry/issue label.
        for (label in dateLabel.findAll(line.text)) {
            val suffix = line.text.substring(label.range.last + 1)
            val spaced = spacedDate.find(suffix) ?: continue
            if (!separators.matches(suffix.substring(0, spaced.range.first))) continue
            val start = label.range.last + 1 + spaced.range.first
            val end = start + spaced.value.length - 1
            if (matches.none { overlaps(it.range, start..end) }) {
                val month = spaced.groupValues[1].toIntOrNull() ?: continue
                val year = spaced.groupValues[2]
                if (month in 1..12 && (year.length == 2 || year.startsWith("20"))) {
                    return regularDates(line, matches) + DateValue("%02d/%s".format(Locale.ROOT, month, year.takeLast(2)), line, start..end)
                }
            }
        }
        return regularDates(line, matches)
    }

    private fun regularDates(line: Line, matches: List<MatchResult>): List<DateValue> = matches.mapNotNull { match ->
        val month = digits(match.groupValues[1]).toIntOrNull() ?: return@mapNotNull null
        val year = digits(match.groupValues[2])
        if (month !in 1..12 || (year.length == 4 && !year.startsWith("20"))) return@mapNotNull null
        DateValue("%02d/%s".format(Locale.ROOT, month, year.takeLast(2)), line, match.range)
    }

    private fun readNumbers(lines: List<Line>, dates: List<DateValue>, geometry: Boolean): List<PanValue> {
        val result = mutableListOf<PanValue>()
        val codeRows = lines.flatMap { line ->
            cvvLabel.findAll(line.text).filter { label ->
                val suffix = line.text.substring(label.range.last + 1)
                suffix.isBlank() || separators.matches(suffix)
            }.flatMap { label -> nearbyLines(line, label.range, lines, geometry).asSequence() }.map { it.index }.toList()
        }.toSet()
        val fieldRows = numberFieldRows(lines, codeRows, geometry)
        fun add(raw: String, sources: Set<Int>) {
            validPan(raw)?.let { result += PanValue(it, sources) }
        }
        for (line in lines) {
            if (line.index in fieldRows || contactContext(line, lines, geometry)) continue
            val withoutDates = line.text.toCharArray()
            for (token in dates.filter { it.line.index == line.index }) token.range.forEach { withoutDates[it] = '|' }
            for (run in numericRun.findAll(String(withoutDates))) {
                val groups = numericGroup.findAll(run.value).map { it.value }.toList()
                if (groups.any { it.length >= 12 }) {
                    groups.filter { it.length in 12..19 }.forEach { add(it, setOf(line.index)) }
                } else {
                    if (groups.all { it.length in 4..6 } || (groups.size == 5 && groups.take(4).all { it.length == 4 } && groups.last().length == 3)) {
                        add(run.value, setOf(line.index))
                    }
                    // A separate trailing CVV or a second number must not swallow a complete PAN.
                    if (groups.sumOf(String::length) > 19 || (groups.lastOrNull()?.length ?: 0) in 1..3) {
                        for (start in groups.indices) for (end in start + 1..min(groups.size, start + 5)) {
                            val subset = groups.subList(start, end)
                            if (subset.sumOf(String::length) in 13..19 && subset.all { it.length in 4..6 }) {
                                add(subset.joinToString(" "), setOf(line.index))
                            }
                        }
                    }
                }
            }
        }
        // OCR may return every printed number tile as a separate line/box. Assemble only
        // adjacent numeric-only boxes in a row, or aligned short rows, never arbitrary text.
        val multiline = readNumberRows(lines, fieldRows, geometry)
        result.removeAll { value -> value.sources.any { it in multiline.sources } }
        result += multiline.values
        val chunks = lines.mapNotNull { line ->
            val raw = numberLabel.replace(line.text, "").trim()
            val groups = numericGroup.findAll(raw).map { it.value.length }.toList()
            val credibleChunks = groups.isNotEmpty() && (groups.all { it in 4..6 } || (geometry && groups.size == 1 && groups.single() == 1))
            if (!contactContext(line, lines, geometry) && line.index !in fieldRows && line.index !in multiline.sources && credibleChunks && numericRun.matchEntire(raw) != null && digits(raw).length in 1..11) line to raw else null
        }
        val used = mutableSetOf<Int>()
        for ((first, raw) in chunks) {
            if (first.index in used) continue
            val block = mutableListOf(first to raw)
            var previous = first
            for ((next, nextRaw) in chunks) {
                if (next.index == first.index || next.index in used || block.any { it.first.index == next.index }) continue
                val adjacent = if (geometry) {
                    val sameRow = abs(next.centerY - previous.centerY) <= max(0.025f, min(next.height, previous.height) * 0.55f) && next.left >= previous.right - 0.02f && next.left - previous.right <= 0.18f
                    val nextRow = raw.length > 1 && nextRaw.length > 1 && next.top >= previous.bottom - 0.02f && next.top - previous.bottom <= 0.15f && abs(next.left - first.left) <= 0.16f
                    sameRow || nextRow
                } else next.index == previous.index + 1
                if (!adjacent) continue
                // Do not bridge labels, dates, support text, or a different field between rows.
                if (lines.any { it.index !in block.map { item -> item.first.index } && it.index != next.index && it.top > previous.bottom && it.bottom < next.top }) break
                block += next to nextRaw
                previous = next
                if (block.sumOf { digits(it.second).length } >= 19 || block.size >= 19) break
            }
            if (block.size > 1) {
                // A three/four-digit code can sit beside a complete tiled PAN. Preserve a
                // complete prefix too; conflicting Luhn-valid interpretations stay blank.
                for (end in 2..block.size) {
                    val prefix = block.take(end)
                    val length = prefix.sumOf { digits(it.second).length }
                    if (end == block.size || (length in 13..19 && block[end].second.length in 3..4)) {
                        add(prefix.joinToString(" ") { it.second }, prefix.map { it.first.index }.toSet())
                    }
                }
                used += block.map { it.first.index }
            }
        }
        return result
    }

    /** Complete rows are assembled before validating. No checksum-valid prefix is
     * accepted while the same aligned numeric sequence continues onto another row. */
    private fun readNumberRows(lines: List<Line>, excluded: Set<Int>, geometry: Boolean): PanRows {
        val rows = mutableListOf<NumberRow>()
        val parts = lines.mapNotNull { line ->
            val raw = numberLabel.replace(line.text, "").trim()
            if (line.index in excluded || !numericRun.matches(raw)) null else NumberRow(raw, setOf(line.index), line.left, line.top, line.right, line.bottom,
                numericGroup.findAll(raw).all { it.value.length != 2 })
        }
        val baselines = mutableListOf<MutableList<NumberRow>>()
        for (part in parts) {
            val row = if (geometry) baselines.firstOrNull { group ->
                val anchor = group.first()
                abs(part.centerY - anchor.centerY) <= max(.025f, min(part.height, anchor.height) * .55f) &&
                    max(part.height, anchor.height) <= min(part.height, anchor.height) * 1.8f
            } else null
            if (row == null) baselines += mutableListOf(part) else row += part
        }
        val ordered = if (geometry) baselines.sortedBy { group -> group.minOf { it.top } }.flatMap { it.sortedBy { part -> part.left } } else parts
        for (part in ordered) {
            val previous = rows.lastOrNull()
            val sameRow = geometry && previous != null && abs(part.centerY - previous.centerY) <= max(.025f, min(part.height, previous.height) * .55f) &&
                part.left >= previous.right - .02f && part.left - previous.right <= .18f &&
                max(part.height, previous.height) <= min(part.height, previous.height) * 1.8f
            val between = sameRow && lines.any { other -> other.index !in previous!!.sources && other.index !in part.sources &&
                other.centerY in min(previous.top, part.top)..max(previous.bottom, part.bottom) && other.left >= previous.right - .01f && other.right <= part.left + .01f }
            if (sameRow && !between) {
                rows[rows.lastIndex] = previous!!.append(part)
            } else rows += part
        }
        // An alphabet-only box such as a bank's B logo cannot start a numeric row.
        val numericRows = rows.filter { row -> row.raw.any { it in '0'..'9' } }
        val suppressed = mutableSetOf<Int>()
        val candidates = mutableListOf<PanValue>()
        fun axes(first: NumberRow, next: NumberRow): Set<Int> = buildSet {
            if (abs(first.left - next.left) <= .10f) add(0)
            if (abs(first.centerX - next.centerX) <= .10f) add(1)
            if (abs(first.right - next.right) <= .10f) add(2)
        }
        fun adjacent(first: NumberRow, previous: NumberRow, next: NumberRow, alignment: Set<Int>): Boolean {
            val nearby = if (geometry) next.top >= previous.bottom - .015f && next.top - previous.bottom <= .15f &&
                max(previous.height, next.height) <= min(previous.height, next.height) * 1.8f && axes(first, next).any { it in alignment }
            else next.sources.min() == previous.sources.max() + 1
            if (!nearby) return false
            return lines.none { other -> other.index !in previous.sources && other.index !in next.sources &&
                (if (geometry) other.top > previous.bottom && other.bottom < next.top
                 else other.index in (previous.sources.max() + 1) until next.sources.min()) }
        }
        for (first in numericRows) {
            if (numericRows.any { previous -> previous !== first && adjacent(previous, previous, first, setOf(0, 1, 2)) }) continue
            val block = mutableListOf(first)
            var alignment = setOf(0, 1, 2)
            var ambiguous = false
            while (block.size <= numericRows.size) {
                val last = block.last()
                val possible = numericRows.filter { it !in block && adjacent(first, last, it, alignment) }
                val next = possible.minWithOrNull(compareBy<NumberRow> { it.top }.thenBy { it.left }) ?: break
                val competing = possible.filter { if (geometry) abs(it.centerY - next.centerY) <= .025f else it.sources == next.sources }
                if (competing.size > 1) {
                    suppressed += competing.flatMap { it.sources }
                    ambiguous = true
                    break
                }
                block += next
                if (geometry) alignment = alignment.intersect(axes(first, next))
            }
            if (block.size < 2 && !ambiguous) continue
            suppressed += block.flatMap { it.sources }
            val length = block.sumOf { digits(it.raw).length }
            if (!ambiguous && block.size in 2..4 && length in 12..19 && block.all { it.credible && digits(it.raw).length >= 3 }) {
                validPan(block.joinToString(" ") { it.raw })?.let { full ->
                    candidates += PanValue(full, block.flatMap { row -> row.sources }.toSet())
                    // A whole card number beside a bare code is also a plausible
                    // layout in either order. Keep both valid interpretations ambiguous.
                    if (block.size == 2) {
                        val firstLength = digits(block.first().raw).length
                        val lastLength = digits(block.last().raw).length
                        val whole = when {
                            firstLength in 13..19 && lastLength in 3..4 -> block.first()
                            firstLength in 3..4 && lastLength in 13..19 -> block.last()
                            else -> null
                        }
                        whole?.let { row -> validPan(row.raw)?.takeIf { it != full }?.let { candidates += PanValue(it, row.sources) } }
                    }
                }
            }
        }
        return PanRows(candidates, suppressed)
    }

    /** CVV/signature values and consecutive support-phone rows are field boundaries. */
    private fun numberFieldRows(lines: List<Line>, codes: Set<Int>, geometry: Boolean): Set<Int> {
        val excluded = codes.toMutableSet()
        var otherNumericField = false
        var awaitingCode = false
        var fieldAnchor: Line? = null
        for (line in lines) {
            val explicitNumber = numberLabel.containsMatchIn(line.text)
            val startsOtherField = !explicitNumber && (contact.containsMatchIn(line.text) || cvvLabel.containsMatchIn(line.text))
            val raw = numberLabel.replace(line.text, "").trim()
            val numeric = numericRun.matches(raw)
            when {
                explicitNumber -> { otherNumericField = false; awaitingCode = false; fieldAnchor = null }
                startsOtherField -> {
                    val support = contact.containsMatchIn(line.text)
                    otherNumericField = support || !hasInlineCode(line)
                    awaitingCode = !support && otherNumericField
                    fieldAnchor = line.takeIf { otherNumericField }
                    excluded += line.index
                }
                otherNumericField && numeric -> {
                    val anchor = fieldAnchor
                    val nearby = !geometry || (anchor != null &&
                        ((line.top - anchor.bottom in -.02f.. .15f && anchor.right > line.left && anchor.left < line.right) ||
                         (abs(line.centerY - anchor.centerY) <= .02f && line.left >= anchor.right - .01f && line.left - anchor.right <= .15f)))
                    if (nearby) {
                        excluded += line.index
                        if (awaitingCode && code(raw) != null) {
                            otherNumericField = false; awaitingCode = false; fieldAnchor = null
                        } else fieldAnchor = line
                    } else { otherNumericField = false; awaitingCode = false; fieldAnchor = null }
                }
                !numeric -> { otherNumericField = false; awaitingCode = false; fieldAnchor = null }
            }
            if (signatureCode.matches(raw)) excluded += line.index
            if (digits(raw).length == 3 && numeric && lines.any { label -> signature.containsMatchIn(label.text) &&
                    if (geometry) abs(label.centerY - line.centerY) <= .12f else abs(label.index - line.index) == 1 }) excluded += line.index
        }
        return excluded
    }

    private fun hasInlineCode(line: Line): Boolean = cvvLabel.findAll(line.text).any { label ->
        val suffix = line.text.substring(label.range.last + 1)
        val value = numericGroup.find(suffix)
        value != null && separators.matches(suffix.substring(0, value.range.first)) && code(value.value) != null &&
            !Regex("^\\s+[0-9OoIlSBZ]{3,}").containsMatchIn(suffix.substring(value.range.last + 1))
    }

    private fun plausiblePanLength(number: String): Boolean {
        val firstTwo = number.take(2).toIntOrNull()
        val firstFour = number.take(4).toIntOrNull()
        return when {
            number.startsWith("4") -> number.length in setOf(13, 16, 19)
            firstTwo == 34 || firstTwo == 37 -> number.length == 15
            firstTwo in 51..55 || firstFour in 2221..2720 -> number.length == 16
            else -> number.length in 12..19 // Unknown issuers and manual entry stay unrestricted.
        }
    }

    private fun validPan(raw: String): String? {
        val compact = raw.filterNot { it.isWhitespace() || it == '-' }
        if (compact.length !in 12..19 || compact.count(Char::isDigit) < 8 || compact.count { !it.isDigit() } > 4) return null
        val repaired = digits(compact)
        return repaired.takeIf { it.length == compact.length && plausiblePanLength(it) && CardValidation.isValidNumber(it) }
    }

    private fun readCvv(lines: List<Line>, dates: List<DateValue>, geometry: Boolean): String? {
        val values = mutableSetOf<String>()
        for (line in lines) {
            if (contact.containsMatchIn(line.text)) continue
            for (label in cvvLabel.findAll(line.text)) {
                val suffix = line.text.substring(label.range.last + 1)
                val match = numericGroup.find(suffix)
                if (match != null && separators.matches(suffix.substring(0, match.range.first))) {
                    val start = label.range.last + 1 + match.range.first
                    val range = start until start + match.value.length
                    val rest = suffix.substring(match.range.last + 1)
                    if (dates.none { it.line.index == line.index && overlaps(it.range, range) } && !Regex("^\\s+[0-9OoIlSBZ]{3,}").containsMatchIn(rest)) {
                        code(match.value)?.let(values::add)
                    }
                }
                if (suffix.isBlank() || separators.matches(suffix)) {
                    nearbyLines(line, label.range, lines, geometry).forEach { candidate ->
                        if (dates.none { it.line.index == candidate.index }) code(candidate.text)?.let(values::add)
                    }
                }
            }
        }
        // Common reverse-side strip: last four PAN digits followed by the three-digit code.
        // Without the signature context, neither a bare number nor the PAN's last four is a CVV.
        for (labelLine in lines.filter { signature.containsMatchIn(it.text) }) {
            val label = signature.find(labelLine.text) ?: continue
            val before = labelLine.text.substring(0, label.range.first).trim(' ', ':', '-')
            val after = labelLine.text.substring(label.range.last + 1).trim(' ', ':', '-')
            signatureCode.matchEntire(before)?.groupValues?.get(1)?.let(values::add)
            signatureCode.matchEntire(after)?.groupValues?.get(1)?.let(values::add)
            nearbyLines(labelLine, label.range, lines, geometry).forEach { candidate ->
                if (contactContext(candidate, lines, geometry)) return@forEach
                signatureCode.matchEntire(candidate.text)?.groupValues?.get(1)?.let(values::add)
                if (geometry && candidate.top >= 0.45f && threeDigitCode.matches(candidate.text)) values += candidate.text
            }
            // Signature instructions are often printed UNDER the strip. A bare three-digit
            // value is accepted only in its close upper-right panel; text-only OCR requires
            // the stronger last-four + code pattern on the immediately preceding line.
            signatureLinesAbove(labelLine, label.range, lines, geometry).forEach { candidate ->
                signatureCode.matchEntire(candidate.text)?.groupValues?.get(1)?.let(values::add)
                if (geometry && threeDigitCode.matches(candidate.text)) values += candidate.text
            }
        }
        return values.singleOrNull()
    }

    private fun signatureLinesAbove(label: Line, range: IntRange, lines: List<Line>, geometry: Boolean): List<Line> {
        if (!geometry) return lines.filter { it.index == label.index - 1 && !contactContext(it, lines, geometry) }
        val start = label.xAt(range.first.toFloat())
        val end = label.xAt(range.last + 1f)
        val middle = (start + end) / 2f
        return lines.filter { candidate ->
            val hasTail = signatureCode.matches(candidate.text)
            val bare = threeDigitCode.matches(candidate.text)
            if ((!hasTail && !bare) || candidate.index == label.index || contactContext(candidate, lines, geometry)) return@filter false
            val gap = label.top - candidate.bottom
            val closeAbove = candidate.centerY < label.centerY && gap in -0.01f..0.10f
            // The short instruction is commonly left-aligned under a full-width strip,
            // with the code at its far right. Its text width is not the panel width.
            val horizontal = candidate.left >= start - 0.02f && candidate.right <= 0.98f
            val panel = hasTail || (candidate.top >= 0.35f && label.top >= 0.40f &&
                candidate.left >= middle - 0.02f && candidate.right - candidate.left <= 0.18f && candidate.height <= 0.10f)
            val intervening = lines.any { other ->
                other.index != candidate.index && other.index != label.index &&
                    other.top >= candidate.bottom && other.bottom <= label.top &&
                    other.right > candidate.left && other.left < candidate.right
            }
            val supportRow = lines.any { other ->
                other.index != candidate.index && contact.containsMatchIn(other.text) &&
                    abs(other.centerY - candidate.centerY) <= max(0.025f, min(other.height, candidate.height) * 0.55f)
            }
            closeAbove && horizontal && panel && !intervening && !supportRow
        }
    }

    private fun code(raw: String): String? {
        return raw.takeIf(plainCode::matches)
    }

    private fun readName(lines: List<Line>, number: String?, numbers: List<PanValue>, geometry: Boolean): String? {
        val labelled = mutableSetOf<String>()
        for (line in lines) for (label in nameLabel.findAll(line.text)) {
            val suffix = line.text.substring(label.range.last + 1).trim(' ', ':', '=', '-')
            candidateName(suffix, labelled = true)?.let(labelled::add)
            if (suffix.isBlank()) nearbyLines(line, label.range, lines, geometry).forEach { candidate ->
                candidateName(candidate.text, labelled = true)?.let(labelled::add)
            }
        }
        if (labelled.isNotEmpty()) return labelled.singleOrNull()
        if (number == null) return null
        val sourceIndexes = numbers.filter { it.value == number }.flatMap { it.sources }.toSet()
        val bottom = lines.filter { it.index in sourceIndexes }.maxOfOrNull { it.bottom } ?: return null
        return lines.filter { it.top >= bottom - 0.025f && (!geometry || it.top >= 0.45f) }
            .mapNotNull { candidateName(it.text, labelled = false) }.distinct().singleOrNull()
    }

    private fun candidateName(raw: String, labelled: Boolean): String? {
        val value = raw.replace(Regex("\\s+"), " ").trim()
        if (value.length !in 2..80 || !nameCharacters.matches(value) || notName.containsMatchIn(value) || contact.containsMatchIn(value) || gridLabel.containsMatchIn(value) || alphabetHeader.matches(value)) return null
        val words = value.split(' ')
        if (words.size !in (if (labelled) 1 else 2)..6 || words.none { word -> word.count(Char::isLetter) >= 2 }) return null
        if (!labelled && (value != value.uppercase(Locale.ROOT) || slogan.containsMatchIn(value))) return null
        val catalog = CardCatalog.detect("", value)
        if (listOf(catalog.bank, catalog.product, catalog.cardType, catalog.network, catalog.tier).any(String::isNotBlank)) return null
        return value
    }

    private fun nearbyLines(labelLine: Line, range: IntRange, lines: List<Line>, geometry: Boolean): List<Line> {
        if (!geometry) return lines.filter { it.index == labelLine.index + 1 }
        val center = labelLine.xAt((range.first + range.last + 1) / 2f)
        return lines.filter { next ->
            val sameRow = abs(next.centerY - labelLine.centerY) <= max(0.025f, min(next.height, labelLine.height) * 0.55f) &&
                next.left >= labelLine.xAt(range.last + 1f) - 0.02f && next.left - labelLine.right <= 0.18f
            val below = next.top >= labelLine.bottom - 0.02f && next.top - labelLine.bottom <= 0.16f &&
                (center in next.left - 0.12f..next.right + 0.12f || abs(center - next.centerX) <= 0.22f)
            next.index != labelLine.index && (sameRow || below)
        }.let { candidates ->
            val closestTop = candidates.minOfOrNull { it.top } ?: return emptyList()
            candidates.filter { abs(it.top - closestTop) < 0.03f }
        }
    }

    private fun closestLabel(line: Line, range: IntRange, labels: List<Label>, geometry: Boolean): Label? {
        val sameLine = labels.filter { it.line.index == line.index && it.range.last < range.first }.maxByOrNull { it.range.last }
        if (sameLine != null) return sameLine
        if (!geometry) return labels.filter { it.line.index == line.index - 1 && !date.containsMatchIn(it.line.text) }.lastOrNull()
        val center = line.xAt((range.first + range.last + 1) / 2f)
        return labels.filter { label ->
            val sameRow = abs(label.line.centerY - line.centerY) <= max(0.025f, min(label.line.height, line.height) * 0.55f) &&
                label.line.right <= line.left + 0.02f && line.left - label.line.right <= 0.20f
            val above = label.line.bottom <= line.top + 0.035f && line.top - label.line.bottom <= 0.17f
            label.line.index != line.index && (sameRow || above) &&
                abs(label.line.xAt((label.range.first + label.range.last + 1) / 2f) - center) <= 0.4f
        }.minByOrNull { label ->
            max(0f, line.top - label.line.bottom) + abs(label.line.xAt((label.range.first + label.range.last + 1) / 2f) - center) * 0.6f
        }
    }

    private fun withoutGridCells(lines: List<Line>, geometry: Boolean): List<Line> {
        val headers = lines.filter { gridLabel.containsMatchIn(it.text) || alphabetHeader.matches(it.text) }
        if (headers.isEmpty()) return lines
        // Keep real printed fields above the grid and explicit PAN/CVV labels anywhere.
        // Unlabelled numeric cells below a grid header are deliberately left to review.
        val protected = mutableSetOf<Int>()
        for (line in lines) {
            val labels = numberLabel.findAll(line.text).toList() + cvvLabel.findAll(line.text).toList()
            for (label in labels) {
                protected += line.index
                protected += nearbyLines(line, label.range, lines, geometry).map { it.index }
            }
        }
        return lines.filterNot { line ->
            line.index !in protected && numericRun.matches(line.text) && headers.any { header ->
                if (geometry) line.top >= header.bottom - 0.025f else line.index > header.index
            }
        }
    }

    private fun contactContext(line: Line, lines: List<Line>, geometry: Boolean): Boolean =
        !numberLabel.containsMatchIn(line.text) && (contact.containsMatchIn(line.text) || lines.any { previous ->
            if (!contact.containsMatchIn(previous.text) || numericRun.containsMatchIn(previous.text)) false
            else if (!geometry) previous.index == line.index - 1
            else {
                val below = previous.centerY < line.centerY && line.top - previous.bottom in -.01f.. .12f &&
                    previous.right > line.left && previous.left < line.right
                val beside = abs(previous.centerY - line.centerY) <= .02f && line.left >= previous.right - .01f && line.left - previous.right <= .15f
                (below || beside) && lines.none { other -> other.index != previous.index && other.index != line.index &&
                    other.top >= previous.bottom && other.bottom <= line.top && other.right > line.left && other.left < line.right }
            }
        })

    private fun digits(raw: String): String = buildString {
        for (character in raw) when (character) {
            in '0'..'9' -> append(character)
            'O', 'o' -> append('0')
            'I', 'l' -> append('1')
            'S' -> append('5')
            'B' -> append('8')
            'Z' -> append('2')
        }
    }

    private fun overlaps(a: IntRange, b: IntRange): Boolean = a.first <= b.last && b.first <= a.last

    private class Line(val text: String, val index: Int, val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val centerX get() = (left + right) / 2f
        val centerY get() = (top + bottom) / 2f
        val height get() = max(0.01f, bottom - top)
        fun xAt(character: Float) = left + (right - left) * character / max(1, text.length)
        override fun toString() = "Line(redacted)"
    }
    private class Label(val line: Line, val range: IntRange, val isStart: Boolean)
    private class DateValue(val value: String, val line: Line, val range: IntRange)
    private class NumberRow(val raw: String, val sources: Set<Int>, val left: Float, val top: Float, val right: Float, val bottom: Float, val credible: Boolean) {
        val centerX get() = (left + right) / 2f
        val centerY get() = (top + bottom) / 2f
        val height get() = max(.01f, bottom - top)
        fun append(next: NumberRow) = NumberRow("$raw ${next.raw}", sources + next.sources, min(left, next.left), min(top, next.top), max(right, next.right), max(bottom, next.bottom), credible && next.credible)
        override fun toString() = "NumberRow(redacted)"
    }
    private class PanRows(val values: List<PanValue>, val sources: Set<Int>)
    private class PanValue(val value: String, val sources: Set<Int>)
}
