package xusu616.vormor.scantranslate.camera

import org.junit.Assert.*
import org.junit.Test

class ScanSegmentsTest {
    @Test fun disconnectedViewsStayInCaptureOrderWithWhitePadding() {
        val segments = ScanSegments(100)
        segments.add(GrayImage(2, 1, byteArrayOf(1, 2)))
        val result = segments.render(GrayImage(1, 2, byteArrayOf(3, 4)))!!
        assertEquals(2, result.width)
        assertEquals(19, result.height)
        assertEquals(2, result.segments)
        assertArrayEquals(byteArrayOf(1, 2), result.pixels.copyOfRange(0, 2))
        assertTrue(result.pixels.copyOfRange(2, 34).all { it == 255.toByte() })
        assertArrayEquals(byteArrayOf(3, -1, 4, -1), result.pixels.copyOfRange(34, 38))
        // The optional active snapshot is rendered but remains externally owned.
        assertEquals(1, segments.count)
    }

    @Test fun aSingleConnectedImageHasNoExtraGap() {
        val input = GrayImage(2, 2, byteArrayOf(1, 2, 3, 4))
        val segments = ScanSegments(4)
        segments.add(input)
        val result = segments.render()!!
        assertEquals(1, result.segments)
        assertEquals(2, result.height)
        assertArrayEquals(input.pixels, result.pixels)
    }

    @Test fun exactBudgetIncludesSeparatorPixels() {
        val segments = ScanSegments(40)
        segments.add(GrayImage(2, 2, byteArrayOf(1, 1, 1, 1)))
        segments.checkCapacity(2, 2)
        segments.add(GrayImage(2, 2, byteArrayOf(2, 2, 2, 2)))
        assertEquals(40, segments.render()!!.pixels.size)
    }

    @Test fun failedAdditionDoesNotChangeStoredSegmentsOrDimensions() {
        val segments = ScanSegments(39)
        segments.add(GrayImage(2, 2, byteArrayOf(1, 1, 1, 1)))
        assertThrows(ScanCapacityException::class.java) {
            segments.add(GrayImage(2, 2, byteArrayOf(2, 2, 2, 2)))
        }
        assertEquals(1, segments.count)
        assertEquals(4, segments.render()!!.pixels.size)
    }

    @Test fun laterWiderSegmentMustAccountForPaddingEveryEarlierRow() {
        val segments = ScanSegments(100)
        segments.add(GrayImage(1, 2, byteArrayOf(1, 2)))
        // 6 * (2 + 16 + 1) = 114, despite the individual images totaling 8 pixels.
        assertThrows(ScanCapacityException::class.java) { segments.checkCapacity(6, 1) }
    }

    @Test fun intSizedImageLimitIsCheckedBeforeMultiplication() {
        val segments = ScanSegments(Long.MAX_VALUE)
        assertThrows(ScanCapacityException::class.java) { segments.checkCapacity(Int.MAX_VALUE, 2) }
        assertThrows(ScanCapacityException::class.java) { segments.checkCapacity(2, Int.MAX_VALUE) }
        assertThrows(ScanCapacityException::class.java) {
            segments.checkCapacity(Int.MAX_VALUE, Int.MAX_VALUE)
        }
        // A one-dimensional maximum can be checked without allocating the image.
        segments.checkCapacity(Int.MAX_VALUE, 1)
    }

    @Test fun accumulatedHeightAndGapsCannotOverflowAnInt() {
        val segments = ScanSegments(Long.MAX_VALUE)
        segments.add(GrayImage(1, 1, byteArrayOf(1)))
        assertThrows(ScanCapacityException::class.java) { segments.checkCapacity(1, Int.MAX_VALUE) }
        assertEquals(1, segments.render()!!.pixels.size)
    }

    @Test fun malformedDimensionsAndImagesAreRejectedAtTheBoundary() {
        val segments = ScanSegments(100)
        for ((width, height) in listOf(0 to 2, 2 to 0, -1 to 2, 2 to -1)) {
            assertThrows(IllegalArgumentException::class.java) { segments.checkCapacity(width, height) }
        }
        for (image in listOf(GrayImage(0, 1, byteArrayOf()),
            GrayImage(2, 2, byteArrayOf(1)), GrayImage(1, 1, byteArrayOf(1), segments = 2))) {
            assertThrows(IllegalArgumentException::class.java) { segments.add(image) }
            assertThrows(IllegalArgumentException::class.java) { segments.render(image) }
        }
        assertEquals(0, segments.count)
        assertNull(segments.render())
    }

    @Test fun clearResetsCapacityAndMaximumWidth() {
        val segments = ScanSegments(40)
        segments.add(GrayImage(4, 2, ByteArray(8)))
        assertEquals(4, segments.maximumWidth(0))
        segments.clear()
        assertEquals(0, segments.count)
        assertEquals(0, segments.maximumWidth(0))
        assertNull(segments.render())
        segments.add(GrayImage(1, 1, byteArrayOf(1)))
        val result = segments.render()!!
        assertEquals(1, result.width)
        assertEquals(1, result.height)
        assertEquals(1, result.segments)
    }
}
