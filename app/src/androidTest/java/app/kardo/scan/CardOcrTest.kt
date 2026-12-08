package app.kardo.scan

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CardOcrTest {
    @Test
    fun bundledNativeModelReadsSyntheticCard() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = Bitmap.createBitmap(1_000, 630, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 58f
                typeface = Typeface.MONOSPACE
            }
            canvas.drawText("4111 1111 1111 1111", 108f, 310f, ink)
            ink.textSize = 38f
            canvas.drawText("VALID THRU 12/31", 110f, 420f, ink)

            val fields = CardOcr.read(context, bitmap)

            assertEquals("4111111111111111", fields.number)
            assertEquals("12/31", fields.expiry)
        } finally {
            bitmap.recycle()
        }
    }
}
