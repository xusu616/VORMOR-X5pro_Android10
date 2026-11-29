package xusu616.vormor.scantranslate.vocab

import java.security.MessageDigest
import java.util.Locale

data class ImportedWord(
    val word: String,
    val meaning: String,
    val questions: List<ImportedQuestion> = emptyList()
)

data class ImportedQuestion(
    val prompt: String,
    val choices: List<String>,
    val answerIndex: Int,
    val explanation: String = ""
)

data class ImportBatch(val title: String, val words: List<ImportedWord>)

data class VocabImportResult(
    val addedWords: Int,
    val retainedWords: Int,
    val addedQuestions: Int,
    val duplicateQuestions: Int,
    val libraryId: Long = 0
)

/** Validate external import data completely before opening its write transaction. */
object VocabImportValidation {
    fun normalize(words: List<ImportedWord>, title: String): ImportBatch {
        require(title.isNotBlank()) { "导入标题不能为空" }
        require('\u0000' !in title) { "导入标题不能包含空字符" }
        require(words.isNotEmpty()) { "没有可导入的单词" }
        val normalized = words.mapIndexed { wordIndex, imported ->
            val word = imported.word.trim()
            require(word.isNotEmpty()) { "第 ${wordIndex + 1} 个单词为空" }
            require('\n' !in word && '\r' !in word && '\u0000' !in word) { "单词不能包含换行或空字符" }
            require('\u0000' !in imported.meaning) { "单词释义不能包含空字符" }
            ImportedWord(word, imported.meaning.trim(), imported.questions.mapIndexed { questionIndex, question ->
                val prompt = question.prompt.trim()
                val choices = question.choices.map(String::trim)
                val location = "“$word”第 ${questionIndex + 1} 题"
                require(prompt.isNotEmpty()) { "$location 没有题目" }
                require(choices.size >= 2) { "$location 至少需要两个选项" }
                require(choices.all(String::isNotEmpty)) { "$location 包含空选项" }
                require(choices.distinct().size == choices.size) { "$location 包含重复选项" }
                require(question.answerIndex in choices.indices) { "$location 正确答案超出选项范围" }
                require('\u0000' !in prompt && choices.none { '\u0000' in it } && '\u0000' !in question.explanation) {
                    "$location 包含空字符"
                }
                ImportedQuestion(prompt, choices, question.answerIndex, question.explanation.trim())
            })
        }
        return ImportBatch(title.trim(), normalized)
    }

    fun wordKey(word: String): String = word.lowercase(Locale.ROOT)

    /** Length prefixes preserve option boundaries without depending on JSON formatting. */
    fun questionHash(question: ImportedQuestion): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun field(value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            digest.update("${bytes.size}:".toByteArray(Charsets.US_ASCII))
            digest.update(bytes)
        }
        field("vocab-question-v1")
        field(question.prompt)
        field(question.choices.size.toString())
        question.choices.forEach(::field)
        field(question.answerIndex.toString())
        field(question.explanation)
        val bytes = digest.digest()
        val hexadecimal = "0123456789abcdef"
        return buildString(bytes.size * 2) {
            for (byte in bytes) {
                val value = byte.toInt() and 255
                append(hexadecimal[value ushr 4])
                append(hexadecimal[value and 15])
            }
        }
    }
}
