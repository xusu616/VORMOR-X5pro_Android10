package xusu616.vormor.scantranslate.camera

import java.util.Random
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanStitcherTest {
    private val frameWidth = 120
    private val frameHeight = 48
    private val sceneWidth = 700
    private val sceneHeight = 70
    private val scene = ByteArray(sceneWidth * sceneHeight).also { pixels ->
        val random = Random(4719)
        for (index in pixels.indices) pixels[index] = (40 + random.nextInt(150)).toByte()
    }

    private fun frame(x: Int, y: Int = 8, brightness: Int = 0): ByteArray = ByteArray(frameWidth * frameHeight).also { pixels ->
        for (row in 0 until frameHeight) for (column in 0 until frameWidth) {
            pixels[row * frameWidth + column] = ((scene[(row + y) * sceneWidth + column + x].toInt() and 255) + brightness).toByte()
        }
    }

    @Test fun stitchesRightWithoutInsertingBlankColumns() {
        val stitcher = ScanStitcher(frameWidth, frameHeight)
        assertTrue(stitcher.offer(frame(20)).accepted)
        assertTrue(stitcher.offer(frame(44)).accepted)
        assertTrue(stitcher.offer(frame(71)).accepted)
        val image = stitcher.finish()!!
        assertEquals(171, image.width)
        assertEquals(frameHeight, image.height)
        for (y in 0 until image.height) for (x in 0 until image.width) {
            assertEquals(scene[(y + 8) * sceneWidth + x + 20], image.pixels[y * image.width + x])
        }
    }

    @Test fun stitchesLeftAndKeepsNaturalReadingOrder() {
        val stitcher = ScanStitcher(frameWidth, frameHeight)
        stitcher.offer(frame(110))
        assertTrue(stitcher.offer(frame(85)).accepted)
        assertTrue(stitcher.offer(frame(61)).accepted)
        val image = stitcher.finish()!!
        assertEquals(169, image.width)
        for (y in 0 until image.height) for (x in 0 until image.width) {
            assertEquals(scene[(y + 8) * sceneWidth + x + 61], image.pixels[y * image.width + x])
        }
    }

    @Test fun gradientMatchingToleratesAnAdditiveBrightnessChange() {
        val stitcher = ScanStitcher(frameWidth, frameHeight)
        stitcher.offer(frame(10))
        assertTrue(stitcher.offer(frame(38, brightness = 25)).accepted)
        assertEquals(148, stitcher.snapshot()!!.width)
    }

    @Test fun cropsToTheSharedVerticalBandWithoutInventedPixels() {
        val stitcher = ScanStitcher(frameWidth, frameHeight)
        stitcher.offer(frame(30, 8))
        assertTrue(stitcher.offer(frame(57, 10)).accepted)
        val image = stitcher.finish()!!
        assertEquals(147, image.width)
        assertEquals(46, image.height)
        for (y in 0 until image.height) for (x in 0 until image.width) {
            assertEquals(scene[(y + 10) * sceneWidth + x + 30], image.pixels[y * image.width + x])
        }
    }

    @Test fun rejectsBlankAndUnrelatedFramesWithoutMovingTheReference() {
        val stitcher = ScanStitcher(frameWidth, frameHeight)
        stitcher.offer(frame(20))
        val original = stitcher.snapshot()!!
        assertFalse(stitcher.offer(ByteArray(frameWidth * frameHeight) { 127 }).accepted)
        assertFalse(stitcher.offer(frame(400)).accepted)
        assertArrayEquals(original.pixels, stitcher.snapshot()!!.pixels)
        assertTrue(stitcher.offer(frame(45)).accepted)
        assertEquals(145, stitcher.snapshot()!!.width)
    }

    @Test fun stationaryFramesDoNotAccumulateDriftOrCountAsNewFrames() {
        val stitcher = ScanStitcher(frameWidth, frameHeight)
        stitcher.offer(frame(20))
        repeat(8) { assertFalse(stitcher.offer(frame(20, brightness = it)).accepted) }
        val result = stitcher.offer(frame(44))
        assertTrue(result.accepted)
        assertEquals(2, result.frames)
        assertEquals(144, result.width)
    }

    @Test fun rejectsDirectionReversalAndCanContinueForward() {
        val stitcher = ScanStitcher(frameWidth, frameHeight)
        stitcher.offer(frame(50))
        stitcher.offer(frame(75))
        val prior = stitcher.snapshot()!!
        assertFalse(stitcher.offer(frame(57)).accepted)
        assertArrayEquals(prior.pixels, stitcher.snapshot()!!.pixels)
        assertTrue(stitcher.offer(frame(94)).accepted)
        assertEquals(164, stitcher.snapshot()!!.width)
    }

    @Test fun maximumWidthRejectsExtensionAndPreservesTheCompletedStrip() {
        val stitcher = ScanStitcher(frameWidth, frameHeight, 150)
        stitcher.offer(frame(20))
        assertTrue(stitcher.offer(frame(44)).accepted)
        val prior = stitcher.snapshot()!!
        val result = stitcher.offer(frame(68))
        assertFalse(result.accepted)
        assertTrue(result.message.contains("上限"))
        assertEquals(144, result.width)
        assertArrayEquals(prior.pixels, stitcher.finish()!!.pixels)
    }

    @Test fun cumulativeNegativeDriftKeepsOnlyRealSharedRows() {
        val stitcher = ScanStitcher(frameWidth, frameHeight)
        stitcher.offer(frame(140, 12))
        assertTrue(stitcher.offer(frame(117, 10)).accepted)
        assertTrue(stitcher.offer(frame(96, 8)).accepted)
        val image = stitcher.finish()!!
        assertEquals(164, image.width)
        assertEquals(44, image.height)
        for (y in 0 until image.height) for (x in 0 until image.width) {
            assertEquals(scene[(y + 12) * sceneWidth + x + 96], image.pixels[y * image.width + x])
        }
    }

    @Test fun repetitiveStripesAreAmbiguousAndCannotAdvanceTheStrip() {
        fun stripes(offset: Int) = ByteArray(frameWidth * frameHeight) { index ->
            if ((index % frameWidth + offset) % 12 < 6) 40 else 200.toByte()
        }
        val stitcher = ScanStitcher(frameWidth, frameHeight)
        stitcher.offer(stripes(0))
        assertFalse(stitcher.offer(stripes(3)).accepted)
        assertEquals(frameWidth, stitcher.snapshot()!!.width)
    }

    @Test fun fullSizePrintedTextMatchesAtSubPyramidPixelOffsets() {
        val width = 480
        val height = 288
        val pixels = fixture("line-gray.gz", 1500, height)
        fun textFrame(offset: Int) = ByteArray(width * height) { index ->
            pixels[index / width * 1500 + offset + index % width]
        }
        val stitcher = ScanStitcher(width, height)
        stitcher.offer(textFrame(0))
        for (offset in listOf(13, 29, 48, 69)) assertTrue("Offset $offset", stitcher.offer(textFrame(offset)).accepted)
        val image = stitcher.finish()!!
        assertEquals(549, image.width)
        assertEquals(height, image.height)
        for (y in 0 until height) for (x in 0 until image.width) {
            assertEquals(pixels[y * 1500 + x], image.pixels[y * image.width + x])
        }
    }

    @Test fun fullSizeShortWordDoesNotInventAHorizontalMatchInBlankPaper() {
        val width = 480
        val height = 288
        val pixels = fixture("word-gray.gz", 700, height)
        fun textFrame(offset: Int) = ByteArray(width * height) { index ->
            pixels[index / width * 700 + offset + index % width]
        }
        val stitcher = ScanStitcher(width, height)
        stitcher.offer(textFrame(0))
        val initial = stitcher.snapshot()!!
        assertFalse(stitcher.offer(textFrame(12)).accepted)
        assertFalse(stitcher.offer(textFrame(24)).accepted)
        assertArrayEquals(initial.pixels, stitcher.finish()!!.pixels)
    }

    @Test fun blankStartupFramesDoNotBecomeThePermanentReference() {
        val stitcher = ScanStitcher(frameWidth, frameHeight)
        assertFalse(stitcher.offer(ByteArray(frameWidth * frameHeight) { 15 }).accepted)
        assertEquals(0, stitcher.offer(ByteArray(frameWidth * frameHeight) { 230.toByte() }).frames)
        assertTrue(stitcher.offer(frame(20)).accepted)
        assertTrue(stitcher.offer(frame(44)).accepted)
        assertEquals(144, stitcher.finish()!!.width)
    }

    private fun fixture(name: String, width: Int, height: Int): ByteArray {
        val resource = checkNotNull(javaClass.getResourceAsStream("/stitch/$name"))
        val bytes = GZIPInputStream(resource).use { it.readBytes() }
        check(bytes.size == width * height)
        return bytes
    }
}
