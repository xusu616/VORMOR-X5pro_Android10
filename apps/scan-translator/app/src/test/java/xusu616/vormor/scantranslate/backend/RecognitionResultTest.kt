package xusu616.vormor.scantranslate.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RecognitionResultTest {
    @Test fun combinedResultPreservesBothFieldsAndRepeatedWords() {
        val result = RecognitionResult.translated(" 扫一扫 scan scan 123! ", " Scan 你好你好 123! ")
        assertEquals("扫一扫 scan scan 123!", result.text)
        assertEquals("Scan 你好你好 123!", result.translation)
    }

    @Test fun separateRecognitionHasNoHiddenTranslation() {
        assertNull(RecognitionResult("original source").translation)
    }

    @Test(expected = BackendException::class)
    fun emptySourceInvalidatesEvenAnExistingTranslation() {
        RecognitionResult.translated(" \n ", "invented translation")
    }

    @Test(expected = BackendException::class)
    fun emptyTranslationInvalidatesEvenReadableSource() {
        RecognitionResult.translated("使用微信扫一扫", " \n ")
    }

    @Test fun placeholderInEitherFieldInvalidatesTheWholeResult() {
        for (marker in listOf("<NO_TEXT>", "<NO - TEXT>", "< no text >", "<no-text>")) {
            for (sourceHasMarker in listOf(false, true)) {
                val source = if (sourceHasMarker) "source $marker" else "source"
                val translation = if (sourceHasMarker) "translation" else "translation $marker"
                try {
                    RecognitionResult.translated(source, translation)
                    fail("A combined provider placeholder was accepted")
                } catch (_: BackendException) { }
            }
        }
    }

    @Test fun combinedTranslationErrorsDescribeTranslationInsteadOfSourceRecognition() {
        for (translation in listOf(" \n ", "translation <NO - TEXT>")) {
            try {
                RecognitionResult.translated("使用微信扫一扫", translation)
                fail("A bad combined translation was accepted")
            } catch (expected: BackendException) {
                assertTrue(expected.message!!.startsWith("翻译服务"))
            }
        }
    }
}
