package xusu616.vormor.scantranslate.backend

import xusu616.vormor.scantranslate.config.OcrLayout

/** Formats OCR line boundaries; it never infers overlap or removes repeated source text. */
internal object ScanLineText {
    private val chinesePunctuation = "，。！？；：、（）《》「」【】".map { it.code }.toSet()

    fun format(text: String, layout: OcrLayout, segments: Int = 1): String {
        require(segments > 0) { "An OCR image must contain at least one segment" }
        // A page import has one image. Multiple segments explicitly describe a scan line.
        if (layout == OcrLayout.PAGE && segments == 1) return text.trim()

        val result = StringBuilder()
        for (line in text.lineSequence()) {
            val fragment = line.trim()
            if (fragment.isEmpty()) continue
            if (result.isNotEmpty()) {
                val previous = Character.codePointBefore(result, result.length)
                val next = Character.codePointAt(fragment, 0)
                // Chinese text needs no invented word spaces. For Latin/mixed boundaries,
                // retain a separator: OCR text alone cannot prove a split English word.
                if (!isChineseBoundary(previous) || !isChineseBoundary(next)) result.append(' ')
            }
            result.append(fragment)
        }
        return result.toString()
    }

    private fun isChineseBoundary(codePoint: Int): Boolean =
        Character.isIdeographic(codePoint) || codePoint in chinesePunctuation
}
