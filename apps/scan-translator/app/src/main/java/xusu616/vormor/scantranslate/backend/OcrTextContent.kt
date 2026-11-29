package xusu616.vormor.scantranslate.backend

/** Shared provider-response validation for recognized source text and translations. */
internal object OcrTextContent {
    private val placeholder = Regex("<\\s*NO(?:\\s*[_-]\\s*|\\s+)TEXT\\s*>", RegexOption.IGNORE_CASE)

    fun requireReadable(text: String): String = requireContent(text,
        "未识别到文字，请调整距离或光线后再扫描",
        "识别服务返回了占位内容，本次结果未显示或翻译")

    fun requireTranslation(text: String): String = requireContent(text,
        "翻译服务返回了空白译文，本次结果未显示",
        "翻译服务返回了占位内容，本次结果未显示")

    private fun requireContent(text: String, emptyMessage: String, placeholderMessage: String): String {
        val content = text.trim()
        if (content.isEmpty()) throw BackendException(emptyMessage)
        if (placeholder.containsMatchIn(content)) throw BackendException(placeholderMessage)
        return content
    }
}
