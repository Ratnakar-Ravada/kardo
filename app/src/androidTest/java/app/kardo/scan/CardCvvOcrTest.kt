package app.kardo.scan

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CardCvvOcrTest {
    @Test
    fun readsCodeAboveSignatureInstructionWithoutInventingASignatureTier() {
        val bitmap = Bitmap.createBitmap(1_200, 760, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.rgb(204, 215, 227))
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(20, 25, 34) }
            canvas.drawRect(0f, 105f, 1_200f, 245f, paint)
            paint.color = Color.WHITE
            canvas.drawRect(80f, 320f, 1_100f, 425f, paint)
            paint.color = Color.BLACK
            paint.typeface = Typeface.MONOSPACE
            paint.textSize = 34f
            canvas.drawText("1111 736", 800f, 385f, paint)
            paint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            paint.textSize = 26f
            canvas.drawText("AUTHORIZED SIGNATURE", 80f, 465f, paint)
            canvas.drawText("VISA", 950f, 650f, paint)

            val fields = CardOcr.read(InstrumentationRegistry.getInstrumentation().targetContext, bitmap)

            assertEquals("736", fields.cvv)
            assertNull(fields.number)
            assertNull(fields.expiry)
            assertNull(fields.name)
            assertEquals("", fields.suggestions.tier)
        } finally {
            bitmap.recycle()
        }
    }
}
