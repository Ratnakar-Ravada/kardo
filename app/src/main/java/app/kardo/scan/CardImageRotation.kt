package app.kardo.scan

import android.graphics.Bitmap
import android.graphics.Matrix

internal object CardImageRotation {
    /** Returns an owned image, or null on cancellation. Never recycles the caller's image. */
    fun rotate(image: Bitmap, degrees: Int, cancelled: () -> Boolean): Bitmap? {
        require(degrees in CardTextOrientation.fallbackAngles)
        if (cancelled()) return null
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        val transformed = Bitmap.createBitmap(image, 0, 0, image.width, image.height, matrix, false)
        val result = if (transformed === image) image.copy(Bitmap.Config.ARGB_8888, false) else transformed
        if (cancelled()) {
            result.recycle()
            return null
        }
        return result
    }
}
