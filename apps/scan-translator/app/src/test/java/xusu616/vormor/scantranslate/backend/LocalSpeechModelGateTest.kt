package xusu616.vormor.scantranslate.backend

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSpeechModelGateTest {
    @Test fun existingResidentModelKeepsThePermitUntilReleased() {
        val permit = Semaphore(1, true)
        val owner = LocalSpeechModelGate(permit)
        try {
            owner.acquire()
            owner.acquire() // Reusing the resident model must neither wait nor acquire another permit.
            assertEquals(0, permit.availablePermits())
            assertFalse(permit.tryAcquire())
        } finally { owner.release() }
        assertEquals(1, permit.availablePermits())
        owner.release()
        assertEquals(1, permit.availablePermits())
    }

    @Test fun cancellingAWaitingOwnerCannotReleaseTheActiveOwnersPermit() {
        val permit = Semaphore(1, true)
        val active = LocalSpeechModelGate(permit)
        val waiting = LocalSpeechModelGate(permit)
        val started = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val failure = AtomicReference<Throwable>()
        active.acquire()
        val thread = Thread {
            started.countDown()
            try { waiting.acquire() } catch (caught: RequestCancelledException) { failure.set(caught) }
            finally { waiting.release(); finished.countDown() }
        }
        try {
            thread.start()
            assertTrue(started.await(5, TimeUnit.SECONDS))
            thread.interrupt()
            assertTrue(finished.await(5, TimeUnit.SECONDS))
            assertTrue(failure.get() is RequestCancelledException)
            assertEquals(0, permit.availablePermits())
        } finally {
            thread.interrupt(); thread.join(5000); active.release()
        }
        assertEquals(1, permit.availablePermits())
    }
}
