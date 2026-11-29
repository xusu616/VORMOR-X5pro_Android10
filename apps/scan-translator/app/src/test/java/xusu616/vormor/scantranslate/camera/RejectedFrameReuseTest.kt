package xusu616.vormor.scantranslate.camera

import org.junit.Assert.*
import org.junit.Test

class RejectedFrameReuseTest {
    @Test fun disconnectedFrameIsReusedWithoutAnotherOfferOrTracker() {
        val first = image(1)
        val rejected = image(2)
        val tail = image(3)
        val joined = GrayImage(4, 2, byteArrayOf(2, 2, 3, 3, 2, 2, 3, 3))
        val tracker = ReusableFake(listOf(Step(FrameAlignment.MATCHED, first),
            Step(FrameAlignment.UNMATCHED), Step(FrameAlignment.MATCHED, joined)))
        var factoryCalls = 0
        val scanner = SegmentedScanStitcher(2, 2) { factoryCalls++; tracker }

        scanner.offer(first.pixels)
        val resumed = scanner.offer(rejected.pixels)
        assertEquals(FrameAlignment.UNMATCHED, resumed.alignment)
        assertTrue(resumed.accepted)
        assertEquals(2, resumed.frames)
        assertEquals(2, scanner.segmentCount)
        assertEquals(0, tracker.finishCalls)
        assertEquals(0, tracker.closeCalls)
        scanner.offer(tail.pixels)
        assertEquals(1, factoryCalls)
        assertEquals(3, scanner.extractCount)
        assertEquals(1, scanner.reusedRejectedCount)
        assertEquals(3, tracker.inputs.size)
        assertArrayEquals(rejected.pixels, tracker.inputs[1])

        val result = scanner.finish()!!
        assertEquals(2, result.segments)
        assertEquals(4, result.width)
        assertArrayEquals(byteArrayOf(1, 1, -1, -1), row(result, 0))
        assertArrayEquals(byteArrayOf(2, 2, 3, 3), row(result, 18))
        assertEquals(1, tracker.closeCalls)
        assertEquals(3, scanner.extractCount)
        assertEquals(1, scanner.reusedRejectedCount)
        scanner.close()
        assertEquals(3, scanner.extractCount)
    }

    @Test fun lowFeatureRejectedFrameRemainsAnIndependentObservation() {
        val first = image(1)
        val weak = image(2)
        val tail = image(3)
        val old = ReusableFake(listOf(Step(FrameAlignment.MATCHED, first), Step(FrameAlignment.UNMATCHED)),
            restartAlignment = FrameAlignment.UNMATCHED)
        val fresh = ReusableFake(listOf(Step(FrameAlignment.MATCHED, tail)))
        var factoryCalls = 0
        val scanner = SegmentedScanStitcher(2, 2) {
            when (factoryCalls++) { 0 -> old; 1 -> fresh; else -> error("Unexpected tracker") }
        }
        scanner.offer(first.pixels)
        scanner.offer(weak.pixels)
        weak.pixels.fill(9)
        assertEquals(1, old.closeCalls)
        assertEquals(2, scanner.segmentCount)
        assertEquals(2, scanner.extractCount)
        scanner.offer(tail.pixels)
        val result = scanner.finish()!!
        assertEquals(3, result.segments)
        assertArrayEquals(byteArrayOf(2, 2), row(result, 18))
        assertArrayEquals(byteArrayOf(3, 3), row(result, 36))
        assertEquals(3, scanner.extractCount)
        assertEquals(1, scanner.reusedRejectedCount)
        assertEquals(2, factoryCalls)
        assertEquals(0, old.finishCalls)
    }

    @Test fun capacityFailureClosesTheReusedTrackerAndCannotReturnAPrefix() {
        val tracker = ReusableFake(listOf(Step(FrameAlignment.MATCHED, image(1)), Step(FrameAlignment.UNMATCHED)))
        var factoryCalls = 0
        val scanner = SegmentedScanStitcher(2, 2, 39) { factoryCalls++; tracker }
        scanner.offer(image(1).pixels)
        assertThrows(ScanCapacityException::class.java) { scanner.offer(image(2).pixels) }
        assertEquals(1, factoryCalls)
        assertEquals(1, tracker.closeCalls)
        assertEquals(0, tracker.finishCalls)
        assertEquals(2, scanner.extractCount)
        assertEquals(1, scanner.reusedRejectedCount)
        assertThrows(ScanCapacityException::class.java) { scanner.snapshot() }
        assertThrows(ScanCapacityException::class.java) { scanner.finish() }
        assertThrows(ScanCapacityException::class.java) { scanner.offer(image(3).pixels) }
        scanner.close()
        assertEquals(1, tracker.closeCalls)
    }

    @Test fun lowFeatureReuseAlsoHonorsTheTotalCapacity() {
        val tracker = ReusableFake(listOf(Step(FrameAlignment.MATCHED, image(1)), Step(FrameAlignment.UNMATCHED)),
            restartAlignment = FrameAlignment.UNMATCHED)
        val scanner = SegmentedScanStitcher(2, 2, 39) { tracker }
        scanner.offer(image(1).pixels)
        assertThrows(ScanCapacityException::class.java) { scanner.offer(image(2).pixels) }
        assertEquals(1, tracker.closeCalls)
        assertThrows(ScanCapacityException::class.java) { scanner.finish() }
        scanner.close()
    }

    @Test fun restartFailureIsReportedWithoutFallingBackToAnotherExtraction() {
        val tracker = ReusableFake(listOf(Step(FrameAlignment.MATCHED, image(1)), Step(FrameAlignment.UNMATCHED)),
            failRestart = true)
        var factoryCalls = 0
        val scanner = SegmentedScanStitcher(2, 2) { factoryCalls++; tracker }
        scanner.offer(image(1).pixels)
        assertThrows(IllegalStateException::class.java) { scanner.offer(image(2).pixels) }
        assertEquals(1, factoryCalls)
        assertEquals(2, scanner.extractCount)
        assertEquals(0, scanner.reusedRejectedCount)
        assertEquals(1, tracker.closeCalls)
        assertEquals(0, tracker.finishCalls)
        scanner.close()
    }

    @Test fun restartedCanvasMustUseLocalInputDimensions() {
        val tracker = ReusableFake(listOf(Step(FrameAlignment.MATCHED, image(1)), Step(FrameAlignment.UNMATCHED)),
            restartCanvas = GrayImage(3, 2, ByteArray(6)))
        val scanner = SegmentedScanStitcher(2, 2) { tracker }
        scanner.offer(image(1).pixels)
        assertThrows(IllegalStateException::class.java) { scanner.offer(image(2).pixels) }
        assertEquals(1, tracker.closeCalls)
        scanner.close()
    }

    @Test fun anUnregisteredRestartCannotSilentlyOmitItsObservation() {
        val tracker = ReusableFake(listOf(Step(FrameAlignment.MATCHED, image(1)), Step(FrameAlignment.UNMATCHED)),
            restartAlignment = FrameAlignment.UNMATCHED, omitUnregistered = true)
        val scanner = SegmentedScanStitcher(2, 2) { tracker }
        scanner.offer(image(1).pixels)
        assertThrows(IllegalStateException::class.java) { scanner.offer(image(2).pixels) }
        assertEquals(1, tracker.closeCalls)
        scanner.close()
    }

    private data class Step(val alignment: FrameAlignment, val image: GrayImage? = null)

    /** Scripted native capability, independent of OpenCV/JNI and the user's device. */
    private class ReusableFake(
        private val steps: List<Step>,
        private val restartAlignment: FrameAlignment = FrameAlignment.MATCHED,
        private val restartCanvas: GrayImage? = null,
        private val omitUnregistered: Boolean = false,
        private val failRestart: Boolean = false
    ) : RejectedFrameTracker {
        private var current: GrayImage? = null
        private var pending: ByteArray? = null
        val inputs = mutableListOf<ByteArray>()
        var finishCalls = 0
        var closeCalls = 0
        override var extractCount = 0
            private set
        override var reusedRejectedCount = 0
            private set
        override val canvasWidth: Int get() = current?.width ?: 0
        override val canvasHeight: Int get() = current?.height ?: 0

        override fun offer(gray: ByteArray): Progress {
            check(closeCalls == 0)
            check(pending == null) { "The wrapper failed to consume its rejected frame" }
            val step = steps[inputs.size]
            inputs.add(gray.copyOf())
            extractCount++
            if (step.image != null) current = step.image
            if (step.alignment == FrameAlignment.UNMATCHED) pending = gray.copyOf()
            return Progress(step.alignment == FrameAlignment.MATCHED, inputs.size, canvasWidth, "fake", step.alignment)
        }

        override fun restartRejectedFrame(): FrameRestart {
            check(closeCalls == 0)
            val observed = GrayImage(2, 2, checkNotNull(pending))
            pending = null
            check(!failRestart) { "Simulated native restart failure" }
            val previous = checkNotNull(current)
            current = if (restartAlignment == FrameAlignment.MATCHED) restartCanvas ?: observed else null
            reusedRejectedCount++
            val initial = Progress(restartAlignment == FrameAlignment.MATCHED, 1, canvasWidth, "fake restart", restartAlignment)
            return FrameRestart(previous, initial,
                if (restartAlignment == FrameAlignment.UNMATCHED && !omitUnregistered) observed else null)
        }

        override fun snapshot(): GrayImage? = current
        override fun finish(): GrayImage? { finishCalls++; return current }
        override fun close() { closeCalls++; pending = null }
    }

    private fun image(value: Int) = GrayImage(2, 2, ByteArray(4) { value.toByte() })
    private fun row(image: GrayImage, index: Int) =
        image.pixels.copyOfRange(index * image.width, (index + 1) * image.width)
}
