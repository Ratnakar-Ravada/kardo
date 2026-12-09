package app.kardo.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.MotionEvent
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.Typeface

object Palette {
    val background = Color.rgb(10, 20, 34)
    val surface = Color.rgb(19, 34, 53)
    val raised = Color.rgb(25, 44, 64)
    val border = Color.rgb(42, 63, 85)
    val text = Color.rgb(237, 243, 252)
    val muted = Color.rgb(155, 171, 193)
    val teal = Color.rgb(143, 228, 210)
    val blue = Color.rgb(168, 199, 250)
    val danger = Color.rgb(255, 174, 175)
}

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

fun Context.shape(color: Int = Palette.surface, radius: Int = 22, stroke: Boolean = false): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke) setStroke(dp(1), Palette.border)
    }

fun Context.label(value: String, size: Float = 16f, color: Int = Palette.text, bold: Boolean = false): TextView =
    TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        includeFontPadding = false
        setLineSpacing(dp(3).toFloat(), 1f)
    }

fun Context.column(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
fun Context.row(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
}
fun LinearLayout.addSpace(height: Int) {
    addView(View(context), LinearLayout.LayoutParams(1, context.dp(height)))
}
fun View.pad(horizontal: Int, vertical: Int = horizontal) {
    setPadding(context.dp(horizontal), context.dp(vertical), context.dp(horizontal), context.dp(vertical))
}
fun View.ripple(color: Int = Palette.surface, radius: Int = 20) {
    background = RippleDrawable(ColorStateList.valueOf(0x208FE4D2), context.shape(color, radius), context.shape(Color.WHITE, radius))
}

// Returning false preserves View’s normal click and accessibility handling.
@android.annotation.SuppressLint("ClickableViewAccessibility")
fun View.pressMotion() {
    setOnTouchListener { view, event ->
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            val scale = when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> .975f
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 1f
                else -> return@setOnTouchListener false
            }
            view.animate().scaleX(scale).scaleY(scale).setDuration(120).start()
        }
        false
    }
}

/** Small, consistent stroke icons with no bitmap decoding or icon font dependency. */
class Glyph @JvmOverloads constructor(context: Context, private val kind: String = "card", private val tint: Int = Palette.teal) : View(context) {
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tint
        style = Paint.Style.STROKE
        strokeWidth = 1.7f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private inline fun Canvas.stroke(build: Path.() -> Unit) {
        path.rewind()
        path.build()
        drawPath(path, paint)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.save()
        canvas.translate(width / 2f - context.dp(12), height / 2f - context.dp(12))
        canvas.scale(context.dp(24) / 24f, context.dp(24) / 24f)
        when (kind) {
            "search" -> {
                canvas.drawCircle(10.5f, 10.5f, 6.5f, paint)
                canvas.drawLine(15.5f, 15.5f, 21f, 21f, paint)
            }
            "share" -> {
                canvas.drawCircle(18f, 4f, 2.5f, paint)
                canvas.drawCircle(5f, 12f, 2.5f, paint)
                canvas.drawCircle(18f, 20f, 2.5f, paint)
                canvas.drawLine(7.5f, 10.5f, 15.5f, 5.5f, paint)
                canvas.drawLine(7.5f, 13.5f, 15.5f, 18.5f, paint)
            }
            "copy" -> {
                canvas.drawRoundRect(8f, 8f, 20f, 21f, 2f, 2f, paint)
                canvas.stroke { moveTo(15f, 4f); lineTo(4f, 4f); lineTo(4f, 16f) }
            }
            "scan" -> {
                for (it in 0..3) {
                    canvas.save(); canvas.rotate(it * 90f, 12f, 12f)
                    canvas.stroke { moveTo(4f, 9f); lineTo(4f, 4f); lineTo(9f, 4f) }
                    canvas.restore()
                }
                canvas.drawLine(7f, 12f, 17f, 12f, paint)
            }
            "plus" -> { canvas.drawLine(5f, 12f, 19f, 12f, paint); canvas.drawLine(12f, 5f, 12f, 19f, paint) }
            "lock" -> {
                canvas.drawRoundRect(5f, 10f, 19f, 21f, 3f, 3f, paint)
                canvas.drawArc(8f, 2f, 16f, 16f, 180f, 180f, false, paint)
                canvas.drawLine(12f, 14f, 12f, 17f, paint)
            }
            "shield" -> {
                canvas.stroke { moveTo(12f, 2f); lineTo(20f, 5f); lineTo(19f, 14f); quadTo(17f, 20f, 12f, 22f); quadTo(7f, 20f, 5f, 14f); lineTo(4f, 5f); close() }
                canvas.stroke { moveTo(8f, 12f); lineTo(11f, 15f); lineTo(16f, 9f) }
            }
            "back" -> { canvas.drawLine(5f, 12f, 20f, 12f, paint); canvas.stroke { moveTo(11f, 5f); lineTo(4f, 12f); lineTo(11f, 19f) } }
            "chevron" -> canvas.stroke { moveTo(9f, 5f); lineTo(16f, 12f); lineTo(9f, 19f) }
            "check" -> canvas.stroke { moveTo(4f, 12f); lineTo(10f, 18f); lineTo(21f, 6f) }
            "close" -> {
                canvas.drawLine(6f, 6f, 18f, 18f, paint)
                canvas.drawLine(18f, 6f, 6f, 18f, paint)
            }
            "more" -> {
                paint.style = Paint.Style.FILL
                for (y in intArrayOf(5, 12, 19)) canvas.drawCircle(12f, y.toFloat(), 1.5f, paint)
                paint.style = Paint.Style.STROKE
            }
            "eye" -> {
                canvas.stroke {
                    moveTo(2f, 12f); quadTo(12f, 0f, 22f, 12f)
                    quadTo(12f, 24f, 2f, 12f); close()
                }
                canvas.drawCircle(12f, 12f, 3f, paint)
            }
            "card" -> {
                canvas.drawRoundRect(2f, 5f, 22f, 20f, 3f, 3f, paint)
                canvas.drawLine(2f, 10f, 22f, 10f, paint); canvas.drawLine(6f, 16f, 10f, 16f, paint)
            }
            "settings" -> {
                canvas.drawCircle(12f, 12f, 4f, paint)
                canvas.drawCircle(12f, 12f, 9f, paint)
            }
            "star" -> canvas.stroke {
                for (i in 0..9) {
                    val a = Math.toRadians(i * 36.0 - 90)
                    val r = if (i % 2 == 0) 10.0 else 4.5
                    val x = (12 + kotlin.math.cos(a) * r).toFloat()
                    val y = (12 + kotlin.math.sin(a) * r).toFloat()
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }; close()
            }
        }
        canvas.restore()
    }
}

fun Context.iconButton(kind: String, description: String, action: () -> Unit): View = Glyph(this, kind).apply {
    contentDescription = description
    layoutParams = ViewGroup.LayoutParams(dp(48), dp(48))
    ripple()
    pressMotion()
    setOnClickListener { action() }
}
