package xusu616.vormor.scantranslate.vocab

import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.InterruptedIOException
import java.io.Reader
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale

class VocabularyImportException(message: String) : Exception(message)

/** Reads source files only. It never writes a vocabulary entry or sends a network request. */
object VocabularyImportParser {
    const val MAX_FILE_BYTES = 16 * 1024 * 1024
    const val MAX_WORDS = 50_000
    const val MAX_QUESTIONS = 200_000
    const val MAX_QUESTIONS_PER_WORD = 100
    private const val MAX_FIELD_LENGTH = 8192

    fun parse(input: InputStream, sourceName: String): ImportBatch {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        try {
            val cursor = Cursor(InputStreamReader(LimitedInput(input), decoder).buffered())
            if (cursor.peek() == '\uFEFF'.code) cursor.take()
            val name = sourceName.substringAfterLast('/').substringAfterLast('\\')
            val title = name.substringBeforeLast('.', name).trim().take(256).ifEmpty { "导入词表" }
            return when (sourceName.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
                "csv" -> parseDelimited(cursor, ',', title)
                "tsv" -> parseDelimited(cursor, '\t', title)
                "json" -> JsonParser(cursor).parse(title)
                else -> {
                    cursor.skipWhitespace()
                    if (cursor.peek() == '{'.code || cursor.peek() == '['.code) JsonParser(cursor).parse(title)
                    else if (name.substringAfterLast('.', "").lowercase(Locale.ROOT) == "txt") parseDelimited(cursor, '\t', title)
                    else cursor.fail("请选择 .json、.csv、.tsv 或 .txt 文件")
                }
            }
        } catch (failure: CharacterCodingException) {
            throw VocabularyImportException("文件不是有效的 UTF-8，请先转换编码后再导入")
        }
    }

    private fun parseDelimited(cursor: Cursor, delimiter: Char, title: String): ImportBatch {
        var header: List<String>? = null
        var wordColumn = -1
        var meaningColumn = -1
        val words = ArrayList<ImportedWord>()
        while (cursor.peek() != -1) {
            val rowLine = cursor.line
            val row = readRow(cursor, delimiter)
            if (row.size == 1 && row[0].isBlank()) continue
            if (header == null) {
                header = row.map { it.trim().lowercase(Locale.ROOT) }
                if (header.size != 2 || header.toSet() != setOf("word", "meaning")) {
                    cursor.fail("第 $rowLine 行：表头必须包含 word 和 meaning 两列")
                }
                wordColumn = header.indexOf("word")
                meaningColumn = header.indexOf("meaning")
                continue
            }
            if (row.size != header.size) cursor.fail("第 $rowLine 行：应有 ${header.size} 列，实际 ${row.size} 列")
            val context = "第 $rowLine 行"
            val word = checkedWord(row[wordColumn], context)
            val meaning = checkedText(row[meaningColumn], "释义", 8192, context)
            if (words.size == MAX_WORDS) cursor.fail("第 $rowLine 行：词条超过 $MAX_WORDS 条")
            words.add(ImportedWord(word, meaning, emptyList()))
        }
        if (header == null || words.isEmpty()) cursor.fail("文件没有可导入的词条")
        return ImportBatch(title, words)
    }

    private fun readRow(cursor: Cursor, delimiter: Char): List<String> {
        val fields = ArrayList<String>(2)
        while (true) {
            val value = StringBuilder()
            if (cursor.peek() == '"'.code) {
                cursor.take()
                while (true) {
                    when (val next = cursor.take()) {
                        -1 -> cursor.fail("带引号字段没有结束引号")
                        '"'.code -> {
                            if (cursor.peek() == '"'.code) { cursor.take(); appendField(value, '"', cursor) }
                            else break
                        }
                        else -> appendField(value, next.toChar(), cursor)
                    }
                }
                val next = cursor.peek()
                if (next != -1 && next != delimiter.code && next != '\r'.code && next != '\n'.code) {
                    cursor.fail("结束引号后只能是分隔符或换行")
                }
            } else {
                while (cursor.peek() != -1 && cursor.peek() != delimiter.code && cursor.peek() != '\r'.code && cursor.peek() != '\n'.code) {
                    val next = cursor.take().toChar()
                    if (next == '"') cursor.fail("字段中的引号必须使用完整的带引号字段")
                    appendField(value, next, cursor)
                }
            }
            fields.add(value.toString())
            if (fields.size > 2) cursor.fail("表格只能包含 word、meaning 两列")
            when (cursor.peek()) {
                delimiter.code -> cursor.take()
                '\r'.code -> { cursor.take(); if (cursor.peek() == '\n'.code) cursor.take(); return fields }
                '\n'.code -> { cursor.take(); return fields }
                -1 -> return fields
            }
        }
    }

    private fun appendField(value: StringBuilder, character: Char, cursor: Cursor) {
        if (value.length == MAX_FIELD_LENGTH) cursor.fail("字段长度超过 $MAX_FIELD_LENGTH 个字符")
        if (character == '\u0000') cursor.fail("字段不能包含空字符")
        value.append(character)
    }

    private fun checkedWord(value: String, context: String): String {
        val clean = checkedText(value, "单词", 128, context)
        if (clean.isEmpty()) throw VocabularyImportException("$context：单词不能为空")
        if (clean.any { it.isISOControl() }) throw VocabularyImportException("$context：单词不能包含换行或控制字符")
        return clean
    }

    private fun checkedText(value: String, field: String, limit: Int, context: String): String {
        val clean = value.trim()
        if (value.length > limit) throw VocabularyImportException("$context：$field 超过 $limit 个字符")
        if (value.indexOf('\u0000') >= 0) throw VocabularyImportException("$context：$field 不能包含空字符")
        return clean
    }

    private class JsonParser(private val cursor: Cursor) {
        private var totalQuestions = 0

        fun parse(defaultTitle: String): ImportBatch {
            cursor.skipWhitespace()
            var title = defaultTitle
            var words: List<ImportedWord>? = null
            if (cursor.peek() == '['.code) words = readQuestionBank()
            else readObject("根对象") { key ->
                when (key) {
                    "title" -> title = checkedText(readString(), "标题", 256, "根对象").ifEmpty { defaultTitle }
                    "words" -> {
                        if (words != null) cursor.fail("根对象只能包含 words 或 questions 中的一种")
                        words = readWords()
                    }
                    "questions" -> {
                        if (words != null) cursor.fail("根对象只能包含 words 或 questions 中的一种")
                        words = readQuestionBank()
                    }
                    else -> cursor.fail("根对象包含未知字段 '$key'")
                }
            }
            cursor.skipWhitespace()
            if (cursor.peek() != -1) cursor.fail("JSON 结尾存在多余内容")
            val parsed = words ?: cursor.fail("根对象缺少 words 或 questions 数组")
            if (parsed.isEmpty()) cursor.fail("文件没有可导入的词条")
            return ImportBatch(title, parsed)
        }

        private fun readWords(): List<ImportedWord> {
            val words = ArrayList<ImportedWord>()
            readArray("words") { index ->
                if (index >= MAX_WORDS) cursor.fail("词条超过 $MAX_WORDS 条")
                val context = "第 ${index + 1} 个词条"
                var word: String? = null
                var meaning = ""
                var questions = emptyList<ImportedQuestion>()
                readObject(context) { key ->
                    when (key) {
                        "word" -> word = checkedWord(readString(), context)
                        "meaning" -> meaning = checkedText(readString(), "释义", 8192, context)
                        "questions" -> {
                            val items = ArrayList<ImportedQuestion>()
                            readArray("$context 的 questions") { questionIndex ->
                                if (questionIndex >= MAX_QUESTIONS_PER_WORD) cursor.fail("$context：题目超过 $MAX_QUESTIONS_PER_WORD 道")
                                items.add(readQuestion("$context 第 ${questionIndex + 1} 道题", false).question)
                            }
                            questions = items
                        }
                        else -> cursor.fail("$context 包含未知字段 '$key'")
                    }
                }
                words.add(ImportedWord(word ?: cursor.fail("$context 缺少 word 字段"), meaning, questions))
            }
            return words
        }

        private fun readQuestionBank(): List<ImportedWord> {
            val words = LinkedHashMap<String, ImportedWord>()
            readArray("questions") { index ->
                val context = "第 ${index + 1} 道题"
                val item = readQuestion(context, true)
                val word = item.word ?: cursor.fail("$context 缺少 word 字段")
                val key = word.lowercase(Locale.ROOT)
                val existing = words[key]
                if (existing == null) {
                    if (words.size == MAX_WORDS) cursor.fail("$context：不同单词超过 $MAX_WORDS 条")
                    words[key] = ImportedWord(word, item.meaning, listOf(item.question))
                } else {
                    if (existing.questions.size == MAX_QUESTIONS_PER_WORD) cursor.fail("$context：单词 '$word' 的题目超过 $MAX_QUESTIONS_PER_WORD 道")
                    words[key] = existing.copy(questions = existing.questions + item.question)
                }
            }
            return words.values.toList()
        }

        private data class QuestionItem(val word: String?, val meaning: String, val question: ImportedQuestion)

        private fun readQuestion(context: String, standalone: Boolean): QuestionItem {
            if (totalQuestions == MAX_QUESTIONS) cursor.fail("$context：题目总数超过 $MAX_QUESTIONS 道")
            totalQuestions++
            var word: String? = null
            var meaning = ""
            var prompt: String? = null
            var choices: List<String>? = null
            var answerIndex: Int? = null
            var explanation = ""
            readObject(context) { key ->
                when (key) {
                    "word" -> if (standalone) word = checkedWord(readString(), context) else cursor.fail("$context：题目内无需重复 word 字段")
                    "meaning" -> if (standalone) meaning = checkedText(readString(), "释义", 8192, context) else cursor.fail("$context：题目内无需重复 meaning 字段")
                    "prompt" -> prompt = checkedText(readString(), "题干", 4096, context)
                    "choices" -> {
                        val items = ArrayList<String>()
                        readArray("$context 的 choices") { index ->
                            if (index >= 8) cursor.fail("$context：最多支持 8 个选项")
                            val text = checkedText(readString(), "选项 ${index + 1}", 2048, context)
                            if (text.isEmpty()) cursor.fail("$context：选项 ${index + 1} 不能为空")
                            items.add(text)
                        }
                        choices = items
                    }
                    "answerIndex" -> answerIndex = readInteger(context)
                    "explanation" -> explanation = checkedText(readString(), "解析", 8192, context)
                    else -> cursor.fail("$context 包含未知字段 '$key'")
                }
            }
            val cleanPrompt = prompt ?: cursor.fail("$context 缺少 prompt 字段")
            if (cleanPrompt.isEmpty()) cursor.fail("$context：题干不能为空")
            val cleanChoices = choices ?: cursor.fail("$context 缺少 choices 字段")
            if (cleanChoices.size < 2) cursor.fail("$context：至少需要 2 个选项")
            if (cleanChoices.distinct().size != cleanChoices.size) cursor.fail("$context：选项不能重复")
            val answer = answerIndex ?: cursor.fail("$context 缺少 answerIndex 字段")
            if (answer !in cleanChoices.indices) cursor.fail("$context：answerIndex 必须为 0 到 ${cleanChoices.lastIndex} 的整数（从 0 开始）")
            return QuestionItem(word, meaning, ImportedQuestion(cleanPrompt, cleanChoices, answer, explanation))
        }

        private fun readObject(context: String, member: (String) -> Unit) {
            cursor.expect('{')
            cursor.skipWhitespace()
            if (cursor.peek() == '}'.code) { cursor.take(); return }
            val keys = HashSet<String>()
            while (true) {
                val key = readString()
                if (!keys.add(key)) cursor.fail("$context 的字段 '$key' 重复")
                cursor.expect(':')
                member(key)
                cursor.skipWhitespace()
                if (cursor.peek() == '}'.code) { cursor.take(); return }
                cursor.expect(',')
            }
        }

        private fun readArray(context: String, item: (Int) -> Unit) {
            cursor.expect('[')
            cursor.skipWhitespace()
            if (cursor.peek() == ']'.code) { cursor.take(); return }
            var index = 0
            while (true) {
                item(index++)
                cursor.skipWhitespace()
                if (cursor.peek() == ']'.code) { cursor.take(); return }
                if (cursor.peek() != ','.code) cursor.fail("$context：数组元素之间缺少逗号")
                cursor.take()
                cursor.skipWhitespace()
                if (cursor.peek() == ']'.code) cursor.fail("$context：末尾不能有多余逗号")
            }
        }

        private fun readString(): String {
            cursor.expect('"')
            val result = StringBuilder()
            while (true) {
                when (val next = cursor.take()) {
                    -1 -> cursor.fail("字符串没有结束引号")
                    '"'.code -> {
                        validateSurrogates(result)
                        return result.toString()
                    }
                    '\\'.code -> {
                        val character = when (cursor.take()) {
                            '"'.code -> '"'
                            '\\'.code -> '\\'
                            '/'.code -> '/'
                            'b'.code -> '\b'
                            'f'.code -> '\u000C'
                            'n'.code -> '\n'
                            'r'.code -> '\r'
                            't'.code -> '\t'
                            'u'.code -> {
                                var code = 0
                                repeat(4) {
                                    val character = cursor.take()
                                    val digit = when (character) {
                                        in '0'.code..'9'.code -> character - '0'.code
                                        in 'a'.code..'f'.code -> character - 'a'.code + 10
                                        in 'A'.code..'F'.code -> character - 'A'.code + 10
                                        else -> cursor.fail("Unicode 转义必须包含 4 位 ASCII 十六进制数字")
                                    }
                                    code = code * 16 + digit
                                }
                                code.toChar()
                            }
                            else -> cursor.fail("无效的 JSON 字符串转义")
                        }
                        appendField(result, character, cursor)
                    }
                    else -> {
                        if (next < 32) cursor.fail("JSON 字符串中的控制字符必须转义")
                        appendField(result, next.toChar(), cursor)
                    }
                }
            }
        }

        private fun validateSurrogates(value: CharSequence) {
            var index = 0
            while (index < value.length) {
                val current = value[index]
                if (Character.isHighSurrogate(current)) {
                    if (index + 1 == value.length || !Character.isLowSurrogate(value[index + 1])) cursor.fail("Unicode 字符缺少低位代理")
                    index += 2
                } else {
                    if (Character.isLowSurrogate(current)) cursor.fail("Unicode 字符缺少高位代理")
                    index++
                }
            }
        }

        private fun readInteger(context: String): Int {
            cursor.skipWhitespace()
            val value = StringBuilder()
            if (cursor.peek() == '-'.code) value.append(cursor.take().toChar())
            if (cursor.peek() !in '0'.code..'9'.code) cursor.fail("$context：answerIndex 必须是整数")
            if (cursor.peek() == '0'.code) value.append(cursor.take().toChar())
            else while (cursor.peek() in '0'.code..'9'.code) {
                if (value.length == 11) cursor.fail("$context：answerIndex 超出整数范围")
                value.append(cursor.take().toChar())
            }
            val next = cursor.peek()
            if (next in '0'.code..'9'.code || next == '.'.code || next == 'e'.code || next == 'E'.code) {
                cursor.fail("$context：answerIndex 必须是没有前导零的整数")
            }
            return value.toString().toIntOrNull() ?: cursor.fail("$context：answerIndex 超出整数范围")
        }
    }

    private class LimitedInput(input: InputStream) : FilterInputStream(input) {
        private var count = 0L

        override fun read(): Int {
            checkCancelled()
            val value = super.read()
            if (value != -1) addBytes(1)
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            checkCancelled()
            val read = `in`.read(buffer, offset, length)
            if (read > 0) addBytes(read)
            return read
        }

        private fun addBytes(read: Int) {
            count += read
            if (count > MAX_FILE_BYTES) throw VocabularyImportException("文件超过 16 MiB，未导入任何词条")
        }
    }

    private fun checkCancelled() {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("已取消解析")
    }

    private class Cursor(private val reader: Reader) {
        var line = 1
            private set
        private var column = 1
        private var lookahead = -2
        private var previousWasCarriageReturn = false

        fun peek(): Int {
            checkCancelled()
            if (lookahead == -2) lookahead = reader.read()
            return lookahead
        }

        fun take(): Int {
            val value = peek()
            lookahead = -2
            if (value == '\r'.code) { line++; column = 1 }
            else if (value == '\n'.code) { if (!previousWasCarriageReturn) line++; column = 1 }
            else if (value != -1) column++
            previousWasCarriageReturn = value == '\r'.code
            return value
        }

        fun skipWhitespace() {
            while (peek() == ' '.code || peek() == '\t'.code || peek() == '\r'.code || peek() == '\n'.code) take()
        }

        fun expect(character: Char) {
            skipWhitespace()
            if (take() != character.code) fail("预期 '$character'")
        }

        fun fail(message: String): Nothing = throw VocabularyImportException("第 $line 行、第 $column 列：$message")
    }
}
