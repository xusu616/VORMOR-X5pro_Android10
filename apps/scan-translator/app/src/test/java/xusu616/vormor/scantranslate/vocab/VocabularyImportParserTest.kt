package xusu616.vormor.scantranslate.vocab

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.InterruptedIOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class VocabularyImportParserTest {
    @Test fun jsonReadsWordsMeaningsAndQuestionAnswers() {
        val batch = parse("""
            {
              "title": "初中词表",
              "words": [{
                "word": " cancel ",
                "meaning": " 取消 ",
                "questions": [{
                  "prompt": "cancel 的意思是？",
                  "choices": ["取消", "继续"],
                  "answerIndex": 0,
                  "explanation": "取消计划"
                }]
              }]
            }
        """)
        assertEquals("初中词表", batch.title)
        assertEquals("cancel", batch.words.single().word)
        assertEquals("取消", batch.words.single().meaning)
        assertEquals(0, batch.words.single().questions.single().answerIndex)
        assertEquals(listOf("取消", "继续"), batch.words.single().questions.single().choices)
    }

    @Test fun standaloneQuestionBankGroupsWordsAndKeepsFirstMeaning() {
        val batch = parse("""
            {"title":"六级题库","questions":[
              {"word":"Cancel","meaning":"原释义","prompt":"题一","choices":["a","b"],"answerIndex":1},
              {"word":"cancel","meaning":"后释义","prompt":"题二","choices":["c","d"],"answerIndex":0}
            ]}
        """)
        assertEquals("六级题库", batch.title)
        assertEquals(1, batch.words.size)
        assertEquals("原释义", batch.words.single().meaning)
        assertEquals(2, batch.words.single().questions.size)
    }

    @Test fun standaloneRootArrayUsesFilenameTitle() {
        val batch = parse("""[{"word":"go","prompt":"题目","choices":["去","来"],"answerIndex":0}]""", "/sdcard/高中.json")
        assertEquals("高中", batch.title)
        assertEquals("go", batch.words.single().word)
    }

    @Test fun duplicateWordsRemainInBatchForAtomicStoreDeduplication() {
        val batch = parse("""{"words":[{"word":"Go","meaning":"去"},{"word":"go","meaning":"前进"}]}""")
        assertEquals(listOf("去", "前进"), batch.words.map { it.meaning })
    }

    @Test fun csvSupportsBomQuotedCommaQuoteAndMultilineMeaning() {
        val batch = parse("\uFEFFword,meaning\r\ncancel,\"取消,计划\"\r\ngo,\"说\"\"去\"\"\n第二行\"\r\n", "小学.csv")
        assertEquals("小学", batch.title)
        assertEquals(2, batch.words.size)
        assertEquals("取消,计划", batch.words[0].meaning)
        assertEquals("说\"去\"\n第二行", batch.words[1].meaning)
    }

    @Test fun tsvSupportsReorderedHeaderAndEmptyMeaning() {
        val batch = parse("\nmeaning\tword\n取消\tcancel\n\tgo\n", "初中.tsv")
        assertEquals(listOf("cancel", "go"), batch.words.map { it.word })
        assertEquals("", batch.words.last().meaning)
    }

    @Test fun jsonCanBeDetectedWithoutExtension() {
        assertEquals("go", parse(" \n{\"words\":[{\"word\":\"go\"}]}", "document").words.single().word)
    }

    @Test fun jsonSupportsEscapedUnicodeSurrogatePairs() {
        val batch = parse("""{"words":[{"word":"go","meaning":"\u4E2D\u6587\uD83D\uDE00"}]}""")
        assertEquals("中文😀", batch.words.single().meaning)
    }

    @Test fun csvErrorIncludesSourceLine() {
        val error = rejected("word,meaning\ncancel,取消\nbad,一,二\n", "words.csv")
        assertTrue(error.message.orEmpty().contains("第 3 行"))
    }

    @Test fun jsonQuestionErrorIncludesWordAndQuestionPositions() {
        val error = rejected("""
            {"words":[{"word":"go","questions":[
              {"prompt":"题一","choices":["a","b"],"answerIndex":0},
              {"prompt":"题二","choices":["a","b"],"answerIndex":2}
            ]}]}
        """)
        assertTrue(error.message.orEmpty().contains("第 1 个词条 第 2 道题"))
        assertTrue(error.message.orEmpty().contains("从 0 开始"))
    }

    @Test fun invalidDataIsRejectedRatherThanSilentlySkippingRows() {
        rejected("word,meaning\n,空词\n", "words.csv")
        rejected("word,meaning\nword,\"未结束\n", "words.csv")
        rejected("word,meaning\nword,\"结束\"垃圾\n", "words.csv")
        rejected("word,other\nword,含义\n", "words.csv")
        rejected("""{"words":[{"word":"go","word":"run"}]}""")
        rejected("""{"words":[{"word":"go",}]}""")
        rejected("""{"words":[{"word":"go"}]} extra""")
        rejected("""{"words":[{"word":"go","meaning":"\uD800"}]}""")
        rejected("""{"words":[{"word":"go","meaning":"\uＦＦＦＦ"}]}""")
        rejected("""{"words":[{"word":"go","meaning":"\u0000"}]}""")
        rejected("""{"words":[{"word":"go"}],"questions":[]}""")
        rejected("""{"words":[{"word":"go","questions":[{"prompt":"题","choices":["同","同"],"answerIndex":0}]}]}""")
    }

    @Test fun answerIndexMustBeZeroBasedInteger() {
        listOf("-1", "0.0", "01", "1e0", "2147483648", "\"0\"", "null").forEach { answer ->
            rejected("""{"questions":[{"word":"go","prompt":"题","choices":["a","b"],"answerIndex":""" + answer + "}]}")
        }
    }

    @Test fun emptyFilesAndEmptyLibrariesAreRejected() {
        rejected("", "words.csv")
        rejected("word,meaning\n", "words.csv")
        rejected("""{"words":[]}""")
        rejected("""[]""")
        rejected("""{}""")
    }

    @Test fun fieldsAndQuestionCountsAreBoundedBeforePreview() {
        val wordError = rejected("""{"words":[{"word":"""" + "x".repeat(129) + "\"}]}")
        assertTrue(wordError.message.orEmpty().contains("128"))
        val fieldError = rejected("word,meaning\nword," + "x".repeat(8193), "words.csv")
        assertTrue(fieldError.message.orEmpty().contains("8192"))
        val questions = List(101) { """{"prompt":"题","choices":["a","b"],"answerIndex":0}""" }.joinToString(",")
        val questionError = rejected("""{"words":[{"word":"go","questions":[""" + questions + "]}]}")
        assertTrue(questionError.message.orEmpty().contains("100"))
    }

    @Test fun wordCountLimitAppliesEvenToRepeatedRows() {
        val csv = buildString {
            append("word,meaning\n")
            repeat(VocabularyImportParser.MAX_WORDS + 1) { append("word,释义\n") }
        }
        val error = rejected(csv, "words.csv")
        assertTrue(error.message.orEmpty().contains("50000"))
    }

    @Test fun invalidUtf8IsRejectedWithoutEncodingFallback() {
        val bytes = byteArrayOf(0xC3.toByte(), 0x28)
        try {
            VocabularyImportParser.parse(ByteArrayInputStream(bytes), "words.json")
            fail("Malformed UTF-8 should be rejected")
        } catch (expected: VocabularyImportException) {
            assertTrue(expected.message.orEmpty().contains("UTF-8"))
        }
    }

    @Test fun byteLimitAlsoAppliesToWhitespaceWithoutLargeAllocations() {
        val stream = object : InputStream() {
            private var remaining = VocabularyImportParser.MAX_FILE_BYTES + 1
            override fun read(): Int = if (remaining-- > 0) ' '.code else -1
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (remaining <= 0) return -1
                val count = minOf(remaining, length)
                buffer.fill(' '.code.toByte(), offset, offset + count)
                remaining -= count
                return count
            }
        }
        try {
            VocabularyImportParser.parse(stream, "words.json")
            fail("Oversized file should be rejected")
        } catch (expected: VocabularyImportException) {
            assertTrue(expected.message.orEmpty().contains("16 MiB"))
        }
    }

    @Test fun cancellationStopsBeforeParsingAndDoesNotCloseCallersStream() {
        val stream = TrackingInput("""{"words":[{"word":"go"}]}""".toByteArray())
        Thread.currentThread().interrupt()
        try {
            VocabularyImportParser.parse(stream, "words.json")
            fail("Cancelled parser should stop")
        } catch (expected: InterruptedIOException) {
            assertFalse(stream.closed)
        } finally { Thread.interrupted() }
    }

    @Test fun successfulParserLeavesStreamOwnershipWithCaller() {
        val stream = TrackingInput("""{"words":[{"word":"go"}]}""".toByteArray())
        VocabularyImportParser.parse(stream, "words.json")
        assertFalse(stream.closed)
    }

    private class TrackingInput(bytes: ByteArray) : ByteArrayInputStream(bytes) {
        var closed = false
        override fun close() { closed = true; super.close() }
    }

    private fun parse(text: String, name: String = "词表.json"): ImportBatch =
        VocabularyImportParser.parse(ByteArrayInputStream(text.trimIndent().toByteArray(Charsets.UTF_8)), name)

    private fun rejected(text: String, name: String = "词表.json"): VocabularyImportException {
        try {
            parse(text, name)
            fail("Invalid source should be rejected")
        } catch (expected: VocabularyImportException) { return expected }
        error("JUnit fail must throw")
    }
}
