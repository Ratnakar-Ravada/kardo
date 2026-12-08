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

class ScanGuideView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val guide = RectF()
    private val shade = Path()
    private val corners = Path()
    private val focusRing = RectF()
    private var showFocus = false
    private val hideFocus = Runnable { clearFocusIndicator() }
    private var capturePulse: ValueAnimator? = null
    private var frameTransition: ValueAnimator? = null
    internal var frameOrientation = CardFrameOrientation.LANDSCAPE
        private set
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xAD0B1724.toInt() }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF7CE4C7.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 3 * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val focusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFB6DCFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        rebuildGuide(w, h)
    }

    private fun rebuildGuide(w: Int, h: Int) {
        val frame = CardFrameGeometry.bounds(w, h, frameOrientation)
        guide.set(frame.left, frame.top, frame.right, frame.bottom)
        val frameHeight = frame.height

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
        invalidate()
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
        if (showFocus) canvas.drawRoundRect(focusRing, 6f * density, 6f * density, focusPaint)
    }

    internal fun normalizedRegion(): RectF {
        if (width <= 0 || height <= 0) return RectF()
        return RectF(guide.left / width, guide.top / height, guide.right / width, guide.bottom / height)
    }

    internal fun setFrameOrientation(orientation: CardFrameOrientation, animate: Boolean = true) {
        if (orientation == frameOrientation) return
        stopCapturePulse()
        clearFocusIndicator()
        finishFrameTransition()
        frameOrientation = orientation
        // Geometry changes immediately. Only the ink fades, so a capture can never retain an
        // intermediate crop rectangle while waiting for autofocus to finish.
        rebuildGuide(width, height)
        if (!animate || !isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) return
        val transition = ValueAnimator.ofInt(110, 255).apply {
            duration = 180
            addUpdateListener {
                cornerPaint.alpha = it.animatedValue as Int
                invalidate()
            }
            doOnEnd {
                frameTransition = null
                cornerPaint.alpha = 255
                invalidate()
            }
        }
        frameTransition = transition
        transition.start()
    }

    internal fun finishFrameTransition() {
        frameTransition?.cancel()
        frameTransition = null
        cornerPaint.alpha = 255
        invalidate()
    }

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

    internal fun showFocusIndicator(x: Float, y: Float) {
        removeCallbacks(hideFocus)
        val radius = 21f * density
        val centerX = x.coerceIn(radius.coerceAtMost(width / 2f), (width - radius).coerceAtLeast(width / 2f))
        val centerY = y.coerceIn(radius.coerceAtMost(height / 2f), (height - radius).coerceAtLeast(height / 2f))
        focusRing.set(centerX - radius, centerY - radius, centerX + radius, centerY + radius)
        showFocus = true
        invalidate()
        postDelayed(hideFocus, 900)
    }

    internal fun clearFocusIndicator() {
        removeCallbacks(hideFocus)
        showFocus = false
        invalidate()
    }

    internal fun stopCapturePulse() {
        capturePulse?.cancel()
        capturePulse = null
        cornerPaint.strokeWidth = 3f * density
        invalidate()
    }

    override fun onDetachedFromWindow() {
        stopCapturePulse()
        clearFocusIndicator()
        finishFrameTransition()
        super.onDetachedFromWindow()
    }
}
