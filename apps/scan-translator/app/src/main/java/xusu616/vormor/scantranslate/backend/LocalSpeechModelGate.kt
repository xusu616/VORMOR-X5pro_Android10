package xusu616.vormor.scantranslate.backend

import java.util.concurrent.Semaphore

/** A permit covers native model residency, including construction and idle reuse. */
internal class LocalSpeechModelGate(private val permit: Semaphore = processPermit) {
    private var held = false

    fun acquire() {
        if (held) return
        try {
            permit.acquire()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw RequestCancelledException()
        }
        held = true
    }

    fun release() {
        if (held) {
            held = false
            permit.release()
        }
    }

    companion object { private val processPermit = Semaphore(1, true) }
}
