package app.kardo.scan

import kotlin.math.min

internal enum class CardFrameOrientation {
    LANDSCAPE, PORTRAIT;

    val ratio: Float get() = if (this == LANDSCAPE) 1.586f else 1f / 1.586f
    fun toggled() = if (this == LANDSCAPE) PORTRAIT else LANDSCAPE
}

internal data class CardFrameBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    fun normalized(viewWidth: Int, viewHeight: Int): CardFrameBounds =
        if (viewWidth <= 0 || viewHeight <= 0) EMPTY else CardFrameBounds(
            left / viewWidth, top / viewHeight, right / viewWidth, bottom / viewHeight,
        )

    companion object { val EMPTY = CardFrameBounds(0f, 0f, 0f, 0f) }
}

/** Fit the whole card, in either orientation, inside any non-empty preview window. */
internal object CardFrameGeometry {
    fun bounds(width: Int, height: Int, orientation: CardFrameOrientation): CardFrameBounds {
        if (width <= 0 || height <= 0) return CardFrameBounds.EMPTY
        val frameWidth = min(width * .88f, height * .84f * orientation.ratio)
        val frameHeight = frameWidth / orientation.ratio
        return CardFrameBounds(
            (width - frameWidth) / 2f, (height - frameHeight) / 2f,
            (width + frameWidth) / 2f, (height + frameHeight) / 2f,
        )
    }
}
