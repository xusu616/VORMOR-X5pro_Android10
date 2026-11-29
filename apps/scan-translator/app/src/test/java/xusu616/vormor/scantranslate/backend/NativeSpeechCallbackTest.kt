package xusu616.vormor.scantranslate.backend

import java.lang.reflect.Modifier
import org.junit.Assert.*
import org.junit.Test

class NativeSpeechCallbackTest {
    @Test fun jniCanFindTheExactTypedBoxedMethod() {
        val method = NativeSpeechCallback::class.java.getDeclaredMethod("invoke", FloatArray::class.java)
        assertEquals(java.lang.Integer::class.java, method.returnType)
        assertTrue(Modifier.isPublic(method.modifiers))
        assertFalse(Modifier.isStatic(method.modifiers))
        assertEquals(1, method.invoke(NativeSpeechCallback(3) {}, floatArrayOf(0f)))
    }

    @Test fun erasedFunctionBridgeStillWorks() {
        val method = NativeSpeechCallback::class.java.getDeclaredMethod("invoke", Any::class.java)
        assertEquals(Any::class.java, method.returnType)
        assertTrue(method.isBridge)
        val callback: Function1<FloatArray, Int> = NativeSpeechCallback(3) {}
        assertEquals(1, callback(floatArrayOf(0f)))
        assertEquals(1, method.invoke(callback, floatArrayOf(0f)))
    }

    @Test fun cumulativeBudgetStopsNativeGenerationOnlyAfterTheLimit() {
        val callback = NativeSpeechCallback(3) {}
        assertEquals(1, callback(FloatArray(2)))
        assertEquals(1, callback(FloatArray(1)))
        assertFalse(callback.overBudget)
        assertEquals(0, callback(FloatArray(1)))
        assertTrue(callback.overBudget)
    }

    @Test fun cancellationReturnsTheNativeStopSignal() {
        val callback = NativeSpeechCallback(3) { throw RequestCancelledException() }
        assertEquals(0, callback(FloatArray(1)))
        assertFalse(callback.overBudget)
    }

    @Test fun unrelatedFailureIsNotSilentlyConvertedToCancellation() {
        val failure = BackendException("test failure")
        val callback = NativeSpeechCallback(3) { throw failure }
        assertSame(failure, assertThrows(BackendException::class.java) { callback(FloatArray(1)) })
    }
}
