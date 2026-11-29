package xusu616.vormor.scantranslate.backend

import org.junit.Assert.*
import org.junit.Test

class SpeechTextChunksTest {
    @Test fun chineseLongTextIsBoundedAndPreserved() {
        val text = "无尘仓都可以重复使用".repeat(40)
        val parts = SpeechTextChunks.partition(text)
        assertEquals(text, parts.joinToString(""))
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.codePointCount(0, it.length) <= 120 })
    }

    @Test fun englishWordsAndSpacesAreNotSplitOrDropped() {
        val text = "The next word is translation. ".repeat(30)
        val parts = SpeechTextChunks.partition(text)
        assertEquals(text, parts.joinToString(""))
        assertTrue(parts.dropLast(1).all { it.last().isWhitespace() || it.last() == '.' })
        assertTrue(parts.all { it.codePointCount(0, it.length) <= 120 })
    }

    @Test fun supplementaryChineseCharacterIsNotCutIntoSurrogates() {
        val text = String(Character.toChars(0x20000)).repeat(250)
        val parts = SpeechTextChunks.partition(text)
        assertEquals(text, parts.joinToString(""))
        assertTrue(parts.all { it.length % 2 == 0 && it.codePointCount(0, it.length) <= 120 })
    }

    @Test fun mixedTextKeepsEveryCharacter() {
        val text = "你好 hello，扫一扫 scan repeated word word。".repeat(20)
        assertEquals(text, SpeechTextChunks.partition(text).joinToString(""))
    }

    @Test fun longUnbrokenWordFailsBeforeAnyNativeGeneration() {
        assertThrows(BackendException::class.java) { SpeechTextChunks.partition("a".repeat(121)) }
    }

    @Test fun shortTextDoesNotAcquireExtraPunctuation() {
        assertEquals(listOf("你好 hello"), SpeechTextChunks.partition("你好 hello"))
    }
}
