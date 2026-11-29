package xusu616.vormor.scantranslate.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationDirectionTest {
    @Test fun englishWithNumbersUsesChinese() {
        val direction = TranslationDirection.resolve("Scan pen 123!", TranslationDirection.AUTO_LABEL)
        assertEquals(TranslationDirection.Mode.ENGLISH_TO_CHINESE, direction.mode)
        assertTrue(direction.systemPrompt.contains("English passages into Simplified Chinese"))
        assertTrue(direction.systemPrompt.contains("Preserve numbers, symbols"))
    }

    @Test fun chineseWithNumbersUsesEnglish() {
        val direction = TranslationDirection.resolve("使用微信扫一扫 123。", TranslationDirection.AUTO_LABEL)
        assertEquals(TranslationDirection.Mode.CHINESE_TO_ENGLISH, direction.mode)
        assertTrue(direction.systemPrompt.contains("Chinese passages into English"))
        assertTrue(direction.systemPrompt.contains("meaningful repetitions"))
    }

    @Test fun mixedTextSwapsBothLanguagesInSourceOrderInOnePrompt() {
        val direction = TranslationDirection.resolve("你好 hello", TranslationDirection.AUTO_LABEL)
        assertEquals(TranslationDirection.Mode.MIXED, direction.mode)
        assertTrue(direction.systemPrompt.contains("each contiguous Chinese passage"))
        assertTrue(direction.systemPrompt.contains("each contiguous English passage"))
        assertTrue(direction.systemPrompt.contains("preserve passage order"))
        assertTrue(direction.systemPrompt.contains("你好 hello becomes Hello 你好"))
        assertTrue(direction.systemPrompt.contains("Do not combine the whole output into only one language"))
    }

    @Test fun mixedTextWithoutSpacesAndSupplementaryHanAreDetected() {
        assertEquals(TranslationDirection.Mode.MIXED,
            TranslationDirection.resolve("中文hello", TranslationDirection.AUTO_LABEL).mode)
        assertEquals(TranslationDirection.Mode.CHINESE_TO_ENGLISH,
            TranslationDirection.resolve("\uD840\uDC00", TranslationDirection.AUTO_LABEL).mode)
    }

    @Test fun numbersAndSymbolsNeedNoTranslationRequest() {
        val direction = TranslationDirection.resolve("123 + 456 = ? ✓", TranslationDirection.AUTO_LABEL)
        assertEquals(TranslationDirection.Mode.UNCHANGED, direction.mode)
        assertTrue(direction.preservesSource)
    }

    @Test fun existingExplicitTargetsKeepTheirDirection() {
        val direction = TranslationDirection.resolve("你好 hello", " Français ")
        assertEquals(TranslationDirection.Mode.FIXED_TARGET, direction.mode)
        assertTrue(direction.systemPrompt.contains("into Français"))
        assertFalse(direction.preservesSource)
    }

    @Test fun memoIdentityIncludesTheActualMixedPolicyAndFixedTarget() {
        val source = "你好 hello"
        val mixed = TranslationDirection.resolve(source, TranslationDirection.AUTO_LABEL)
        val fixed = TranslationDirection.resolve(source, "English")
        assertEquals(mixed.systemPrompt, mixed.memoIdentity)
        assertNotEquals(mixed.memoIdentity, fixed.memoIdentity)
        val mixedKey = TranslationMemo.requestKey(source, mixed.memoIdentity, "endpoint", "model", "key")
        val fixedKey = TranslationMemo.requestKey(source, fixed.memoIdentity, "endpoint", "model", "key")
        assertNotEquals(mixedKey, fixedKey)
        assertEquals(mixedKey, TranslationMemo.requestKey(source,
            TranslationDirection.resolve(source, " ${TranslationDirection.AUTO_LABEL} ").memoIdentity,
            "endpoint", "model", "key"))
    }
}
