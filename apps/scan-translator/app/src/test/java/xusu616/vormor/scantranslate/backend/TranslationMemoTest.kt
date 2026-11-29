package xusu616.vormor.scantranslate.backend

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationMemoTest {
    @Test fun unchangedAndChangedAwayThenBackReuseTheSuccessfulResult() {
        val memo = TranslationMemo()
        var calls = 0
        fun translate(key: String) = memo.getOrCompute(key, TranslationCancellation()) { calls++; "answer-$key" }
        assertEquals("answer-one", translate("one"))
        assertEquals("answer-one", translate("one"))
        translate("two")
        assertEquals("answer-one", translate("one"))
        assertEquals(2, calls)
    }

    @Test fun requestIdentityIncludesTrimmedInputTargetProviderModelAndKey() {
        val key = TranslationMemo.requestKey(" hello ", " 中文 ", "https://api.example/chat/completions", " model ", " secret ")
        assertEquals(key, TranslationMemo.requestKey("hello", "中文", "https://api.example/chat/completions", "model", "secret"))
        assertTrue(key.matches(Regex("[0-9a-f]{64}")))
        assertFalse(key.contains("secret"))
        for (different in listOf(
            TranslationMemo.requestKey("goodbye", "中文", "https://api.example/chat/completions", "model", "secret"),
            TranslationMemo.requestKey("hello", "English", "https://api.example/chat/completions", "model", "secret"),
            TranslationMemo.requestKey("hello", "中文", "https://other.example/chat/completions", "model", "secret"),
            TranslationMemo.requestKey("hello", "中文", "https://api.example/chat/completions", "other", "secret"),
            TranslationMemo.requestKey("hello", "中文", "https://api.example/chat/completions", "model", "other-key")
        )) assertNotEquals(key, different)
    }

    @Test fun boundedCacheEvictsLeastRecentlyUsedSuccess() {
        val memo = TranslationMemo(2)
        var calls = 0
        fun translate(key: String) = memo.getOrCompute(key, TranslationCancellation()) { calls++; key }
        translate("a"); translate("b"); translate("a"); translate("c")
        translate("a"); assertEquals(3, calls)
        translate("b"); assertEquals(4, calls)
    }

    @Test fun errorsAndCancelledOwnersAreNotCached() {
        val memo = TranslationMemo()
        var calls = 0
        for (cancel in listOf(false, true)) {
            val token = TranslationCancellation()
            try {
                memo.getOrCompute("same", token) {
                    calls++
                    if (cancel) { token.cancel(); "late result" } else throw BackendException("network")
                }
                throw AssertionError("Unsuccessful request returned")
            } catch (_: BackendException) { }
        }
        assertEquals("success", memo.getOrCompute("same", TranslationCancellation()) { calls++; "success" })
        assertEquals(3, calls)
    }

    @Test fun badTranslationResponsesAreNotCachedAndValidRepeatedTextIsReused() {
        for (badResponse in listOf(" \n ", "<NO_TEXT>", "translation <NO - TEXT>",
                "translation < no text >", "translation <no-text>")) {
            val memo = TranslationMemo()
            var calls = 0
            try {
                memo.getOrCompute("same-request", TranslationCancellation()) {
                    calls++
                    OcrTextContent.requireTranslation(badResponse)
                }
                throw AssertionError("A bad translation response entered the successful cache")
            } catch (expected: BackendException) {
                assertTrue(expected.message!!.startsWith("翻译服务"))
            }
            val expected = "扫一扫 scan  scan 123!"
            assertEquals(expected, memo.getOrCompute("same-request", TranslationCancellation()) {
                calls++
                OcrTextContent.requireTranslation("  $expected  ")
            })
            assertEquals(expected, memo.getOrCompute("same-request", TranslationCancellation()) {
                throw AssertionError("A valid cached translation was requested again")
            })
            assertEquals(2, calls)
        }
    }

    @Test fun concurrentDuplicatesPerformOnlyOneOperation() {
        val memo = TranslationMemo()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val pool = Executors.newFixedThreadPool(2)
        try {
            val first = pool.submit<String> { memo.getOrCompute("same", TranslationCancellation()) {
                calls.incrementAndGet(); started.countDown(); assertTrue(release.await(2, TimeUnit.SECONDS)); "answer"
            } }
            assertTrue(started.await(2, TimeUnit.SECONDS))
            val second = pool.submit<String> { memo.getOrCompute("same", TranslationCancellation()) { calls.incrementAndGet(); "wrong" } }
            release.countDown()
            assertEquals("answer", first.get(2, TimeUnit.SECONDS))
            assertEquals("answer", second.get(2, TimeUnit.SECONDS))
            assertEquals(1, calls.get())
        } finally { release.countDown(); pool.shutdownNow() }
    }

    @Test fun cancellingWaiterWakesItAndLeavesOwnerRunning() {
        val memo = TranslationMemo()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val waiterEntered = CountDownLatch(1)
        val waiterToken = TranslationCancellation()
        val pool = Executors.newFixedThreadPool(2)
        try {
            val first = pool.submit<String> { memo.getOrCompute("same", TranslationCancellation()) {
                started.countDown(); assertTrue(release.await(2, TimeUnit.SECONDS)); "answer"
            } }
            assertTrue(started.await(2, TimeUnit.SECONDS))
            val second = pool.submit<Boolean> {
                waiterEntered.countDown()
                try { memo.getOrCompute("same", waiterToken) { throw AssertionError("Duplicate executed") }; false }
                catch (_: RequestCancelledException) { true }
            }
            assertTrue(waiterEntered.await(2, TimeUnit.SECONDS)); waiterToken.cancel()
            assertTrue(second.get(2, TimeUnit.SECONDS))
            assertFalse(first.isDone)
            release.countDown()
            assertEquals("answer", first.get(2, TimeUnit.SECONDS))
        } finally { release.countDown(); pool.shutdownNow() }
    }
}
