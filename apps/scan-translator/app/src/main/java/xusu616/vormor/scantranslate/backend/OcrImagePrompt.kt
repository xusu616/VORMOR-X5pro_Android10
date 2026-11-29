package xusu616.vormor.scantranslate.backend

/** Describes the actual image layout without asking the model to guess missing text. */
internal object OcrImagePrompt {
    fun build(segments: Int): String {
        return sourceInstructions(segments) +
            "Do not translate or explain. " +
            "Return only a valid JSON object with one string property named text. " +
            "Its text value contains only the recognized source text. " +
            "If the entire image has no readable text, use an empty string for text."
    }

    fun buildWithTranslation(segments: Int, targetLanguage: String): String {
        return sourceInstructions(segments) + TranslationDirection.imageInstructions(targetLanguage) +
            "Return only a valid JSON object with two string properties named text and translation. " +
            "The text value contains only the recognized source, in its original language, and the " +
            "translation value contains only its translation according to the language policy above. " +
            "Keep translation line order aligned with the source; a single source line produces a " +
            "single translation line. Do not explain or use Markdown fences. " +
            "If the entire image has no readable text, use empty strings for both properties."
    }

    private fun sourceInstructions(segments: Int): String {
        require(segments > 0) { "An OCR image must contain at least one segment" }
        val layout = if (segments == 1) {
            "Preserve line order. "
        } else {
            "The image contains $segments strips stacked from top to bottom. " +
                "They are overlapping fragments of the same printed line, in capture order. " +
                "Read every strip, including the bottom strip. Merge only clearly matching " +
                "suffix/prefix overlap between consecutive fragments, keeping that overlap once. " +
                "The strips are complementary observations, not alternative readings. Keep every " +
                "fully readable character from each strip, including characters at its left or right " +
                "edge that are absent or cut off in neighboring strips. A partly unreadable strip " +
                "still contributes its readable characters. Do not remove a character merely because " +
                "it occurs in only one strip, or replace the visible text with a more plausible phrase. " +
                "Reconstruct one source line, not one output line per strip. If the overlap is " +
                "uncertain, retain all readable fragment text in capture order with a space between " +
                "fragments; do not guess a word or discard text. Return exactly one line without " +
                "line breaks. Skip empty or unreadable strips silently. "
        }
        return "Recognize all readable text in this image in its original language. " +
            layout +
            "Preserve legitimate repeated characters and words; " +
            "do not deduplicate text within a fragment. Do not invent missing characters. " +
            "Do not output placeholders for individual strips or empty regions. "
    }
}
