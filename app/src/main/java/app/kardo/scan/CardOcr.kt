package app.kardo.scan

import android.content.Context
import android.graphics.Bitmap
import android.util.AtomicFile
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.io.IOException

internal object CardOcr {
    private const val MODEL_PATH = "tessdata/eng.traineddata"
    private const val MODEL_BYTES = 4_113_088L
    private val modelInstallLock = Any()

    fun read(context: Context, image: Bitmap, cancelled: () -> Boolean = { false }): CardScanFields {
        val empty = CardScanFields(null, null)
        if (cancelled()) return empty
        val modelRoot = File(context.noBackupFilesDir, "ocr-tessdata-fast-4.1.0")
        installModel(context, modelRoot)
        if (cancelled()) return empty
        lateinit var engine: TessBaseAPI
        engine = TessBaseAPI { if (cancelled()) engine.stop() }
        try {
            check(engine.init(modelRoot.absolutePath, "eng", TessBaseAPI.OEM_LSTM_ONLY))
            engine.setDebug(false)
            engine.setVariable("debug_file", "/dev/null")
            engine.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT)
            engine.setImage(image)
            if (cancelled()) return empty
            // This entry point enables progress callbacks and cooperative native cancellation.
            engine.getHOCRText(0)
            if (cancelled()) return empty
            return CardScanParser.parse(engine.getUTF8Text().orEmpty())
        } finally {
            engine.recycle()
        }
    }

    private fun installModel(context: Context, root: File) = synchronized(modelInstallLock) {
        val file = File(root, MODEL_PATH)
        if (file.length() == MODEL_BYTES) return@synchronized
        val model = AtomicFile(file)
        val output = model.startWrite()
        try {
            val size = context.assets.open(MODEL_PATH).use { it.copyTo(output) }
            if (size != MODEL_BYTES) throw IOException("Invalid OCR model size")
            model.finishWrite(output)
        } catch (failure: Exception) {
            model.failWrite(output)
            throw failure
        }
    }
}
