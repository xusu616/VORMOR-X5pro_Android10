package xusu616.vormor.scantranslate.vocab

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.StringWriter
import java.io.Writer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VocabularyExportTest {
    @Test fun twoColumnsCanBeImportedAgainAsTxt() {
        val text = export(sequenceOf(entry("review", "复习"), entry("forgotten", "忘记过的😀词语")))
        val imported = parse(text)
        assertEquals(listOf("review", "forgotten"), imported.words.map { it.word })
        assertEquals(listOf("复习", "忘记过的😀词语"), imported.words.map { it.meaning })
    }

    @Test fun jsonInTxtKeepsItsExistingDetectionBehavior() {
        val imported = parse("""{"words":[{"word":"review","meaning":"复习"}]}""")
        assertEquals("review", imported.words.single().word)
        assertEquals("复习", imported.words.single().meaning)
    }

    @Test fun txtUsesTabSeparatedHeaderAndOnePhysicalLinePerNormalWord() {
        val text = export(sequenceOf(entry("review", "n. 复习\r\nv. 回顾\n最后一行\t备注")))
        assertEquals("word\tmeaning\nreview\tn. 复习 v. 回顾 最后一行 备注\n", text)
        assertEquals("n. 复习 v. 回顾 最后一行 备注", parse(text).words.single().meaning)
    }

    @Test fun quotesInWordsAndMeaningsDoNotBreakColumns() {
        val text = export(sequenceOf(entry("say\"go", "说\"去\"\n第二行")))
        assertEquals("word\tmeaning\n\"say\"\"go\"\t\"说\"\"去\"\" 第二行\"\n", text)
        val word = parse(text).words.single()
        assertEquals("say\"go", word.word)
        assertEquals("说\"去\" 第二行", word.meaning)
    }

    @Test fun emptyMeaningRemainsAValidEmptyColumn() {
        val imported = parse(export(sequenceOf(entry("review", ""))))
        assertEquals("", imported.words.single().meaning)
    }

    @Test fun emptySelectionReturnsZeroForCallerToAvoidPublishingAnEmptyFile() {
        val output = StringWriter()
        assertEquals(0, VocabularyExport.write(output, emptySequence()))
        assertEquals("word\tmeaning\n", output.toString())
    }

    @Test fun callerOwnsFlushingAndClosingWriter() {
        val output = TrackingWriter()
        assertEquals(1, VocabularyExport.write(output, sequenceOf(entry("review", "复习"))))
        assertFalse(output.closed)
        assertFalse(output.flushed)
    }

    @Test fun ioFailureIsPropagatedRatherThanReportingExportSuccess() {
        val expected = IOException("Storage is full")
        val output = object : Writer() {
            override fun write(buffer: CharArray, offset: Int, length: Int) { throw expected }
            override fun flush() = Unit
            override fun close() = Unit
        }
        try {
            VocabularyExport.write(output, sequenceOf(entry("review", "复习")))
            org.junit.Assert.fail("An incomplete export must not report a count")
        } catch (actual: IOException) {
            assertTrue(expected === actual)
        }
    }

    @Test fun entriesAreWrittenBeforeTheNextSourceRecordIsRequested() {
        val output = StringWriter()
        val source = sequence {
            yield(entry("first", "第一条"))
            assertTrue(output.toString().contains("first\t第一条\n"))
            yield(entry("second", "第二条"))
        }
        assertEquals(2, VocabularyExport.write(output, source))
    }

    @Test fun exportingPreservesSourceEntriesAndTheirReviewProgress() {
        val source = entry("review", "原释义\n第二行").copy(reviewCount = 3, lapseCount = 2, dueAtMs = 9000, intervalDays = 7)
        val before = source.copy()
        export(sequenceOf(source))
        assertEquals(before, source)
        assertEquals(3, source.reviewCount)
        assertEquals(2, source.lapseCount)
    }

    @Test fun oneRecordForAWordWhichWasBothReviewedAndForgotten() {
        val word = entry("review", "复习").copy(reviewCount = 3, lapseCount = 2)
        val output = StringWriter()
        assertEquals(1, VocabularyExport.write(output, sequenceOf(word)))
        assertEquals(1, parse(output.toString()).words.size)
    }

    private fun export(source: Sequence<VocabEntry>): String {
        val output = StringWriter()
        VocabularyExport.write(output, source)
        return output.toString()
    }

    private fun parse(text: String): ImportBatch = VocabularyImportParser.parse(
        ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)), "我的词典.txt"
    )

    private fun entry(word: String, meaning: String) = VocabEntry(1, word, meaning, 1000, 1000, 0, 0, 0)

    private class TrackingWriter : StringWriter() {
        var closed = false
        var flushed = false
        override fun close() { closed = true; super.close() }
        override fun flush() { flushed = true; super.flush() }
    }
}
