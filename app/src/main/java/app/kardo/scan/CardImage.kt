package app.kardo.scan

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.RectF
import androidx.camera.core.ImageProxy
import kotlin.math.ceil
import kotlin.math.floor

internal object CardImage {
    private const val MAX_DECODE_DIMENSION = 1_600
    private const val MAX_JPEG_BYTES = 12 * 1024 * 1024

    fun decode(image: ImageProxy, guide: RectF): Bitmap? {
        if (image.format != ImageFormat.JPEG) return null
        val buffer = image.planes.firstOrNull()?.buffer?.duplicate() ?: return null
        if (buffer.remaining() !in 1..MAX_JPEG_BYTES) return null
        val jpeg = ByteArray(buffer.remaining())
        val bitmap = try {
            buffer.get(jpeg)
            decodeSampled(jpeg)
        } finally {
            jpeg.fill(0)
        } ?: return null

        var region: Bitmap? = null
        try {
            val crop = image.cropRect
            val xScale = bitmap.width.toFloat() / image.width
            val yScale = bitmap.height.toFloat() / image.height
            val rotation = image.imageInfo.rotationDegrees
            // CameraX shares a viewport between preview and capture. Map the upright guide back
            // into the image's sensor orientation before allocating the cropped bitmap.
            val guideInImage = when (rotation) {
                90 -> RectF(guide.top, 1f - guide.right, guide.bottom, 1f - guide.left)
                180 -> RectF(1f - guide.right, 1f - guide.bottom, 1f - guide.left, 1f - guide.top)
                270 -> RectF(1f - guide.bottom, guide.left, 1f - guide.top, guide.right)
                else -> guide
            }
            val left = floor((crop.left + crop.width() * guideInImage.left) * xScale).toInt()
                .coerceIn(0, bitmap.width - 1)
            val top = floor((crop.top + crop.height() * guideInImage.top) * yScale).toInt()
                .coerceIn(0, bitmap.height - 1)
            val right = ceil((crop.left + crop.width() * guideInImage.right) * xScale).toInt()
                .coerceIn(left + 1, bitmap.width)
            val bottom = ceil((crop.top + crop.height() * guideInImage.bottom) * yScale).toInt()
                .coerceIn(top + 1, bitmap.height)
            val orient = Matrix().apply { setRotate(rotation.toFloat()) }
            region = Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top, orient, true)
            return region
        } finally {
            if (region !== bitmap) bitmap.recycle()
        }
    }

    private fun decodeSampled(jpeg: ByteArray): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
        if (options.outWidth < 1 || options.outHeight < 1) return null
        var sampleSize = 1
        val longestSide = maxOf(options.outWidth, options.outHeight)
        while (longestSide / sampleSize > MAX_DECODE_DIMENSION) sampleSize *= 2
        options.inJustDecodeBounds = false
        options.inSampleSize = sampleSize
        options.inPreferredConfig = Bitmap.Config.ARGB_8888
        return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
    }
}
