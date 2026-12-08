package app.kardo.scan

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class CardOcrTest {
    @Test
    fun bundledBestModelReadsNumberExpiryAndName() {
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
            canvas.drawText("RATNAKAR RAVADA", 110f, 505f, ink)

            val fields = readTimed("light-front", bitmap)

            assertEquals("4111111111111111", fields.number)
            assertEquals("12/31", fields.expiry)
            assertEquals("RATNAKAR RAVADA", fields.name)
            assertNull(fields.cvv)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun readsSmallLightLetteringOnDarkCard() {
        val bitmap = Bitmap.createBitmap(1_200, 760, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.rgb(18, 36, 59))
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(228, 238, 250)
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                textSize = 32f
            }
            canvas.drawText("ICICI BANK", 80f, 95f, ink)
            ink.typeface = Typeface.MONOSPACE
            ink.textSize = 44f
            canvas.drawText("5555 5555 5555 4444", 80f, 370f, ink)
            ink.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            ink.textSize = 25f
            canvas.drawText("VALID FROM 01/24", 80f, 475f, ink)
            canvas.drawText("VALID THRU 09/32", 600f, 475f, ink)
            ink.textSize = 30f
            canvas.drawText("ANANYA SHARMA", 80f, 595f, ink)
            canvas.drawText("MASTERCARD", 850f, 665f, ink)

            val fields = readTimed("dark-small-front", bitmap)

            assertEquals("5555555555554444", fields.number)
            assertEquals("09/32", fields.expiry)
            assertEquals("ANANYA SHARMA", fields.name)
            assertEquals("ICICI Bank", fields.suggestions.bank)
            assertNull(fields.cvv)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun readsSeparateNumberTiles() {
        val bitmap = Bitmap.createBitmap(1_200, 760, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.rgb(237, 242, 248))
            val tile = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(113, 135, 157)
                style = Paint.Style.STROKE
                strokeWidth = 2f
            }
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(13, 35, 60)
                typeface = Typeface.MONOSPACE
                textSize = 46f
            }
            for ((index, group) in listOf("4111", "1111", "1111", "1111").withIndex()) {
                val left = 80f + index * 265f
                canvas.drawRoundRect(left, 275f, left + 225f, 375f, 12f, 12f, tile)
                canvas.drawRoundRect(left, 275f, left + 225f, 375f, 12f, 12f, border)
                canvas.drawText(group, left + 32f, 340f, ink)
            }
            ink.textSize = 30f
            canvas.drawText("EXP 08/33", 80f, 495f, ink)
            canvas.drawText("PRIYA MENON", 80f, 595f, ink)

            val fields = readTimed("tiled-front", bitmap)

            assertEquals("4111111111111111", fields.number)
            assertEquals("08/33", fields.expiry)
            assertEquals("PRIYA MENON", fields.name)
            assertNull(fields.cvv)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun readsSecurityCodeFromReverseWithoutInventingNumberOrName() {
        val bitmap = Bitmap.createBitmap(1_200, 760, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.rgb(204, 215, 227))
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(20, 25, 34) }
            canvas.drawRect(0f, 105f, 1_200f, 245f, ink)
            ink.color = Color.WHITE
            canvas.drawRect(80f, 320f, 1_100f, 425f, ink)
            ink.color = Color.BLACK
            ink.typeface = Typeface.MONOSPACE
            ink.textSize = 34f
            canvas.drawText("CVV 736", 800f, 385f, ink)

            val fields = readTimed("reverse-security-code", bitmap)

            assertEquals("736", fields.cvv)
            assertNull(fields.number)
            assertNull(fields.expiry)
            assertNull(fields.name)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun readsPrintedDebitSecurityGridWithoutInventingNumberOrCvv() {
        val bitmap = Bitmap.createBitmap(1_200, 760, Bitmap.Config.ARGB_8888)
        val expected = linkedMapOf(
            "A" to "07", "B" to "34", "C" to "56", "D" to "78",
            "E" to "91", "F" to "23", "G" to "45", "H" to "67",
            "I" to "89", "J" to "11", "K" to "22", "L" to "33",
            "M" to "44", "N" to "55", "O" to "66", "P" to "77",
        )
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.rgb(229, 238, 246))
            val tile = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(14, 31, 49)
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                textSize = 34f
            }
            canvas.drawText("DEBIT CARD SECURITY GRID", 80f, 270f, ink)
            for ((index, entry) in expected.entries.withIndex()) {
                val left = 80f + (index % 8) * 132f
                val top = 335f + (index / 8) * 145f
                canvas.drawRoundRect(left, top, left + 112f, top + 120f, 8f, 8f, tile)
                ink.typeface = Typeface.create("sans-serif", Typeface.BOLD)
                ink.textSize = 32f
                canvas.drawText(entry.key, left + 43f, top + 39f, ink)
                ink.typeface = Typeface.MONOSPACE
                ink.textSize = 35f
                canvas.drawText(entry.value, left + 34f, top + 92f, ink)
            }

            val fields = readTimed("reverse-security-grid", bitmap)

            assertEquals(expected, fields.securityGrid)
            assertNull(fields.number)
            assertNull(fields.cvv)
            assertNull(fields.expiry)
            assertNull(fields.name)
            assertFalse(bitmap.isRecycled)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun cancellationDoesNotRecycleCallersImage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = Bitmap.createBitmap(400, 250, Bitmap.Config.ARGB_8888)
        try {
            val fields = CardOcr.read(context, bitmap) { true }
            assertTrue(fields.isEmpty)
            assertFalse(bitmap.isRecycled)
            assertNull(CardImage.contrastForOcr(bitmap) { true })
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun readsLandscapeTextAtEveryQuarterTurnWithoutRecyclingCallersImages() {
        val layouts = linkedMapOf(
            90 to listOf("4111 1111", "1111 1111"),
            180 to listOf("4111", "1111", "1111 1111"),
            270 to listOf("4111", "1111", "1111", "1111"),
        )
        for ((degrees, groups) in layouts) {
            val upright = landscapeFixture(groups)
            try {
                val rotated = CardImageRotation.rotate(upright, degrees) { false }!!
                try {
                    val fields = readTimed("front-rotation-$degrees", rotated, needNumber = true)
                    assertEquals("4111111111111111", fields.number)
                    assertEquals("12/31", fields.expiry)
                    assertEquals("RATNAKAR RAVADA", fields.name)
                    assertNull(fields.cvv)
                    assertFalse(rotated.isRecycled)
                    assertFalse(upright.isRecycled)
                } finally {
                    rotated.recycle()
                }
            } finally {
                upright.recycle()
            }
        }
    }

    @Test
    fun readsUprightPortraitDesignWithNumberOnFourRows() {
        val bitmap = Bitmap.createBitmap(760, 1_200, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                typeface = Typeface.MONOSPACE
                textSize = 62f
            }
            for ((row, text) in listOf("4111", "1111", "1111", "1111").withIndex()) {
                canvas.drawText(text, 100f, 260f + row * 125f, ink)
            }
            ink.textSize = 35f
            canvas.drawText("EXP 12/31", 100f, 860f, ink)
            canvas.drawText("RATNAKAR RAVADA", 100f, 980f, ink)

            val fields = readTimed("upright-portrait-four-rows", bitmap, needNumber = true)

            assertEquals("4111111111111111", fields.number)
            assertEquals("12/31", fields.expiry)
            assertEquals("RATNAKAR RAVADA", fields.name)
            assertFalse(bitmap.isRecycled)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun rotatesAReverseSideContainingOnlyLabelledSecurityCode() {
        val upright = Bitmap.createBitmap(1_200, 760, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(upright)
            canvas.drawColor(Color.WHITE)
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                typeface = Typeface.MONOSPACE
                textSize = 46f
            }
            canvas.drawText("CVV 007", 700f, 390f, ink)
            val rotated = CardImageRotation.rotate(upright, 90) { false }!!
            try {
                val fields = readTimed("reverse-cvv-rotation-90", rotated, needNumber = true)
                assertEquals("007", fields.cvv)
                assertNull(fields.number)
                assertNull(fields.expiry)
                assertNull(fields.name)
                assertFalse(rotated.isRecycled)
            } finally {
                rotated.recycle()
            }
        } finally {
            upright.recycle()
        }
    }

    @Test
    fun rotationCancellationRetainsCallerOwnershipBeforeAndAfterAllocation() {
        val bitmap = Bitmap.createBitmap(400, 250, Bitmap.Config.ARGB_8888)
        try {
            assertNull(CardImageRotation.rotate(bitmap, 90) { true })
            val checks = AtomicInteger()
            assertNull(CardImageRotation.rotate(bitmap, 270) { checks.incrementAndGet() > 1 })
            assertFalse(bitmap.isRecycled)
        } finally {
            bitmap.recycle()
        }
    }

    private fun landscapeFixture(groups: List<String>): Bitmap = Bitmap.createBitmap(1_000, 630, Bitmap.Config.ARGB_8888).also { bitmap ->
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 48f
            typeface = Typeface.MONOSPACE
        }
        groups.forEachIndexed { row, text -> canvas.drawText(text, 108f, 150f + row * 78f, ink) }
        ink.textSize = 38f
        canvas.drawText("VALID THRU 12/31", 110f, 470f, ink)
        canvas.drawText("RATNAKAR RAVADA", 110f, 550f, ink)
    }

    private fun readTimed(fixture: String, bitmap: Bitmap, needNumber: Boolean = false): CardScanFields {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sampling = AtomicBoolean(true)
        val peakPss = AtomicInteger()
        val sampler = Thread {
            val memory = Debug.MemoryInfo()
            do {
                Debug.getMemoryInfo(memory)
                peakPss.accumulateAndGet(memory.totalPss, ::maxOf)
                SystemClock.sleep(100)
            } while (sampling.get())
        }.apply { isDaemon = true; start() }
        val started = SystemClock.elapsedRealtime()
        try {
            return CardOcr.read(context, bitmap, needNumber)
        } finally {
            val elapsed = SystemClock.elapsedRealtime() - started
            sampling.set(false)
            sampler.join(1_000)
            Log.i("CardOcrBenchmark", "fixture=$fixture elapsedMs=$elapsed peakPssKiB=${peakPss.get()}")
        }
    }
}
