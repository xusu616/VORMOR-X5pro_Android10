package xusu616.vormor.scantranslate.backend

/** Keep words intact and every source character; cap each native synthesis input. */
internal object SpeechTextChunks {
    fun partition(text: String, maximumCodePoints: Int = 120): List<String> {
        require(maximumCodePoints > 0)
        val chunks = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            var end = start
            var codePoints = 0
            while (end < text.length && codePoints < maximumCodePoints) {
                end += Character.charCount(text.codePointAt(end))
                codePoints++
            }
            if (end < text.length) {
                var boundary = end
                var selected = -1
                while (boundary > start) {
                    val previous = text.codePointBefore(boundary)
                    if (Character.isWhitespace(previous) || previous in SEPARATORS) {
                        selected = boundary
                        break
                    }
                    boundary = text.offsetByCodePoints(boundary, -1)
                }
                if (selected < 0) {
                    boundary = end
                    while (boundary > start) {
                        if (isHan(text.codePointBefore(boundary)) ||
                            (boundary < text.length && isHan(text.codePointAt(boundary)))) {
                            selected = boundary
                            break
                        }
                        boundary = text.offsetByCodePoints(boundary, -1)
                    }
                }
                if (selected <= start) throw BackendException("离线语音遇到超过 $maximumCodePoints 字符的连续词段，请分段或缩短文字")
                end = selected
            }
            chunks += text.substring(start, end)
            start = end
        }
        return chunks
    }

    private fun isHan(point: Int) = Character.UnicodeScript.of(point) == Character.UnicodeScript.HAN
    private val SEPARATORS = ".,!?;:。！？、，；：".map { it.code }.toSet()
}
