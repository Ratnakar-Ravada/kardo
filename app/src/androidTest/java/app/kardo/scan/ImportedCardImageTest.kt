package app.kardo.scan

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import java.util.zip.CRC32
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Only generated coloured shapes/bytes are written to test files; no card photos are used. */
@RunWith(AndroidJUnit4::class)
class ImportedCardImageTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var directory: File
    private lateinit var provider: PhotoProvider
    private lateinit var resolver: ContentResolver
    private val uri = Uri.parse("content://app.kardo.synthetic-photo/image")

    @Before
    fun setUp() {
        directory = File(context.cacheDir, "imported-image-test-${UUID.randomUUID()}")
        check(directory.mkdirs())
        provider = PhotoProvider().apply {
            attachInfo(context, ProviderInfo().apply { authority = uri.authority; exported = false })
        }
        // An in-process provider exercises real descriptors without a manifest/storage grant.
        resolver = ContentResolver.wrap(provider)
    }

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    @Test
    fun decodesStillJpegPngAndWebpWithoutHardwareBitmapOrUpscaling() {
        listOf(Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.PNG, Bitmap.CompressFormat.WEBP_LOSSLESS).forEach { format ->
            provider.file = createPhoto(320, 160, format)
            // Provider labels are untrusted: validate the decoder's actual image header.
            provider.type = "application/octet-stream"
            val decoded = ImportedCardImage.decode(resolver, uri) { false }
            assertNotNull("$format should decode", decoded)
            decoded!!
            try {
                assertEquals(320, decoded.width)
                assertEquals(160, decoded.height)
                assertFalse(decoded.config == Bitmap.Config.HARDWARE)
                assertRed(decoded.getPixel(80, 40))
            } finally { decoded.recycle() }
        }
    }

    @Test
    fun largeLandscapeAndPortraitPhotosAreDownsampledBeforePixelAllocation() {
        listOf(3_072 to 1_536, 1_536 to 3_072).forEach { (width, height) ->
            provider.file = createPhoto(width, height)
            val decoded = ImportedCardImage.decode(resolver, uri) { false }
            assertNotNull(decoded)
            decoded!!
            try {
                assertEquals(ImportedCardImage.MAX_DECODE_DIMENSION, maxOf(decoded.width, decoded.height))
                assertEquals(1_024, minOf(decoded.width, decoded.height))
                assertTrue(decoded.allocationByteCount <= 2_048 * 2_048 * 4)
            } finally { decoded.recycle() }
        }
    }

    @Test
    fun appliesEveryExifRotationAndMirrorExactlyOnce() {
        // Expected corner indices after displaying each EXIF orientation: red, green, yellow, blue.
        val layouts = listOf(
            intArrayOf(0, 1, 2, 3), intArrayOf(1, 0, 3, 2),
            intArrayOf(3, 2, 1, 0), intArrayOf(2, 3, 0, 1),
            intArrayOf(0, 2, 1, 3), intArrayOf(2, 0, 3, 1),
            intArrayOf(3, 1, 2, 0), intArrayOf(1, 3, 0, 2)
        )
        val colors = intArrayOf(Color.RED, Color.GREEN, Color.YELLOW, Color.BLUE)
        for (orientation in 1..8) {
            provider.file = createPhoto(320, 160)
            ExifInterface(provider.file.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                saveAttributes()
            }
            val decoded = ImportedCardImage.decode(resolver, uri) { false }
            assertNotNull("EXIF orientation $orientation", decoded)
            decoded!!
            try {
                assertEquals(if (orientation >= 5) 160 else 320, decoded.width)
                assertEquals(if (orientation >= 5) 320 else 160, decoded.height)
                val corners = intArrayOf(
                    decoded.getPixel(decoded.width / 4, decoded.height / 4),
                    decoded.getPixel(decoded.width * 3 / 4, decoded.height / 4),
                    decoded.getPixel(decoded.width / 4, decoded.height * 3 / 4),
                    decoded.getPixel(decoded.width * 3 / 4, decoded.height * 3 / 4)
                )
                corners.forEachIndexed { corner, actual ->
                    val expected = colors[layouts[orientation - 1][corner]]
                    assertTrue("EXIF $orientation corner $corner", colorClose(expected, actual))
                }
            } finally { decoded.recycle() }
        }
    }

    @Test
    fun rejectsEmptyCorruptNonImageAndTruncatedInputsEvenWithImageMimeType() {
        val png = createPhoto(64, 32, Bitmap.CompressFormat.PNG).readBytes()
        val examples = listOf(byteArrayOf(), "not a photo".toByteArray(), png.copyOf(30))
        examples.forEachIndexed { index, bytes ->
            provider.file = File(directory, "corrupt-$index").apply { writeBytes(bytes) }
            provider.type = "image/jpeg"
            assertNull(ImportedCardImage.decode(resolver, uri) { false })
        }
    }

    @Test
    fun rejectsAnimatedImagesRatherThanSilentlyRecognizingOneFrame() {
        // A generated two-frame 1x1 GIF. GIF is outside the supported still-photo formats.
        provider.file = File(directory, "animated.gif").apply {
            writeBytes(android.util.Base64.decode(
                "R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAEALAAAAAABAAEAAAICRAEAIfkEAQAAAQAsAAAAAAEAAQAAAgJEAQA7",
                android.util.Base64.DEFAULT
            ))
        }
        provider.type = "image/gif"
        assertNull(ImportedCardImage.decode(resolver, uri) { false })
    }

    @Test
    fun rejectsPngAnimationEvenWhenPlatformWouldDecodeOnlyItsDefaultFrame() {
        val png = createPhoto(64, 32, Bitmap.CompressFormat.PNG).readBytes()
        val animationControl = pngChunk("acTL", byteArrayOf(0, 0, 0, 1, 0, 0, 0, 0))
        val frameControl = ByteArrayOutputStream().apply {
            DataOutputStream(this).apply {
                writeInt(0); writeInt(64); writeInt(32); writeInt(0); writeInt(0)
                writeShort(1); writeShort(10); writeByte(0); writeByte(0)
            }
        }.toByteArray()
        provider.file = File(directory, "animated.png").apply {
            outputStream().use {
                it.write(png, 0, 33) // Signature and IHDR.
                it.write(animationControl)
                it.write(pngChunk("fcTL", frameControl))
                it.write(png, 33, png.size - 33)
            }
        }
        assertNull(ImportedCardImage.decode(resolver, uri) { false })
    }

    @Test
    fun rejectsOversizedSourceDimensionsWithoutAllocatingFullResolutionPixels() {
        val bytes = createPhoto(64, 32, Bitmap.CompressFormat.PNG).readBytes()
        // Keep a valid IHDR checksum while replacing its advertised width with 100,000.
        bytes[16] = 0; bytes[17] = 1; bytes[18] = 0x86.toByte(); bytes[19] = 0xa0.toByte()
        val crc = CRC32().apply { update(bytes, 12, 17) }.value
        for (index in 0..3) bytes[29 + index] = (crc ushr (24 - index * 8)).toByte()
        provider.file = File(directory, "oversized-dimensions.png").apply { writeBytes(bytes) }
        assertNull(ImportedCardImage.decode(resolver, uri) { false })
    }

    @Test
    fun boundsUnknownLengthProviderStreamsAndAcceptsTheExactByteLimit() {
        provider.declaredLength = AssetFileDescriptor.UNKNOWN_LENGTH
        provider.file = createPhoto(64, 32)
        RandomAccessFile(provider.file, "rw").use { it.setLength(ImportedCardImage.MAX_ENCODED_BYTES.toLong()) }
        val decoded = ImportedCardImage.decode(resolver, uri) { false }
        assertNotNull("Valid JPEG with trailing padding at the limit", decoded)
        decoded?.recycle()
        RandomAccessFile(provider.file, "rw").use { it.setLength(ImportedCardImage.MAX_ENCODED_BYTES.toLong() + 1) }
        assertNull(ImportedCardImage.decode(resolver, uri) { false })
    }

    @Test
    fun cancellationBeforeOpeningAndDuringReadingDoesNotReturnAnImage() {
        provider.file = createPhoto(64, 32)
        assertNull(ImportedCardImage.decode(resolver, uri) { true })
        assertEquals(0, provider.opens)

        RandomAccessFile(provider.file, "rw").use { it.setLength(512 * 1024L) }
        var checks = 0
        assertNull(ImportedCardImage.decode(resolver, uri) { ++checks >= 5 })
        assertEquals(1, provider.opens)
        assertTrue(checks >= 5)
    }

    @Test
    fun rejectsFileAndNetworkUrisWithoutOpeningTheProvider() {
        assertNull(ImportedCardImage.decode(resolver, Uri.parse("file:///secret.jpg")) { false })
        assertNull(ImportedCardImage.decode(resolver, Uri.parse("https://example.com/photo.jpg")) { false })
        assertEquals(0, provider.opens)
    }

    private fun createPhoto(width: Int, height: Int, format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG): File {
        val photo = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val file = File(directory, "photo-${UUID.randomUUID()}")
        try {
            val canvas = Canvas(photo)
            val paint = Paint()
            intArrayOf(Color.RED, Color.GREEN, Color.YELLOW, Color.BLUE).forEachIndexed { index, color ->
                paint.color = color
                val x = (index % 2) * width / 2f
                val y = (index / 2) * height / 2f
                canvas.drawRect(x, y, x + width / 2f, y + height / 2f, paint)
            }
            file.outputStream().use { assertTrue(photo.compress(format, 95, it)) }
        } finally { photo.recycle() }
        return file
    }

    private fun assertRed(color: Int) = assertTrue(colorClose(Color.RED, color))

    private fun pngChunk(type: String, data: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        DataOutputStream(this).apply {
            writeInt(data.size)
            val name = type.toByteArray(Charsets.US_ASCII)
            write(name); write(data)
            writeInt(CRC32().apply { update(name); update(data) }.value.toInt())
        }
    }.toByteArray()

    private fun colorClose(expected: Int, actual: Int): Boolean =
        kotlin.math.abs(Color.red(expected) - Color.red(actual)) < 24 &&
            kotlin.math.abs(Color.green(expected) - Color.green(actual)) < 24 &&
            kotlin.math.abs(Color.blue(expected) - Color.blue(actual)) < 24

    private class PhotoProvider : ContentProvider() {
        lateinit var file: File
        var type = "image/jpeg"
        var declaredLength: Long? = null
        var opens = 0
        override fun onCreate() = true
        override fun getType(uri: Uri): String = type
        override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
            check(mode == "r")
            opens++
            return AssetFileDescriptor(
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY),
                0,
                declaredLength ?: file.length()
            )
        }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }
}
