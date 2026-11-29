package xusu616.vormor.scantranslate.camera

import org.junit.Assert.*
import org.junit.Test

class ScanFrameAdmissionTest {
    @Test fun automaticAdmissionDoesNotApplyTheFormerWorkerDelay() {
        val admission = ScanFrameAdmission(0)
        for (time in listOf(0L, 0L, 1L, 20L, 21L, 79L, 80L)) assertTrue(admission.select(time))
    }

    @Test fun everyConfiguredIntervalAcceptsTheFirstFrameAndTheExactBoundary() {
        for (interval in listOf(100L, 200L, 333L, 500L)) {
            val admission = ScanFrameAdmission(interval)
            assertTrue(admission.select(50))
            assertFalse(admission.select(50 + interval - 1))
            assertTrue(admission.select(50 + interval))
        }
    }

    @Test fun rejectedCallbacksDoNotPostponeTheNextCapture() {
        val admission = ScanFrameAdmission(100)
        assertTrue(admission.select(0))
        assertFalse(admission.select(20))
        assertFalse(admission.select(60))
        assertFalse(admission.select(99))
        assertTrue(admission.select(100))
        assertFalse(admission.select(199))
        assertTrue(admission.select(200))
    }

    @Test fun selectedFramesFollowCallbackTimeInsteadOfCatchingUpMissedIntervals() {
        val admission = ScanFrameAdmission(200)
        assertTrue(admission.select(0))
        assertTrue(admission.select(555))
        assertFalse(admission.select(600))
        assertTrue(admission.select(755))
    }

    @Test fun invalidIntervalIsRejectedBeforeAProducerStarts() {
        assertThrows(IllegalArgumentException::class.java) { ScanFrameAdmission(-1) }
    }

    @Test fun releaseBypassesTheIntervalWithoutReplacingTheAlreadySelectedTail() {
        for (interval in listOf(100L, 200L, 333L, 500L)) {
            val admission = ScanFrameAdmission(interval)
            val frames = LatestScanFrames()
            val active = byteArrayOf(1)
            val selectedTail = byteArrayOf(2)
            val finalCallback = byteArrayOf(3)
            assertTrue(admission.select(0))
            frames.offer(active)
            frames.takeNext()
            assertTrue(admission.select(interval))
            frames.offer(selectedTail)
            assertFalse(admission.select(interval + 1))
            // InlineScanner routes this final callback directly to the terminal slot.
            frames.stopWithFinalFrame(finalCallback)
            frames.complete(active)
            assertSame(selectedTail, frames.takeNext())
            frames.complete(selectedTail)
            assertSame(finalCallback, frames.takeNext())
            frames.complete(finalCallback)
            assertTrue(frames.readyToFinish)
        }
    }
}
