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
class CardAmexOcrTest {
    @Test
    fun securityCodeAboveTheNumberIsNotANumberContinuation() {
        val image = Bitmap.createBitmap(1_200, 760, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(image)
            canvas.drawColor(Color.WHITE)
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                typeface = Typeface.MONOSPACE
                textSize = 34f
            }
            canvas.drawText("AMERICAN EXPRESS", 100f, 110f, ink)
            canvas.drawText("CID 4003", 840f, 340f, ink)
            ink.textSize = 68f
            canvas.drawText("3782 822463 10005", 100f, 450f, ink)
            ink.textSize = 34f
            canvas.drawText("EXP 08/33", 100f, 550f, ink)
            canvas.drawText("ARJUN KUMAR", 100f, 630f, ink)

            val fields = CardOcr.read(InstrumentationRegistry.getInstrumentation().targetContext, image, needNumber = true)

            assertEquals("378282246310005", fields.number)
            assertEquals("4003", fields.cvv)
            assertEquals("08/33", fields.expiry)
        } finally {
            image.recycle()
        }
    }
}
