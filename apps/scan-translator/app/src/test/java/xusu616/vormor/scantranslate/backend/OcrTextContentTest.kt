package xusu616.vormor.scantranslate.backend

import org.junit.Assert.*
import org.junit.Test

class OcrTextContentTest {
    @Test fun originalRepeatedWordsAndPunctuationArePreserved() {
        assertEquals("扫一扫 scan scan", OcrTextContent.requireReadable("  扫一扫 scan scan  "))
    }

    @Test fun providerPlaceholdersAreRejectedInsteadOfBeingTranslated() {
        for (marker in listOf("<NO_TEXT>", "<NO - TEXT>", "< no text >", "<no-text>")) {
            try {
                OcrTextContent.requireReadable("使用微信扫一扫\n$marker")
                fail("Provider placeholder was accepted: $marker")
            } catch (expected: BackendException) {
                assertTrue(expected.message!!.contains("占位内容"))
            }
        }
    }

    @Test(expected = BackendException::class)
    fun emptyResultIsAnOcrFailure() {
        OcrTextContent.requireReadable(" \n ")
    }

    @Test fun translationPreservesNormalRepeatedWordsAndInternalSpaces() {
        assertEquals("扫一扫 scan  scan 123!", OcrTextContent.requireTranslation("  扫一扫 scan  scan 123!  "))
    }

    @Test fun badTranslationResponsesUseTranslationSpecificErrors() {
        for (content in listOf(" \n ", "translation <NO_TEXT>", "translation <NO - TEXT>")) {
            try {
                OcrTextContent.requireTranslation(content)
                fail("A bad translation response was accepted")
            } catch (expected: BackendException) {
                assertTrue(expected.message!!.startsWith("翻译服务"))
            }
        }
    }
}
