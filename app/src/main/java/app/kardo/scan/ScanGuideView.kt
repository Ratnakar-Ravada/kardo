package app.kardo.scan

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.animation.doOnEnd
import kotlin.math.min

class ScanGuideView(context: Context, attrs: AttributeSet) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val guide = RectF()
    private val shade = Path()
    private val corners = Path()
    private var capturePulse: ValueAnimator? = null
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xAD0B1724.toInt() }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF7CE4C7.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 3 * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val frameWidth = min(w * 0.88f, h * 0.72f * CARD_RATIO)
        val frameHeight = frameWidth / CARD_RATIO
        guide.set((w - frameWidth) / 2, (h - frameHeight) / 2,
            (w + frameWidth) / 2, (h + frameHeight) / 2)

        val radius = min(10 * density, frameHeight * 0.10f)
        val arm = min(22 * density, frameHeight * 0.30f)
        shade.reset()
        shade.fillType = Path.FillType.EVEN_ODD
        shade.addRect(0f, 0f, w.toFloat(), h.toFloat(), Path.Direction.CW)
        shade.addRoundRect(guide, radius, radius, Path.Direction.CW)

        corners.reset()
        addCorner(guide.left, guide.top, arm, radius, 1, 1)
        addCorner(guide.right, guide.top, arm, radius, -1, 1)
        addCorner(guide.right, guide.bottom, arm, radius, -1, -1)
        addCorner(guide.left, guide.bottom, arm, radius, 1, -1)
    }

    private fun addCorner(x: Float, y: Float, arm: Float, radius: Float, dx: Int, dy: Int) {
        corners.moveTo(x, y + dy * arm)
        corners.lineTo(x, y + dy * radius)
        corners.quadTo(x, y, x + dx * radius, y)
        corners.lineTo(x + dx * arm, y)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPath(shade, shadePaint)
        canvas.drawPath(corners, cornerPaint)
    }

    internal fun normalizedRegion() = RectF(
        guide.left / width,
        guide.top / height,
        guide.right / width,
        guide.bottom / height,
    )

    internal fun pulseCapture() {
        stopCapturePulse()
        if (!ValueAnimator.areAnimatorsEnabled()) return
        val pulse = ValueAnimator.ofFloat(0f, 1f, 0f).apply {
            duration = 260
            addUpdateListener {
                cornerPaint.strokeWidth = (3f + 1.5f * (it.animatedValue as Float)) * density
                invalidate()
            }
            doOnEnd { capturePulse = null }
        }
        capturePulse = pulse
        pulse.start()
    }

    internal fun stopCapturePulse() {
        capturePulse?.cancel()
        capturePulse = null
        cornerPaint.strokeWidth = 3f * density
        invalidate()
    }

    override fun onDetachedFromWindow() {
        stopCapturePulse()
        super.onDetachedFromWindow()
    }

    private companion object {
        const val CARD_RATIO = 1.586f
    }
}
