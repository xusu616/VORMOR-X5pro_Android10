package xusu616.vormor.scantranslate.backend

/** A null translation means recognition used the original, separate OCR route. */
data class RecognitionResult(val text: String, val translation: String? = null) {
    companion object {
        /** Validate both provider fields before either can reach the UI or translation. */
        internal fun translated(text: String, translation: String): RecognitionResult {
            val source = OcrTextContent.requireReadable(text)
            val translated = OcrTextContent.requireTranslation(translation)
            return RecognitionResult(source, translated)
        }
    }
}
