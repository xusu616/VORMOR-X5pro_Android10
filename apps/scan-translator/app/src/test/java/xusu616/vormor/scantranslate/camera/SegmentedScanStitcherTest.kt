package xusu616.vormor.scantranslate.camera

import org.junit.Assert.*
import org.junit.Test

class SegmentedScanStitcherTest {
    @Test fun disconnectedTailStartsANewReferenceAndRetainsAllObservedImages() {
        val first = image(2, 2, 1)
        val middle = image(2, 2, 2)
        val tail = image(2, 2, 3)
        val joinedTail = GrayImage(4, 2, byteArrayOf(2, 2, 3, 3, 2, 2, 3, 3))
        val old = FakeTracker(Step(FrameAlignment.MATCHED, first), Step(FrameAlignment.UNMATCHED))
        val fresh = FakeTracker(Step(FrameAlignment.MATCHED, middle), Step(FrameAlignment.MATCHED, joinedTail))
        val scanner = scanner(old, fresh)

        scanner.offer(first.pixels)
        val disconnected = scanner.offer(middle.pixels)
        val continued = scanner.offer(tail.pixels)
        assertEquals(FrameAlignment.UNMATCHED, disconnected.alignment)
        assertTrue(disconnected.accepted)
        assertEquals(3, continued.frames)
        assertEquals(2, scanner.segmentCount)
        assertEquals(1, old.finishCalls)
        assertEquals(1, old.closeCalls)
        assertEquals(2, old.inputs.size)
        assertArrayEquals(middle.pixels, fresh.inputs[0])
        assertArrayEquals(tail.pixels, fresh.inputs[1])

        val result = scanner.finish()!!
        assertEquals(2, result.segments)
        assertEquals(4, result.width)
        assertEquals(20, result.height)
        assertArrayEquals(byteArrayOf(1, 1, -1, -1), row(result, 0))
        assertArrayEquals(byteArrayOf(2, 2, 3, 3), row(result, 18))
        assertEquals(1, fresh.closeCalls)
    }

    @Test fun lowFeatureViewIsPreservedBetweenRegisteredSegments() {
        val first = image(2, 2, 1)
        val weak = image(2, 2, 2)
        val tail = image(2, 2, 3)
        val old = FakeTracker(Step(FrameAlignment.MATCHED, first), Step(FrameAlignment.UNMATCHED))
        val lowFeature = FakeTracker(Step(FrameAlignment.UNMATCHED))
        val fresh = FakeTracker(Step(FrameAlignment.MATCHED, tail))
        val scanner = scanner(old, lowFeature, fresh)

        scanner.offer(first.pixels)
        val preserved = scanner.offer(weak.pixels)
        assertTrue(preserved.accepted)
        assertEquals(2, preserved.frames)
        assertEquals(2, scanner.segmentCount)
        assertEquals(1, lowFeature.closeCalls)
        // The producer may reuse its camera buffer after offer returns.
        weak.pixels.fill(9)
        scanner.offer(tail.pixels)

        val result = scanner.finish()!!
        assertEquals(3, result.segments)
        assertEquals(38, result.height)
        assertArrayEquals(byteArrayOf(1, 1), row(result, 0))
        assertArrayEquals(byteArrayOf(2, 2), row(result, 18))
        assertArrayEquals(byteArrayOf(3, 3), row(result, 36))
        assertEquals(1, old.closeCalls)
        assertEquals(1, fresh.closeCalls)
    }

    @Test fun stationaryNoiseKeepsTheReferenceWithoutAddingASegmentOrFrame() {
        val first = image(2, 2, 1)
        val stationary = image(2, 2, 2)
        val moved = image(2, 2, 3)
        val tracker = FakeTracker(Step(FrameAlignment.MATCHED, first),
            Step(FrameAlignment.STATIONARY), Step(FrameAlignment.MATCHED, moved))
        val scanner = scanner(tracker)

        scanner.offer(first.pixels)
        val still = scanner.offer(stationary.pixels)
        assertFalse(still.accepted)
        assertEquals(1, still.frames)
        assertEquals(FrameAlignment.STATIONARY, still.alignment)
        assertEquals(1, scanner.segmentCount)
        assertEquals(2, scanner.offer(moved.pixels).frames)
        assertEquals(1, scanner.finish()!!.segments)
        assertEquals(0, tracker.finishCalls)
        assertEquals(1, tracker.closeCalls)
    }

    @Test fun identicalInputDoesNotInvokeTheTrackerAgain() {
        val first = image(2, 2, 1)
        val tracker = FakeTracker(Step(FrameAlignment.MATCHED, first))
        val scanner = scanner(tracker)
        scanner.offer(first.pixels)
        val still = scanner.offer(first.pixels.copyOf())
        assertFalse(still.accepted)
        assertEquals(FrameAlignment.STATIONARY, still.alignment)
        assertEquals(1, still.frames)
        assertEquals(1, tracker.inputs.size)
        scanner.close()
        scanner.close()
        assertEquals(1, tracker.closeCalls)
    }

    @Test fun totalBudgetIncludesAllSegmentsAndTheirBlankSeparators() {
        val first = image(2, 2, 1)
        val tail = image(2, 2, 2)
        val old = FakeTracker(Step(FrameAlignment.MATCHED, first), Step(FrameAlignment.UNMATCHED))
        val fresh = FakeTracker(Step(FrameAlignment.MATCHED, tail))
        val scanner = scanner(old, fresh, maximumPixels = 40)
        scanner.offer(first.pixels)
        scanner.offer(tail.pixels)
        val result = scanner.finish()!!
        assertEquals(40, result.pixels.size)
        assertEquals(2, result.segments)
    }

    @Test fun capacityFailureCannotReturnTheEarlierPrefixAsACompleteScan() {
        val first = image(2, 2, 1)
        val tail = image(2, 2, 2)
        val old = FakeTracker(Step(FrameAlignment.MATCHED, first), Step(FrameAlignment.UNMATCHED))
        val fresh = FakeTracker(Step(FrameAlignment.MATCHED, tail))
        val scanner = scanner(old, fresh, maximumPixels = 39)
        scanner.offer(first.pixels)
        assertThrows(ScanCapacityException::class.java) { scanner.offer(tail.pixels) }
        assertEquals(1, old.closeCalls)
        assertEquals(1, fresh.closeCalls)
        assertThrows(ScanCapacityException::class.java) { scanner.offer(first.pixels) }
        assertThrows(ScanCapacityException::class.java) { scanner.snapshot() }
        assertThrows(ScanCapacityException::class.java) { scanner.finish() }
        scanner.close()
    }

    @Test fun lowFeatureTailAlsoCountsTowardsTheGlobalBudget() {
        val first = image(2, 2, 1)
        val old = FakeTracker(Step(FrameAlignment.MATCHED, first), Step(FrameAlignment.UNMATCHED))
        val lowFeature = FakeTracker(Step(FrameAlignment.UNMATCHED))
        val scanner = scanner(old, lowFeature, maximumPixels = 39)
        scanner.offer(first.pixels)
        assertThrows(ScanCapacityException::class.java) { scanner.offer(image(2, 2, 2).pixels) }
        assertEquals(1, lowFeature.closeCalls)
        assertThrows(ScanCapacityException::class.java) { scanner.snapshot() }
        scanner.close()
    }

    @Test fun activeCanvasGrowthAlsoUsesTheGlobalBudget() {
        val first = image(2, 2, 1)
        val tracker = FakeTracker(Step(FrameAlignment.MATCHED, first),
            Step(FrameAlignment.MATCHED, image(3, 2, 2)))
        val scanner = scanner(tracker, maximumPixels = 5)
        scanner.offer(first.pixels)
        assertThrows(ScanCapacityException::class.java) { scanner.offer(image(2, 2, 2).pixels) }
        assertThrows(ScanCapacityException::class.java) { scanner.finish() }
        scanner.close()
        assertEquals(1, tracker.closeCalls)
    }

    @Test fun trackerCapacityLimitStopsScanningWithoutAReplacementTracker() {
        val first = image(2, 2, 1)
        val tracker = FakeTracker(Step(FrameAlignment.MATCHED, first), Step(FrameAlignment.CAPACITY_LIMIT))
        val scanner = scanner(tracker)
        scanner.offer(first.pixels)
        assertThrows(ScanCapacityException::class.java) { scanner.offer(image(2, 2, 2).pixels) }
        assertThrows(ScanCapacityException::class.java) { scanner.snapshot() }
        scanner.close()
        assertEquals(1, tracker.closeCalls)
    }

    @Test fun impossibleInitialBudgetIsRejectedBeforeAllocatingATracker() {
        var factoryCalls = 0
        assertThrows(ScanCapacityException::class.java) {
            SegmentedScanStitcher(2, 2, 3) {
                factoryCalls++
                FakeTracker(Step(FrameAlignment.UNMATCHED))
            }
        }
        assertEquals(0, factoryCalls)
    }

    @Test fun aFreshTrackerCannotClaimStationaryWithoutAReference() {
        val tracker = FakeTracker(Step(FrameAlignment.STATIONARY))
        val scanner = scanner(tracker)
        assertThrows(IllegalStateException::class.java) { scanner.offer(image(2, 2, 1).pixels) }
        assertEquals(1, tracker.closeCalls)
        assertEquals(0, scanner.segmentCount)
        scanner.close()
    }

    @Test fun aFreshMatchedTrackerMustOwnACanvasWithTheInputDimensions() {
        for (canvas in listOf(null, image(3, 2, 1))) {
            val tracker = FakeTracker(Step(FrameAlignment.MATCHED, canvas))
            val scanner = scanner(tracker)
            assertThrows(IllegalStateException::class.java) { scanner.offer(image(2, 2, 1).pixels) }
            assertEquals(1, tracker.closeCalls)
            assertEquals(0, scanner.segmentCount)
            scanner.close()
        }
    }

    @Test fun aFreshMatchedTrackerCannotRejectItsFirstImage() {
        val tracker = FakeTracker(Step(FrameAlignment.MATCHED, image(2, 2, 1), accepted = false))
        val scanner = scanner(tracker)
        assertThrows(IllegalStateException::class.java) { scanner.offer(image(2, 2, 1).pixels) }
        assertEquals(1, tracker.closeCalls)
        scanner.close()
    }

    @Test fun aFreshUnmatchedTrackerCannotKeepARegisteredCanvas() {
        val tracker = FakeTracker(Step(FrameAlignment.UNMATCHED, image(2, 2, 1)))
        val scanner = scanner(tracker)
        assertThrows(IllegalStateException::class.java) { scanner.offer(image(2, 2, 1).pixels) }
        assertEquals(1, tracker.closeCalls)
        scanner.close()
    }

    @Test fun missingFrozenImageIsAnInternalErrorRatherThanASilentDrop() {
        val first = image(2, 2, 1)
        val tracker = FakeTracker(Step(FrameAlignment.MATCHED, first), Step(FrameAlignment.UNMATCHED))
        tracker.missingFinish = true
        val scanner = scanner(tracker)
        scanner.offer(first.pixels)
        assertThrows(IllegalStateException::class.java) { scanner.offer(image(2, 2, 2).pixels) }
        assertEquals(1, tracker.finishCalls)
        assertEquals(1, tracker.closeCalls)
        scanner.close()
    }

    @Test fun missingActiveSnapshotIsAnInternalErrorRatherThanAPrefixResult() {
        val tracker = FakeTracker(Step(FrameAlignment.MATCHED, image(2, 2, 1)))
        tracker.missingSnapshot = true
        val scanner = scanner(tracker)
        scanner.offer(image(2, 2, 1).pixels)
        assertThrows(IllegalStateException::class.java) { scanner.snapshot() }
        scanner.close()
        assertEquals(1, tracker.closeCalls)
    }

    private data class Step(
        val alignment: FrameAlignment,
        val image: GrayImage? = null,
        val accepted: Boolean = alignment == FrameAlignment.MATCHED
    )

    private class FakeTracker(vararg script: Step) : FrameTracker {
        private val steps = script.toList()
        private var current: GrayImage? = null
        val inputs = mutableListOf<ByteArray>()
        var finishCalls = 0
        var closeCalls = 0
        var missingFinish = false
        var missingSnapshot = false
        override val canvasWidth: Int get() = current?.width ?: 0
        override val canvasHeight: Int get() = current?.height ?: 0

        override fun offer(gray: ByteArray): Progress {
            check(closeCalls == 0) { "The closed tracker received another frame" }
            check(inputs.size < steps.size) { "An unexpected frame reached this tracker" }
            val step = steps[inputs.size]
            inputs.add(gray.copyOf())
            if (step.image != null) current = step.image
            return Progress(step.accepted, inputs.size, canvasWidth, "fake", step.alignment)
        }

        override fun snapshot(): GrayImage? = if (missingSnapshot) null else current

        override fun finish(): GrayImage? {
            finishCalls++
            return if (missingFinish) null else current
        }

        override fun close() { closeCalls++ }
    }

    private fun scanner(vararg trackers: FakeTracker, maximumPixels: Long = 8192L * 1024): SegmentedScanStitcher {
        var next = 0
        return SegmentedScanStitcher(2, 2, maximumPixels) {
            check(next < trackers.size) { "An unexpected segment was started" }
            trackers[next++]
        }
    }

    private fun image(width: Int, height: Int, value: Int) =
        GrayImage(width, height, ByteArray(width * height) { value.toByte() })

    private fun row(image: GrayImage, index: Int) =
        image.pixels.copyOfRange(index * image.width, (index + 1) * image.width)
}
