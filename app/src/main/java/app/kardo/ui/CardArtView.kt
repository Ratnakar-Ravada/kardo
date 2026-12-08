package app.kardo.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import androidx.core.graphics.ColorUtils
import app.kardo.catalog.BankBrand
import app.kardo.catalog.BankBranding
import app.kardo.vault.CardRecord
import kotlin.math.min
import kotlin.math.roundToInt

class CardArtView(context: Context) : View(context) {
    private val bounds = RectF()
    private val frame = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val regular = Typeface.create("sans-serif", Typeface.NORMAL)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val digits = Typeface.create("monospace", Typeface.NORMAL)
    private var cardLabel = ""
    private var network = ""
    private var lastFour = ""
    private var holderLabel = ""
    private var expiry = ""
    private var tint = 0
    private var brand: BankBrand? = null
    private var logo: Bitmap? = null
    private var bankLabel = "KARDO"
    private var classification = ""
    private var bodyTypeface = regular
    private var titleTypeface = medium
    private val logoBounds = RectF()
    private val logoPlate = RectF()
    private var hasCard = false
    private var face: LinearGradient? = null
    private var glow: RadialGradient? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = "No card selected"
    }

    fun bind(card: CardRecord?, favorite: Boolean = true) {
        hasCard = card != null
        tint = card?.color ?: 0
        brand = card?.bank?.let { BankBranding.resolve(context, it) }
        logo = brand?.let { BankBranding.logo(context, it) }
        bodyTypeface = BankBranding.typeface(context, brand)
        titleTypeface = if (brand?.fontAsset != null) Typeface.create(bodyTypeface, Typeface.BOLD) else medium
        bankLabel = card?.bank?.trim()?.ifBlank { "KARDO" }.orEmpty()
        cardLabel = card?.let { it.label.trim().ifBlank { it.product.ifBlank { "Payment card" } } }.orEmpty()
        classification = card?.let { listOf(it.cardType, it.tier).filter(String::isNotBlank).joinToString(" · ") }.orEmpty()
        network = card?.let { it.network.ifBlank { networkFor(it.number) }.uppercase() }.orEmpty()
        lastFour = card?.number?.takeLast(4).orEmpty()
        holderLabel = card?.holder?.trim()?.ifBlank { "Private card" }.orEmpty()
        expiry = card?.expiry.orEmpty()
        contentDescription = if (card == null) "No card selected" else "$cardLabel, ending in $lastFour"
        updateShaders()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val measuredWidth = resolveSize(context.dp(336), widthMeasureSpec)
        val naturalHeight = (measuredWidth / ASPECT).roundToInt()
        setMeasuredDimension(measuredWidth, resolveSize(naturalHeight, heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val scale = min(w / 360f, h / 218f)
        bounds.set(0.5f, 0.5f, w - 0.5f, h - 0.5f)
        frame.reset()
        frame.addRoundRect(bounds, 23f * scale, 23f * scale, Path.Direction.CW)
        updateShaders()
    }

    private fun updateShaders() {
        if (width < 2 || height < 2) return
        val fallback = when (tint) {
            1 -> Triple(0xFF214260.toInt(), 0xFF253961.toInt(), 0x606588DE)
            2 -> Triple(0xFF333F67.toInt(), 0xFF233855.toInt(), 0x607D78C7)
            else -> Triple(0xFF24475D.toInt(), 0xFF153C47.toInt(), 0x685EB7AA)
        }
        val start = brand?.primaryColor ?: fallback.first
        val middle = brand?.let { shade(it.primaryColor, .62f) } ?: fallback.second
        val highlight = brand?.secondaryColor?.let { (it and 0x00FFFFFF) or 0x38000000 } ?: fallback.third
        face = LinearGradient(
            0f, 0f, width * 0.88f, height * 1.05f,
            if (hasCard) intArrayOf(start, middle, 0xFF11253C.toInt())
            else intArrayOf(Palette.surface, 0xFF172B40.toInt(), Palette.background),
            floatArrayOf(0f, 0.58f, 1f), Shader.TileMode.CLAMP,
        )
        glow = RadialGradient(
            width * 0.95f, height * 0.46f, width * 0.58f,
            if (hasCard) highlight else 0x25427186, Color.TRANSPARENT, Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        if (width < 2 || height < 2) return
        val scale = min(width / 360f, height / 218f)
        paint.style = Paint.Style.FILL
        paint.color = Palette.surface
        paint.shader = face
        canvas.drawPath(frame, paint)
        paint.shader = glow
        canvas.drawPath(frame, paint)
        paint.shader = null

        canvas.save()
        canvas.clipPath(frame)
        drawRings(canvas, scale)
        if (hasCard) drawDetails(canvas, scale) else drawEmpty(canvas, scale)
        canvas.restore()

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(1f, scale)
        paint.color = if (hasCard) 0x7096BDCA else Palette.border
        canvas.drawPath(frame, paint)
        paint.style = Paint.Style.FILL
    }

    private fun drawRings(canvas: Canvas, scale: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 0.75f * scale
        paint.color = if (hasCard) 0x329BE4D6 else 0x246E96AC
        val centerX = width * 0.93f
        val centerY = height * 0.86f
        for (step in 0..6) {
            val radius = (62f + step * 13f) * scale
            canvas.drawCircle(centerX, centerY, radius, paint)
        }
        paint.style = Paint.Style.FILL
    }

    private fun drawDetails(canvas: Canvas, scale: Float) {
        val padding = 23f * scale
        val end = width - padding
        val top = height * 0.19f
        val headerColor = if (brand != null && ColorUtils.calculateContrast(Color.WHITE, brand!!.primaryColor) < 4.5) Palette.background else Palette.text
        text.setup(12f * scale, Palette.text, medium)
        val badgeWidth = text.measureText(network)
        canvas.drawText(network, end - badgeWidth, top, text)
        val image = logo
        if (image == null) {
            text.setup(16f * scale, headerColor, medium)
            drawEllipsized(canvas, bankLabel, padding, top, end - padding - badgeWidth - 14f * scale)
        } else {
            val maxWidth = min(136f * scale, width * .43f)
            val maxHeight = 29f * scale
            val ratio = min(maxWidth / image.width, maxHeight / image.height)
            val imageWidth = image.width * ratio
            val imageHeight = image.height * ratio
            val logoTop = height * .09f
            logoBounds.set(padding, logoTop, padding + imageWidth, logoTop + imageHeight)
            if (brand?.logoOnWhite == true) {
                logoPlate.set(logoBounds)
                logoPlate.inset(-7f * scale, -5f * scale)
                paint.color = Color.WHITE
                canvas.drawRoundRect(logoPlate, 6f * scale, 6f * scale, paint)
            }
            paint.alpha = 255
            paint.isFilterBitmap = true
            canvas.drawBitmap(image, null, logoBounds, paint)
        }

        text.setup(18f * scale, Palette.text, titleTypeface)
        drawEllipsized(canvas, cardLabel, padding, height * .39f, width - padding * 2 - 48f * scale)
        text.setup(10f * scale, 0xDEEAF3FC.toInt(), bodyTypeface)
        drawEllipsized(canvas, classification, padding, height * .49f, width - padding * 2 - 48f * scale)
        drawChip(canvas, end - 34f * scale, height * .33f, scale)

        val numberBase = height * .70f
        paint.color = 0xDDECF6FF.toInt()
        for (group in 0..2) {
            for (index in 0..3) {
                val dotX = padding + (3f + group * 54f + index * 9f) * scale
                canvas.drawCircle(dotX, numberBase - 5f * scale, 2.15f * scale, paint)
            }
        }
        text.setup(22f * scale, Palette.text, digits)
        canvas.drawText(lastFour, padding + 162f * scale, numberBase, text)

        val lowerBase = height * .87f
        text.setup(12f * scale, 0xE6F3F6FC.toInt(), bodyTypeface)
        val expiryWidth = text.measureText(expiry)
        canvas.drawText(expiry, end - expiryWidth, lowerBase, text)
        drawEllipsized(canvas, holderLabel, padding, lowerBase, end - padding - expiryWidth - 18f * scale)
        brand?.let {
            paint.color = it.secondaryColor
            canvas.drawRect(0f, height - 4f * scale, width * .42f, height.toFloat(), paint)
        }
    }

    private fun shade(color: Int, amount: Float): Int = Color.rgb(
        (Color.red(color) * amount).roundToInt(),
        (Color.green(color) * amount).roundToInt(),
        (Color.blue(color) * amount).roundToInt(),
    )


    private fun drawChip(canvas: Canvas, x: Float, y: Float, scale: Float) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(scale, scale)
        paint.color = 0xD1C7E4D7.toInt()
        canvas.drawRoundRect(0f, 0f, 34f, 25f, 5f, 5f, paint)
        paint.color = 0x5364746C
        paint.strokeWidth = 0.75f
        paint.style = Paint.Style.STROKE
        canvas.drawRoundRect(11f, 4.5f, 23f, 20.5f, 3.5f, 3.5f, paint)
        canvas.drawLine(1f, 8f, 11f, 8f, paint)
        canvas.drawLine(1f, 17f, 11f, 17f, paint)
        canvas.drawLine(23f, 8f, 33f, 8f, paint)
        canvas.drawLine(23f, 17f, 33f, 17f, paint)
        paint.style = Paint.Style.FILL
        canvas.restore()
    }

    private fun drawEmpty(canvas: Canvas, scale: Float) {
        canvas.save()
        canvas.translate(width * 0.5f, height * 0.5f)
        canvas.scale(scale, scale)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.4f
        paint.color = 0x597CA7BF
        canvas.drawRoundRect(-42f, -26f, 38f, 24f, 10f, 10f, paint)
        paint.color = Palette.raised
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(-33f, -19f, 47f, 31f, 10f, 10f, paint)
        paint.style = Paint.Style.STROKE
        paint.color = 0xAE7DBDAC.toInt()
        canvas.drawRoundRect(-33f, -19f, 47f, 31f, 10f, 10f, paint)
        canvas.drawLine(-25f, -8f, 39f, -8f, paint)
        paint.style = Paint.Style.FILL
        for (index in 0..3) canvas.drawCircle(-22f + index * 7f, 15f, 1.5f, paint)
        canvas.restore()
    }

    private fun TextPaint.setup(size: Float, tint: Int, face: Typeface) {
        textSize = size
        color = tint
        typeface = face
    }

    private fun drawEllipsized(canvas: Canvas, value: String, x: Float, baseline: Float, room: Float) {
        if (room <= 0) return
        val trimmed = TextUtils.ellipsize(value, text, room, TextUtils.TruncateAt.END)
        canvas.drawText(trimmed, 0, trimmed.length, x, baseline, text)
    }

    private fun networkFor(number: String): String {
        val firstTwo = number.take(2).toIntOrNull() ?: -1
        val firstFour = number.take(4).toIntOrNull() ?: -1
        return when {
            number.startsWith('4') -> "VISA"
            firstTwo in 51..55 || firstFour in 2221..2720 -> "MASTERCARD"
            firstTwo == 34 || firstTwo == 37 -> "AMEX"
            number.startsWith("6011") || firstTwo == 65 || firstFour in 6440..6499 -> "DISCOVER"
            firstFour in 3528..3589 -> "JCB"
            else -> ""
        }
    }

    private companion object {
        const val ASPECT = 1.65f
    }
}
