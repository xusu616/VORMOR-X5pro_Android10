package xusu616.vormor.scantranslate.vocab

import java.security.MessageDigest

data class VocabularyLibrary(
    val id: Long,
    val key: String,
    val title: String,
    val enabled: Boolean,
    val kind: String,
    val wordCount: Int,
    val questionCount: Int
)

/** Identify the normalized file contents, rather than its movable SD path or title alone. */
object VocabularyLibraryIdentity {
    fun key(batch: ImportBatch): String {
        val normalized = VocabImportValidation.normalize(batch.words, batch.title)
        val digest = MessageDigest.getInstance("SHA-256")
        fun field(value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            digest.update("${bytes.size}:".toByteArray(Charsets.US_ASCII))
            digest.update(bytes)
        }
        field("vocabulary-library-v1")
        field(normalized.title)
        val rows = normalized.words.map { word ->
            listOf(VocabImportValidation.wordKey(word.word), word.meaning) +
                word.questions.map(VocabImportValidation::questionHash).distinct().sorted()
        }.distinct().sortedWith(compareBy<List<String>> { it[0] }.thenBy { it[1] }.thenBy { it.drop(2).joinToString() })
        field(rows.size.toString())
        for (row in rows) {
            field(row.size.toString())
            row.forEach(::field)
        }
        return "import:" + digest.digest().joinToString("") { "%02x".format(it) }
    }
}
