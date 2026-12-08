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
    // Retain 1920 px stills; the old limit sampled them down to 960 px before OCR.
    private const val MAX_DECODE_DIMENSION = 2_048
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
    /** One bounded, in-memory retry image. Row buffers avoid a full-size pixel array. */
    fun contrastForOcr(image: Bitmap, cancelled: () -> Boolean): Bitmap? {
        if (cancelled()) return null
        val longest = maxOf(image.width, image.height)
        val scale = (1_400f / longest).coerceIn(1f, 2f).coerceAtMost(1_900f / longest)
        val width = (image.width * scale).toInt().coerceAtLeast(1)
        val height = (image.height * scale).toInt().coerceAtLeast(1)
        val scaled = if (width == image.width && height == image.height) image else
            Bitmap.createScaledBitmap(image, width, height, true)
        var enhanced: Bitmap? = null
        try {
            val histogram = IntArray(256)
            val row = IntArray(width)
            var samples = 0
            for (y in 0 until height step 4) {
                if (cancelled()) return null
                scaled.getPixels(row, 0, width, 0, y, width, 1)
                for (x in 0 until width step 4) {
                    histogram[luminance(row[x])]++
                    samples++
                }
            }
            fun percentile(target: Int): Int {
                var count = 0
                for (value in histogram.indices) {
                    count += histogram[value]
                    if (count >= target.coerceAtLeast(1)) return value
                }
                return 255
            }
            var low = percentile(samples / 200)
            var high = percentile(samples * 199 / 200)
            if (high - low < 32) {
                low = 0
                high = 255
            }
            val invert = percentile(samples / 2) < 128
            val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            enhanced = result
            for (y in 0 until height) {
                if (cancelled()) {
                    result.recycle()
                    enhanced = null
                    return null
                }
                scaled.getPixels(row, 0, width, 0, y, width, 1)
                for (x in row.indices) {
                    var value = ((luminance(row[x]) - low) * 255 / (high - low)).coerceIn(0, 255)
                    if (invert) value = 255 - value
                    row[x] = (0xff shl 24) or (value shl 16) or (value shl 8) or value
                }
                result.setPixels(row, 0, width, 0, y, width, 1)
            }
            return result
        } catch (failure: Throwable) {
            enhanced?.recycle()
            throw failure
        } finally {
            if (scaled !== image) scaled.recycle()
        }
    }

    private fun luminance(pixel: Int): Int =
        (77 * ((pixel ushr 16) and 255) + 150 * ((pixel ushr 8) and 255) +
            29 * (pixel and 255)) ushr 8
}
