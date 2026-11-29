package xusu616.vormor.scantranslate.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiOcrSessionGuardTest {
    @Test fun fiveFailuresPauseTheSharedSessionButANewProcessSessionStartsFresh() {
        val current = AiOcrSessionGuard()
        repeat(5) { current.complete(current.begin("provider"), AiOcrOutcome.FAILURE) }
        assertEquals(5, current.failureCount())
        try {
            current.begin("provider")
            throw AssertionError("A sixth request was allowed in the same application session")
        } catch (failure: BackendException) {
            assertTrue(failure.message!!.contains("重新启动应用"))
        }
        val restarted = AiOcrSessionGuard()
        assertEquals(0, restarted.failureCount())
        assertFalse(restarted.complete(restarted.begin("provider"), AiOcrOutcome.FAILURE).paused)
        assertEquals(5, current.failureCount())
    }

    @Test fun successAndCancellationKeepTheirExistingConsecutiveFailureMeaning() {
        val guard = AiOcrSessionGuard()
        repeat(3) { guard.complete(guard.begin("provider"), AiOcrOutcome.FAILURE) }
        guard.complete(guard.begin("provider"), AiOcrOutcome.CANCELLED)
        assertEquals(3, guard.failureCount())
        guard.complete(guard.begin("provider"), AiOcrOutcome.SUCCESS)
        assertEquals(0, guard.failureCount())
    }
}
