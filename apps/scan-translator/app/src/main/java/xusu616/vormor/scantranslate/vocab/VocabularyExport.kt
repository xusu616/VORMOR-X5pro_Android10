package xusu616.vormor.scantranslate.vocab

import java.io.Writer

/** These predicates apply to the complete dictionary, independent of its current search or enabled libraries. */
enum class VocabularyExportScope(val label: String, val sqlSelection: String?) {
    REVIEWED("复习过的词语", "review_count > 0"),
    FORGOTTEN("忘记过的词语", "lapse_count > 0"),
    ALL("全部词语", null)
}

/** UTF-8 text uses the same two-column layout as TSV imports. The caller owns the writer. */
object VocabularyExport {
    fun write(writer: Writer, entries: Sequence<VocabEntry>): Int {
        writer.write("word\tmeaning\n")
        var count = 0
        for (entry in entries) {
            writeField(writer, entry.word, flattenWhitespace = false)
            writer.write('\t'.code)
            writeField(writer, entry.meaning, flattenWhitespace = true)
            writer.write('\n'.code)
            count++
        }
        return count
    }

    private fun writeField(writer: Writer, value: String, flattenWhitespace: Boolean) {
        val quoted = value.any { it == '"' || (!flattenWhitespace && (it == '\t' || it == '\r' || it == '\n')) }
        if (quoted) writer.write('"'.code)
        var previousWasCarriageReturn = false
        for (character in value) {
            if (flattenWhitespace && character == '\n' && previousWasCarriageReturn) {
                previousWasCarriageReturn = false
                continue
            }
            when {
                character == '"' -> writer.write("\"\"")
                flattenWhitespace && (character == '\t' || character == '\r' || character == '\n') -> writer.write(' '.code)
                else -> writer.write(character.code)
            }
            previousWasCarriageReturn = flattenWhitespace && character == '\r'
        }
        if (quoted) writer.write('"'.code)
    }
}
