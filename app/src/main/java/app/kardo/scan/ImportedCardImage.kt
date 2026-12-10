package app.kardo.scan

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer

/** Decodes a picker grant in memory. The caller owns, and must recycle, a successful bitmap. */
internal object ImportedCardImage {
    internal const val MAX_ENCODED_BYTES = 20 * 1024 * 1024
    internal const val MAX_DECODE_DIMENSION = 2_048
    private const val MAX_SOURCE_DIMENSION = 32_768
    private const val MAX_SOURCE_PIXELS = 100_000_000L
    private const val READ_CHUNK_BYTES = 64 * 1024
    private val STILL_IMAGE_TYPES = setOf(
        "image/jpeg", "image/png", "image/webp", "image/heif", "image/heic", "image/avif"
    )

    /**
     * Uses only the temporary content-URI grant; never persists a grant, source photo, or cache.
     * Call off the main thread. Cancellation is checked between reads and before/after decoding.
     */
    fun decode(resolver: ContentResolver, uri: Uri, cancelled: () -> Boolean): Bitmap? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || cancelled()) return null
        var encoded: EncodedImage? = null
        var decoded: Bitmap? = null
        var transferred = false
        try {
            resolver.openAssetFileDescriptor(uri, "r")?.use { descriptor ->
                if (cancelled() || descriptor.declaredLength > MAX_ENCODED_BYTES) return null
                descriptor.createInputStream().use { encoded = readBounded(it, cancelled) }
            }
            val photo = encoded ?: return null
            if (cancelled()) return null
            rejectAnimatedPng(photo, cancelled)

            // ImageDecoder applies EXIF rotation and reflection before returning the bitmap.
            // Wrapping the bounded buffer avoids an additional full-photo byte-array copy.
            val source = ImageDecoder.createSource(ByteBuffer.wrap(photo.bytes, 0, photo.length))
            decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val width = info.size.width
                val height = info.size.height
                if (cancelled() || info.isAnimated || info.mimeType !in STILL_IMAGE_TYPES ||
                    width !in 1..MAX_SOURCE_DIMENSION || height !in 1..MAX_SOURCE_DIMENSION ||
                    width.toLong() * height > MAX_SOURCE_PIXELS
                ) throw RejectedImage()

                val longest = maxOf(width, height)
                if (longest > MAX_DECODE_DIMENSION) {
                    decoder.setTargetSize(
                        (width.toLong() * MAX_DECODE_DIMENSION / longest).toInt().coerceAtLeast(1),
                        (height.toLong() * MAX_DECODE_DIMENSION / longest).toInt().coerceAtLeast(1)
                    )
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                // Never pass a truncated/partly decoded photo to recognition.
                decoder.setOnPartialImageListener { false }
            }
            val result = decoded
            if (cancelled() || result.width > MAX_DECODE_DIMENSION ||
                result.height > MAX_DECODE_DIMENSION || result.config == Bitmap.Config.HARDWARE
            ) return null
            transferred = true
            return result
        } catch (_: IOException) {
            return null
        } catch (_: RuntimeException) {
            // Covers revoked grants, faulty providers, unsupported formats, and rejected headers.
            return null
        } catch (_: OutOfMemoryError) {
            // Even a bounded import can fail on a device already under severe memory pressure.
            return null
        } finally {
            encoded?.bytes?.fill(0)
            if (!transferred) decoded?.recycle()
        }
    }

    private fun readBounded(stream: InputStream, cancelled: () -> Boolean): EncodedImage? {
        var bytes = ByteArray(READ_CHUNK_BYTES)
        var length = 0
        var transferred = false
        try {
            while (!cancelled()) {
                if (length == MAX_ENCODED_BYTES) {
                    // Do not trust a provider's declared size, including unknown-length streams.
                    if (stream.read() != -1 || cancelled()) return null
                    transferred = true
                    return EncodedImage(bytes, length)
                }
                if (length == bytes.size) {
                    val enlarged = bytes.copyOf(minOf(bytes.size * 2, MAX_ENCODED_BYTES))
                    bytes.fill(0)
                    bytes = enlarged
                }
                val count = stream.read(bytes, length, minOf(READ_CHUNK_BYTES, bytes.size - length))
                when {
                    count < 0 -> {
                        if (length == 0 || cancelled()) return null
                        transferred = true
                        return EncodedImage(bytes, length)
                    }
                    count == 0 -> {
                        // A misbehaving provider must not leave a busy read loop behind.
                        val next = stream.read()
                        if (next == -1) {
                            if (length == 0 || cancelled()) return null
                            transferred = true
                            return EncodedImage(bytes, length)
                        }
                        bytes[length++] = next.toByte()
                    }
                    else -> length += count
                }
            }
            return null
        } finally {
            if (!transferred) bytes.fill(0)
        }
    }

    private fun rejectAnimatedPng(photo: EncodedImage, cancelled: () -> Boolean) {
        val bytes = photo.bytes
        if (photo.length < 8 || unsignedInt(bytes, 0) != 0x89504e47L ||
            unsignedInt(bytes, 4) != 0x0d0a1a0aL
        ) return
        // Some OS versions decode APNG as an ordinary PNG and report isAnimated=false.
        // acTL precedes IDAT in APNG; inspect only bounded header chunks, never pixel data.
        var offset = 8
        repeat(256) {
            if (cancelled() || offset.toLong() + 12 > photo.length) throw RejectedImage()
            val chunkLength = unsignedInt(bytes, offset)
            when (unsignedInt(bytes, offset + 4)) {
                0x6163544cL -> throw RejectedImage() // acTL
                0x49444154L, 0x49454e44L -> return // IDAT / IEND
            }
            val next = offset.toLong() + 12 + chunkLength
            if (next > photo.length) throw RejectedImage()
            offset = next.toInt()
        }
        throw RejectedImage()
    }

    private fun unsignedInt(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 255) shl 24) or
            ((bytes[offset + 1].toLong() and 255) shl 16) or
            ((bytes[offset + 2].toLong() and 255) shl 8) or
            (bytes[offset + 3].toLong() and 255)

    private class EncodedImage(val bytes: ByteArray, val length: Int)
    private class RejectedImage : IOException()
}
