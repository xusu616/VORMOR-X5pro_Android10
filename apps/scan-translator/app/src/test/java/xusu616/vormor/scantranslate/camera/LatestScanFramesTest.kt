package xusu616.vormor.scantranslate.camera

import org.junit.Assert.*
import org.junit.Test

class LatestScanFramesTest {
    @Test fun releasePreservesSelectedTailBeforeTheFinalCallback() {
        val frames = LatestScanFrames()
        val active = byteArrayOf(1)
        val selectedTail = byteArrayOf(2)
        val finalCallback = byteArrayOf(3)
        frames.offer(active)
        assertSame(active, frames.takeNext())
        frames.offer(selectedTail)
        frames.stopWithFinalFrame(finalCallback)
        assertFalse(frames.readyToFinish)
        frames.complete(active)
        assertSame(selectedTail, frames.takeNext())
        frames.complete(selectedTail)
        assertFalse(frames.readyToFinish)
        assertSame(finalCallback, frames.takeNext())
        frames.complete(finalCallback)
        assertTrue(frames.readyToFinish)
        frames.beginFinalization()
        assertFalse(frames.readyToFinish)
    }

    @Test fun releaseBeforeTheFirstCallbackStillDrainsItsFinalFrame() {
        val frames = LatestScanFrames()
        val finalCallback = byteArrayOf(1)
        frames.stopWithFinalFrame(finalCallback)
        assertFalse(frames.readyToFinish)
        assertSame(finalCallback, frames.takeNext())
        frames.complete(finalCallback)
        assertTrue(frames.readyToFinish)
    }

    @Test fun cancellationDiscardsBothPendingSlotsWithoutClearingTheWorkersBuffer() {
        val frames = LatestScanFrames()
        val active = byteArrayOf(1)
        frames.offer(active)
        frames.takeNext()
        frames.offer(byteArrayOf(2))
        frames.stopWithFinalFrame(byteArrayOf(3))
        frames.discardPending()
        assertFalse(frames.readyToFinish)
        frames.complete(active)
        assertNull(frames.takeNext())
        assertTrue(frames.readyToFinish)
    }

    @Test fun finalCallbackCannotReuseAnOwnedBufferOrAdmitAnotherCallback() {
        val frames = LatestScanFrames()
        val active = byteArrayOf(1)
        val pending = byteArrayOf(2)
        frames.offer(active)
        frames.takeNext()
        frames.offer(pending)
        assertThrows(IllegalStateException::class.java) { frames.stopWithFinalFrame(active) }
        assertThrows(IllegalStateException::class.java) { frames.stopWithFinalFrame(pending) }
        frames.stopWithFinalFrame(byteArrayOf(3))
        assertThrows(IllegalStateException::class.java) { frames.stopWithFinalFrame(byteArrayOf(4)) }
        assertThrows(IllegalStateException::class.java) { frames.offer(byteArrayOf(5)) }
    }

    @Test fun releaseDrainsTheLatestTailBeforeFinalizing() {
        val frames = LatestScanFrames()
        val first = byteArrayOf(1)
        val intermediate = byteArrayOf(2)
        val tail = byteArrayOf(3)
        assertNull(frames.offer(first))
        assertSame(first, frames.takeNext())
        assertNull(frames.offer(intermediate))
        assertSame(intermediate, frames.offer(tail))
        frames.stop()
        assertFalse(frames.readyToFinish)
        frames.complete(first)
        assertFalse(frames.readyToFinish)
        assertSame(tail, frames.takeNext())
        frames.complete(tail)
        assertTrue(frames.readyToFinish)
        frames.beginFinalization()
        assertFalse(frames.readyToFinish)
    }

    @Test fun cancellationDiscardsOnlyThePendingBuffer() {
        val frames = LatestScanFrames()
        val active = byteArrayOf(1)
        frames.offer(active)
        frames.takeNext()
        frames.offer(byteArrayOf(2))
        frames.stop()
        frames.discardPending()
        assertFalse(frames.readyToFinish)
        frames.complete(active)
        assertTrue(frames.readyToFinish)
        assertNull(frames.takeNext())
    }

    @Test(expected = IllegalStateException::class)
    fun finalizationCannotOvertakePendingTail() {
        val frames = LatestScanFrames()
        frames.offer(byteArrayOf(1))
        frames.stop()
        frames.beginFinalization()
    }

    @Test(expected = IllegalStateException::class)
    fun producerCannotOverwriteTheWorkersBuffer() {
        val frames = LatestScanFrames()
        val active = byteArrayOf(1)
        frames.offer(active)
        frames.takeNext()
        frames.offer(active)
    }
}
