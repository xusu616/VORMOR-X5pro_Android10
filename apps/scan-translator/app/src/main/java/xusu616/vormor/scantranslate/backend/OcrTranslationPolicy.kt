package xusu616.vormor.scantranslate.backend

import xusu616.vormor.scantranslate.config.OcrSettings

/** A combined request is available only on the actual AI OCR route. */
internal object OcrTranslationPolicy {
    fun shouldCombine(ocr: OcrSettings, reuseAiConfig: Boolean,
                      autoTranslate: Boolean, combineAiOcrAndTranslation: Boolean): Boolean =
        autoTranslate && combineAiOcrAndTranslation && OcrAiFallbackPolicy.usesAi(ocr, reuseAiConfig)
}
