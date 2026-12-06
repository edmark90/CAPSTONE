package com.example.smartplantcare

import com.example.smartplantcare.ML.ImageProcessor
import org.junit.Assert.*
import org.junit.Test

class LargeImageSizingTest {
    @Test
    fun phonePhotosAndExtremeAspectRatiosHaveABoundedAllocation() {
        for ((w, h) in listOf(6000 to 5000, 12000 to 9000, 9000 to 12000, Int.MAX_VALUE to 1)) {
            val size = ImageProcessor.decodedDimensions(w, h)
            assertTrue(size[0] in 1..1600)
            assertTrue(size[1] in 1..1600)
            assertTrue(size[0].toLong() * size[1] * 4 <= 1600L * 1600 * 4)
        }
        assertArrayEquals(intArrayOf(1600, 1200), ImageProcessor.decodedDimensions(12000, 9000))
        assertArrayEquals(intArrayOf(1200, 1600), ImageProcessor.decodedDimensions(9000, 12000))
    }

    @Test
    fun existingModelFixturesKeepTheirOriginalPixelsAndDimensions() {
        assertArrayEquals(intArrayOf(320, 240), ImageProcessor.decodedDimensions(320, 240))
        assertArrayEquals(intArrayOf(224, 224), ImageProcessor.decodedDimensions(224, 224))
    }

    @Test
    fun invalidHeadersAreRejectedBeforeAllocatingABitmap() {
        for ((w, h) in listOf(0 to 1, 1 to 0, -1 to 20)) {
            try {
                ImageProcessor.decodedDimensions(w, h)
                fail("Invalid dimensions must be rejected")
            } catch (_: IllegalArgumentException) { }
        }
    }

    @Test
    fun thumbnailGeometryMatchesTheReadOnlyNotebook() {
        // Reference sizes measured with Pillow Image.thumbnail((1600,1600), BILINEAR).
        for ((input, expected) in listOf(
            (6000 to 4000) to intArrayOf(1600, 1067),
            (4001 to 3000) to intArrayOf(1600, 1200),
            (12001 to 9000) to intArrayOf(1600, 1200),
            (1601 to 1200) to intArrayOf(1600, 1199),
            (3001 to 4000) to intArrayOf(1200, 1600)
        )) assertArrayEquals(expected, ImageProcessor.decodedDimensions(input.first, input.second))
    }
}
