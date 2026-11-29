package xusu616.vormor.scantranslate.backend

import java.security.MessageDigest

/** Per-caller cancellation wakes a duplicate-request waiter without cancelling its owner. */
internal class TranslationCancellation {
    private val lock = Any()
    private var cancelled = false
    private val listeners = linkedSetOf<() -> Unit>()

    fun check() {
        if (Thread.currentThread().isInterrupted || synchronized(lock) { cancelled }) throw RequestCancelledException()
    }

    fun cancel() {
        val callbacks = synchronized(lock) { cancelled = true; listeners.toList() }
        callbacks.forEach { it() }
    }

    fun listen(callback: () -> Unit): () -> Unit {
        val alreadyCancelled = synchronized(lock) { listeners.add(callback); cancelled }
        if (alreadyCancelled) callback()
        return { synchronized(lock) { listeners.remove(callback) } }
    }
}

/** In-memory successful translations only; same-key concurrent callers share one request. */
internal class TranslationMemo(private val capacity: Int = 16) {
    private val lock = Any()
    private val successes = LinkedHashMap<String, String>(capacity, 0.75f, true)
    private val pending = HashMap<String, Pending>()

    private class Pending {
        val lock = Object()
        var completed = false
        var result: String? = null
        var failure: Throwable? = null
    }

    init { require(capacity > 0) }

    fun getOrCompute(key: String, cancellation: TranslationCancellation, request: () -> String): String {
        cancellation.check()
        val entry: Pending
        val owner: Boolean
        synchronized(lock) {
            successes[key]?.let { return it }
            val existing = pending[key]
            owner = existing == null
            entry = existing ?: Pending().also { pending[key] = it }
        }
        if (!owner) return await(entry, cancellation)
        try {
            cancellation.check()
            val answer = request()
            cancellation.check()
            if (answer.isBlank()) throw BackendException("AI 服务返回了空白结果")
            synchronized(lock) {
                successes[key] = answer
                if (successes.size > capacity) successes.remove(successes.keys.first())
            }
            synchronized(entry.lock) {
                entry.result = answer; entry.completed = true; entry.lock.notifyAll()
            }
            return answer
        } catch (failure: Throwable) {
            // Every waiting caller must leave when its owner terminates, including
            // cancellation or programming errors. Preserve the original failure.
            synchronized(entry.lock) {
                entry.failure = failure; entry.completed = true; entry.lock.notifyAll()
            }
            throw failure
        } finally {
            synchronized(lock) { pending.remove(key) }
        }
    }

    private fun await(entry: Pending, cancellation: TranslationCancellation): String {
        val unsubscribe = cancellation.listen { synchronized(entry.lock) { entry.lock.notifyAll() } }
        try {
            synchronized(entry.lock) {
                while (!entry.completed) {
                    cancellation.check()
                    try { entry.lock.wait() }
                    catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw RequestCancelledException()
                    }
                }
                cancellation.check()
                entry.failure?.let { throw it }
                return checkNotNull(entry.result) { "Completed translation has no result or failure" }
            }
        } finally { unsubscribe() }
    }

    companion object {
        fun requestKey(text: String, language: String, endpoint: String, model: String, apiKey: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            for (part in listOf(text.trim(), language.trim(), endpoint, model.trim(), apiKey.trim())) {
                val bytes = part.toByteArray(Charsets.UTF_8)
                digest.update(bytes.size.toString().toByteArray(Charsets.UTF_8))
                digest.update(':'.code.toByte()); digest.update(bytes)
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
