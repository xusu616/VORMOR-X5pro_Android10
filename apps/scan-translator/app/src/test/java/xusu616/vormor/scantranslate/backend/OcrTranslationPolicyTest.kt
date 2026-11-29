package xusu616.vormor.scantranslate.backend

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xusu616.vormor.scantranslate.config.OcrMode
import xusu616.vormor.scantranslate.config.OcrSettings

class OcrTranslationPolicyTest {
    @Test fun visionCombinesOnlyWhenBothTranslationOptionsAreEnabled() {
        val vision = OcrSettings(OcrMode.VISION_AI, "", "")
        assertTrue(OcrTranslationPolicy.shouldCombine(vision, false, true, true))
        assertFalse(OcrTranslationPolicy.shouldCombine(vision, true, false, true))
        assertFalse(OcrTranslationPolicy.shouldCombine(vision, true, true, false))
    }

    @Test fun originalOnlyLiveRecognitionDoesNotCombine() {
        assertFalse(OcrTranslationPolicy.shouldCombine(
            OcrSettings(OcrMode.VISION_AI, "", ""), true, autoTranslate = false,
            combineAiOcrAndTranslation = true))
    }

    @Test fun localNeverBecomesAnImageTranslationRequest() {
        assertFalse(OcrTranslationPolicy.shouldCombine(
            OcrSettings(OcrMode.LOCAL, "", ""), true, true, true))
    }

    @Test fun configuredRapidOcrKeepsTheSeparateRoute() {
        assertFalse(OcrTranslationPolicy.shouldCombine(
            OcrSettings(OcrMode.RAPID_HTTP, "https://ocr.example", "key"), true, true, true))
    }

    @Test fun rapidFallbackCombinesOnlyWhenItActuallyUsesAi() {
        val missingKey = OcrSettings(OcrMode.RAPID_HTTP, "https://ocr.example", "")
        val missingEndpoint = OcrSettings(OcrMode.RAPID_HTTP, "", "key")
        assertTrue(OcrTranslationPolicy.shouldCombine(missingKey, true, true, true))
        assertTrue(OcrTranslationPolicy.shouldCombine(missingEndpoint, true, true, true))
        assertFalse(OcrTranslationPolicy.shouldCombine(missingKey, false, true, true))
        assertFalse(OcrTranslationPolicy.shouldCombine(missingEndpoint, true, true, false))
    }
}
