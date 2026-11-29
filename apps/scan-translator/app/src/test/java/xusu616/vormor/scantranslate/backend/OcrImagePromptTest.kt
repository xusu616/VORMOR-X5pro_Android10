package xusu616.vormor.scantranslate.backend

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrImagePromptTest {
    @Test fun singleImageDoesNotAskToMergeFragments() {
        val prompt = OcrImagePrompt.build(1)
        assertTrue(prompt.contains("Preserve line order"))
        assertTrue(prompt.contains("Preserve legitimate repeated characters and words"))
        assertFalse(prompt.contains("overlapping fragments"))
    }

    @Test fun retainedTailIsReadWithoutRemovingLegitimateRepeatedCharacters() {
        val prompt = OcrImagePrompt.build(3)
        assertTrue(prompt.contains("3 strips stacked from top to bottom"))
        assertTrue(prompt.contains("including the bottom strip"))
        assertTrue(prompt.contains("Merge only clearly matching"))
        assertTrue(prompt.contains("Return exactly one line without line breaks"))
        assertTrue(prompt.contains("Skip empty or unreadable strips silently"))
        assertTrue(prompt.contains("Do not output placeholders for individual strips"))
        assertTrue(prompt.contains("valid JSON object"))
        assertTrue(prompt.contains("use an empty string for text"))
        assertFalse(prompt.contains("<NO_TEXT>"))
        assertFalse(prompt.contains("separate lines"))
        assertTrue(prompt.contains("Preserve legitimate repeated characters and words"))
        assertTrue(prompt.contains("do not deduplicate text within a fragment"))
        assertTrue(prompt.contains("Do not invent missing characters"))
    }

    @Test fun combinedImageRequestKeepsOriginalAndTranslationInSeparateFields() {
        val prompt = OcrImagePrompt.buildWithTranslation(8, "English")
        assertTrue(prompt.contains("8 strips stacked from top to bottom"))
        assertTrue(prompt.contains("two string properties named text and translation"))
        assertTrue(prompt.contains("recognized source, in its original language"))
        assertTrue(prompt.contains("Translate the recognized source text into English"))
        assertTrue(prompt.contains("empty strings for both properties"))
        assertFalse(prompt.contains("Do not translate"))
        assertFalse(prompt.contains("<NO_TEXT>"))
    }

    @Test fun oneStripCanContributeCharactersMissingFromItsNeighbors() {
        val prompt = OcrImagePrompt.buildWithTranslation(8, "English")
        assertTrue(prompt.contains("complementary observations, not alternative readings"))
        assertTrue(prompt.contains("Keep every fully readable character from each strip"))
        assertTrue(prompt.contains("A partly unreadable strip still contributes its readable characters"))
        assertTrue(prompt.contains("Do not remove a character merely because it occurs in only one strip"))
        assertTrue(prompt.contains("Do not invent missing characters"))
    }

    @Test fun combinedUnknownSourceSupportsBothAutomaticDirectionsAndMixedOrder() {
        val prompt = OcrImagePrompt.buildWithTranslation(2, TranslationDirection.AUTO_LABEL)
        assertTrue(prompt.contains("entirely English source becomes Chinese"))
        assertTrue(prompt.contains("entirely Chinese source becomes English"))
        assertTrue(prompt.contains("preserve passage order"))
        assertTrue(prompt.contains("你好 hello becomes Hello 你好"))
        assertTrue(prompt.contains("numbers or symbols, copy it unchanged"))
    }
}
