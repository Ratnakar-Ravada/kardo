package app.kardo.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CardFrameGeometryTest {
    @Test
    fun bothCardOrientationsFitPortraitAndLandscapeWindows() {
        val windows = listOf(380 to 600, 800 to 240, 320 to 320, 120 to 72)
        windows.forEach { (width, height) ->
            CardFrameOrientation.entries.forEach { orientation ->
                val frame = CardFrameGeometry.bounds(width, height, orientation)
                assertTrue(frame.width > 0f && frame.height > 0f)
                assertTrue(frame.left >= 0f && frame.top >= 0f)
                assertTrue(frame.right <= width && frame.bottom <= height)
                assertEquals(width / 2f, (frame.left + frame.right) / 2f, .001f)
                assertEquals(height / 2f, (frame.top + frame.bottom) / 2f, .001f)
                assertEquals(orientation.ratio, frame.width / frame.height, .001f)
            }
        }
    }

    @Test
    fun portraitChoiceContainsTheWholeTallCardInsteadOfUsingAWideCrop() {
        val landscape = CardFrameGeometry.bounds(380, 600, CardFrameOrientation.LANDSCAPE)
        val portrait = CardFrameGeometry.bounds(380, 600, CardFrameOrientation.PORTRAIT)

        assertTrue(landscape.width > landscape.height)
        assertTrue(portrait.height > portrait.width)
        assertTrue(portrait.height > landscape.height)
        assertEquals(1.586f, portrait.height / portrait.width, .001f)
    }

    @Test
    fun normalizedCropMapsAllFourVisibleEdgesBackToTheSameFrame() {
        CardFrameOrientation.entries.forEach { orientation ->
            val frame = CardFrameGeometry.bounds(393, 521, orientation)
            val crop = frame.normalized(393, 521)
            assertEquals(frame.left, crop.left * 393, .001f)
            assertEquals(frame.top, crop.top * 521, .001f)
            assertEquals(frame.right, crop.right * 393, .001f)
            assertEquals(frame.bottom, crop.bottom * 521, .001f)
            assertTrue(crop.left > 0f && crop.top > 0f && crop.right < 1f && crop.bottom < 1f)
        }
    }

    @Test
    fun tinyWindowsStillHaveFiniteBoundedFramesForBothChoices() {
        listOf(1 to 1, 1 to 500, 500 to 1, 2 to 3).forEach { (width, height) ->
            CardFrameOrientation.entries.forEach { orientation ->
                val crop = CardFrameGeometry.bounds(width, height, orientation).normalized(width, height)
                assertTrue(listOf(crop.left, crop.top, crop.right, crop.bottom).all { it.isFinite() && it in 0f..1f })
                assertTrue(crop.right > crop.left && crop.bottom > crop.top)
            }
        }
    }

    @Test
    fun unmeasuredWindowsDoNotProduceInvalidCropCoordinates() {
        listOf(0 to 400, 400 to 0, -1 to 10).forEach { (width, height) ->
            val frame = CardFrameGeometry.bounds(width, height, CardFrameOrientation.PORTRAIT)
            assertEquals(CardFrameBounds.EMPTY, frame)
            assertEquals(CardFrameBounds.EMPTY, frame.normalized(width, height))
        }
        assertEquals(CardFrameOrientation.LANDSCAPE, CardFrameOrientation.LANDSCAPE.toggled().toggled())
    }
}
