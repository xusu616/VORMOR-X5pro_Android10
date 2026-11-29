package xusu616.vormor.scantranslate.camera

import org.junit.Assert.assertEquals
import org.junit.Test

class ScanCanvasTest {
    @Test fun shiftedFrameKeepsTextBeyondTheLargestCoveredRectangle() {
        val width = 680
        val height = 388
        val pixels = ByteArray(width * height) { 255.toByte() }
        val coverage = ByteArray(pixels.size)
        for (y in 0 until 288) for (x in 0 until 480) coverage[y * width + x] = 1
        for (y in 100 until height) for (x in 200 until width) coverage[y * width + x] = 1
        // A letter in the second frame's rightmost area: the old maximum-area
        // covered rectangle (0,0,480,288) discarded this entire letter.
        for (y in 180 until 230) for (x in 590 until 620) pixels[y * width + x] = 0
        val image = ScanCanvas.render(width, height, pixels, coverage)
        assertEquals(width, image.width)
        assertEquals(height, image.height)
        assertEquals(0, image.pixels[200 * width + 600].toInt())
    }

    @Test fun unknownWarpBordersBecomeBlankWithoutChangingObservedBlackInk() {
        val image = ScanCanvas.render(3, 2, byteArrayOf(0, 10, 20, 30, 40, 50), byteArrayOf(1, 0, 1, 0, 1, 0))
        assertEquals(listOf(0, 255, 20, 255, 40, 255), image.pixels.map { it.toInt() and 255 })
    }
}
