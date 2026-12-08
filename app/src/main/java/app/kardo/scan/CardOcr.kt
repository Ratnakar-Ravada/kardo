package app.kardo.scan

import android.content.Context
import android.graphics.Bitmap
import android.util.AtomicFile
import app.kardo.catalog.CardSuggestions
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.io.IOException
import java.security.MessageDigest

internal object CardOcr {
    private const val MODEL_PATH = "tessdata/eng.traineddata"
    private const val MODEL_BYTES = 15_400_601L
    private const val MODEL_SHA256 = "8280aed0782fe27257a68ea10fe7ef324ca0f8d85bd2fd145d1c2b560bcb66ba"
    private val modelInstallLock = Any()

    fun read(context: Context, image: Bitmap, needNumber: Boolean = false, cancelled: () -> Boolean = { false }): CardScanFields {
        val empty = CardScanFields(null, null)
        if (cancelled()) return empty
        val modelRoot = File(context.noBackupFilesDir, "ocr-tessdata-best-4.1.0")
        installModel(context, modelRoot)
        if (cancelled()) return empty
        lateinit var engine: TessBaseAPI
        engine = TessBaseAPI { if (cancelled()) engine.stop() }
        var rotated: Bitmap? = null
        try {
            check(engine.init(modelRoot.absolutePath, "eng", TessBaseAPI.OEM_LSTM_ONLY))
            engine.setDebug(false)
            engine.setVariable("debug_file", "/dev/null")
            engine.setVariable("user_defined_dpi", "300")
            engine.setVariable("preserve_interword_spaces", "1")
            var chosenImage = image
            var primary = primaryRead(engine, image, cancelled)
            if (cancelled()) return empty
            if (!CardTextOrientation.canUse(primary.fields, primary.words, primary.grid, needNumber)) {
                val preserveOriginal = CardTextOrientation.isCredible(primary.fields, primary.words, primary.grid)
                var partialAngle: Int? = null
                var partial: Recognition? = null
                var partialScore = 0
                // Only one recognition per alternative, never four complete pipelines.
                // Together with at most two chosen-angle retries this caps native calls at six.
                for (angle in CardTextOrientation.fallbackAngles) {
                    val candidate = CardImageRotation.rotate(image, angle, cancelled) ?: return empty
                    try {
                        val probe = primaryRead(engine, candidate, cancelled)
                        if (cancelled()) return empty
                        if (CardTextOrientation.canUse(probe.fields, probe.words, probe.grid, needNumber)) {
                            rotated = candidate
                            chosenImage = candidate
                            primary = probe
                            break
                        }
                        if (!preserveOriginal) {
                            val score = CardTextOrientation.partialScore(probe.fields, probe.words, probe.grid)
                            if (score > partialScore) {
                                partialScore = score
                                partialAngle = angle
                                partial = probe
                            }
                        }
                    } finally {
                        if (candidate !== rotated) candidate.recycle()
                    }
                }
                // A number may simply be absent on this side. Retain only small parsed
                // results while probing, then recreate the best readable partial angle.
                // This adds no recognition call and never keeps two rotation buffers.
                if (rotated == null && partialAngle != null) {
                    rotated = CardImageRotation.rotate(image, partialAngle, cancelled) ?: return empty
                    chosenImage = rotated
                    primary = checkNotNull(partial)
                }
            }
            return finishOrientation(engine, chosenImage, primary, cancelled)
        } finally {
            engine.recycle()
            rotated?.recycle()
        }
    }

    private fun primaryRead(engine: TessBaseAPI, image: Bitmap, cancelled: () -> Boolean): Recognition {
        engine.setVariable("tessedit_char_whitelist", "")
        engine.setVariable("thresholding_method", "0")
        engine.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT)
        engine.setImage(image)
        return recognize(engine, image.width, image.height, cancelled)
    }

    private fun finishOrientation(
        engine: TessBaseAPI,
        image: Bitmap,
        primary: Recognition,
        cancelled: () -> Boolean,
    ): CardScanFields {
        val empty = CardScanFields(null, null)
        var retry: Bitmap? = null
        var gridRetry: Bitmap? = null
        var probeRetry: Bitmap? = null
        val gridConflicts = mutableSetOf<String>()
        try {
            var fields = primary.fields
            if (cancelled()) return empty
            if (!needsRetry(fields, primary.grid)) return fields

            val primaryRegion = primary.grid.region
            if (primary.grid.hasContext && primaryRegion != null) {
                gridRetry = enlargedGrid(image, primaryRegion, cancelled) ?: return empty
                engine.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
                engine.setVariable("tessedit_char_whitelist", "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789")
                engine.setImage(gridRetry)
                val letters = recognize(engine, gridRetry.width, gridRetry.height, cancelled, primaryRegion)
                if (cancelled()) return empty
                val probe = CardGridParser.missingLabelProbe(primary.words, letters.words)
                val grid = if (probe != null) {
                    probeRetry = enlargedGrid(image, probe.region, cancelled) ?: return empty
                    // Raw-line mode retains thin glyphs that page/character noise removal drops.
                    engine.setPageSegMode(TessBaseAPI.PageSegMode.PSM_RAW_LINE)
                    engine.setVariable("tessedit_char_whitelist", "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789|")
                    engine.setImage(probeRetry)
                    val observed = recognize(engine, probeRetry.width, probeRetry.height, cancelled, probe.region).words
                    val accepted = listOfNotNull(observed.singleOrNull()?.takeIf { word ->
                        if (probe.key == "I") word.text in setOf("I", "1", "|") else word.text in setOf("O", "0")
                    })
                    CardGridParser.analyzeRolePasses(primary.words, letters.words + accepted, emptyList())
                } else {
                    engine.setVariable("tessedit_char_whitelist", "0123456789")
                    engine.setImage(gridRetry)
                    val digits = recognize(engine, gridRetry.width, gridRetry.height, cancelled, primaryRegion)
                    CardGridParser.analyzeRolePasses(primary.words, letters.words, digits.words)
                }
                if (cancelled()) return empty
                gridConflicts += grid.conflicts
                return fields.copy(securityGrid = mergeGrid(fields.securityGrid, grid.values, gridConflicts))
            }

            retry = CardImage.contrastForOcr(image, cancelled) ?: return empty
            engine.setVariable("thresholding_method", "2") // Tesseract 5's local Sauvola threshold.
            engine.setImage(retry)
            val enhanced = recognize(engine, retry.width, retry.height, cancelled)
            fields = fillMissing(fields, enhanced.fields, gridConflicts)
            if (cancelled()) return empty

            val grid = if (enhanced.grid.hasContext) enhanced.grid else primary.grid
            val expected = primary.grid.expectedLabels + enhanced.grid.expectedLabels
            val gridIncomplete = grid.hasContext && (fields.securityGrid.size < 4 || !fields.securityGrid.keys.containsAll(expected))
            val region = grid.region
            // At most three recognition passes. A grid replaces the generic third pass,
            // retaining a larger crop for its small type rather than scanning continuously.
            if (gridIncomplete && region != null) {
                gridRetry = enlargedGrid(image, region, cancelled) ?: return empty
                engine.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
                engine.setVariable("tessedit_char_whitelist", "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789")
                engine.setImage(gridRetry)
                val focused = recognize(engine, gridRetry.width, gridRetry.height, cancelled, region)
                // A focused grid cannot replace PAN/CVV/name with table cells.
                fields = fields.copy(securityGrid = mergeGrid(fields.securityGrid, focused.fields.securityGrid, gridConflicts))
            } else if (!grid.hasContext && fields.cvv == null && (fields.number == null || fields.expiry == null)) {
                val top = retry.height / 4
                engine.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
                engine.setRectangle(0, top, retry.width, retry.height - top)
                fields = fillMissing(fields, recognize(engine, retry.width, retry.height, cancelled).fields, gridConflicts)
            }
            return if (cancelled()) empty else fields
        } finally {
            engine.clear()
            probeRetry?.recycle()
            gridRetry?.recycle()
            retry?.recycle()
        }
    }

    private fun needsRetry(fields: CardScanFields, grid: CardGridAnalysis): Boolean = when {
        grid.hasContext -> grid.isIncomplete || fields.securityGrid.size < 16 || (fields.number != null && (fields.expiry == null || fields.name == null))
        fields.number != null -> fields.expiry == null || fields.name == null
        else -> fields.cvv == null
    }

    private fun recognize(
        engine: TessBaseAPI,
        width: Int,
        height: Int,
        cancelled: () -> Boolean,
        region: CardGridRegion? = null,
    ): Recognition {
        val empty = Recognition(CardScanFields(null, null), CardGridParser.analyze(emptyList()), emptyList())
        if (cancelled()) return empty
        // This entry point enables native progress callbacks and cooperative cancellation.
        engine.getHOCRText(0)
        if (cancelled()) return empty
        val lines = mutableListOf<CardTextLine>()
        val words = mutableListOf<CardTextLine>()
        val iterator = engine.resultIterator ?: return empty
        try {
            fun collect(level: Int, target: MutableList<CardTextLine>, limit: Int) {
                iterator.begin()
                do {
                    if (cancelled()) return
                    val text = iterator.getUTF8Text(level)?.trim().orEmpty()
                    if (text.isNotEmpty()) {
                        val bounds = iterator.getBoundingRect(level)
                        val left = bounds.left.toFloat() / width
                        val top = bounds.top.toFloat() / height
                        val right = bounds.right.toFloat() / width
                        val bottom = bounds.bottom.toFloat() / height
                        val mapped = CardGridRegion(
                            (region?.left ?: 0f) + left * ((region?.right ?: 1f) - (region?.left ?: 0f)),
                            (region?.top ?: 0f) + top * ((region?.bottom ?: 1f) - (region?.top ?: 0f)),
                            (region?.left ?: 0f) + right * ((region?.right ?: 1f) - (region?.left ?: 0f)),
                            (region?.top ?: 0f) + bottom * ((region?.bottom ?: 1f) - (region?.top ?: 0f)),
                        )
                        target += CardTextLine(text, mapped.left.coerceIn(0f, 1f), mapped.top.coerceIn(0f, 1f),
                            mapped.right.coerceIn(0f, 1f), mapped.bottom.coerceIn(0f, 1f),
                            (iterator.confidence(level) / 100f).coerceIn(0f, 1f))
                    }
                } while (target.size < limit && iterator.next(level))
            }
            collect(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE, lines, 128)
            // Word boxes preserve actual column alignment; whitespace in text lines does not.
            collect(TessBaseAPI.PageIteratorLevel.RIL_WORD, words, 256)
        } finally {
            iterator.delete()
        }
        if (cancelled()) return empty
        val grid = CardGridParser.analyze(words.ifEmpty { lines })
        val fields = CardScanParser.parse(lines)
        return Recognition(if (grid.hasContext) fields.copy(securityGrid = grid.values) else fields, grid, words)
    }

    private fun enlargedGrid(image: Bitmap, region: CardGridRegion, cancelled: () -> Boolean): Bitmap? {
        if (cancelled()) return null
        val left = (region.left * image.width).toInt().coerceIn(0, image.width - 1)
        val top = (region.top * image.height).toInt().coerceIn(0, image.height - 1)
        val right = (region.right * image.width).toInt().coerceIn(left + 1, image.width)
        val bottom = (region.bottom * image.height).toInt().coerceIn(top + 1, image.height)
        val crop = Bitmap.createBitmap(image, left, top, right - left, bottom - top)
        var result: Bitmap? = null
        try {
            val scale = (2_200f / maxOf(crop.width, crop.height)).coerceIn(1f, 3f)
            val enlarged = Bitmap.createScaledBitmap(crop, (crop.width * scale).toInt().coerceAtLeast(1), (crop.height * scale).toInt().coerceAtLeast(1), true)
            if (cancelled()) {
                if (enlarged !== crop) enlarged.recycle()
                return null
            }
            // createScaledBitmap may return its input; transfer ownership to the caller.
            result = if (enlarged === image) image.copy(Bitmap.Config.ARGB_8888, false) else enlarged
            return result
        } finally {
            if (crop !== image && crop !== result) crop.recycle()
        }
    }

    private fun fillMissing(first: CardScanFields, next: CardScanFields, conflicts: MutableSet<String>) = CardScanFields(
        number = first.number ?: next.number,
        expiry = first.expiry ?: next.expiry,
        name = first.name ?: next.name,
        cvv = first.cvv ?: next.cvv,
        securityGrid = mergeGrid(first.securityGrid, next.securityGrid, conflicts),
        suggestions = CardSuggestions(
            first.suggestions.bank.ifBlank { next.suggestions.bank },
            first.suggestions.product.ifBlank { next.suggestions.product },
            first.suggestions.cardType.ifBlank { next.suggestions.cardType },
            first.suggestions.network.ifBlank { next.suggestions.network },
            first.suggestions.tier.ifBlank { next.suggestions.tier },
        ),
    )

    private fun mergeGrid(first: Map<String, String>, next: Map<String, String>, conflicts: MutableSet<String>): Map<String, String> {
        conflicts += first.keys.intersect(next.keys).filter { first[it] != next[it] }
        return (first + next).filterKeys { it !in conflicts }.toSortedMap()
    }

    private class Recognition(val fields: CardScanFields, val grid: CardGridAnalysis, val words: List<CardTextLine>)

    private fun installModel(context: Context, root: File) = synchronized(modelInstallLock) {
        val file = File(root, MODEL_PATH)
        if (file.length() == MODEL_BYTES) return@synchronized
        val model = AtomicFile(file)
        val output = model.startWrite()
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var size = 0L
            context.assets.open(MODEL_PATH).use { source ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                    size += count
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            if (size != MODEL_BYTES || hash != MODEL_SHA256) throw IOException("Invalid OCR model")
            model.finishWrite(output)
            File(context.noBackupFilesDir, "ocr-tessdata-fast-4.1.0").deleteRecursively()
        } catch (failure: Exception) {
            model.failWrite(output)
            throw failure
        }
    }
}
