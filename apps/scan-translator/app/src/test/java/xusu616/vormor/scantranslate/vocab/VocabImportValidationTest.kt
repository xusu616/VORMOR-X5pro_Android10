package xusu616.vormor.scantranslate.vocab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class VocabImportValidationTest {
    private val question = ImportedQuestion("解释?", listOf("a", "b"), 1, "解析")

    @Test fun trimsExternalFieldsBeforeStableHashing() {
        val imported = ImportedWord(" WORD ", " 释义 ", listOf(question.copy(prompt = " 解释? ")))
        val batch = VocabImportValidation.normalize(listOf(imported), " 标题 ")
        assertEquals("标题", batch.title)
        assertEquals("WORD", batch.words.single().word)
        assertEquals("释义", batch.words.single().meaning)
        assertEquals(VocabImportValidation.questionHash(question),
            VocabImportValidation.questionHash(batch.words.single().questions.single()))
    }

    @Test fun optionBoundariesAndCorrectIndexArePartOfTheHash() {
        val original = ImportedQuestion("p", listOf("ab", "c"), 0)
        assertNotEquals(VocabImportValidation.questionHash(original),
            VocabImportValidation.questionHash(original.copy(choices = listOf("a", "bc"))))
        assertNotEquals(VocabImportValidation.questionHash(original),
            VocabImportValidation.questionHash(original.copy(answerIndex = 1)))
    }

    @Test(expected = IllegalArgumentException::class) fun invalidAnswerInTheLastWordRejectsTheWholeBatch() {
        VocabImportValidation.normalize(listOf(
            ImportedWord("first", ""), ImportedWord("second", "", listOf(question.copy(answerIndex = 2)))
        ), "测试")
    }

    @Test(expected = IllegalArgumentException::class) fun duplicateOptionsAfterTrimmingAreRejected() {
        VocabImportValidation.normalize(listOf(ImportedWord("word", "", listOf(question.copy(choices = listOf("a", " a "))))), "测试")
    }

    @Test(expected = IllegalArgumentException::class) fun emptyChoiceIsRejected() {
        VocabImportValidation.normalize(listOf(ImportedWord("word", "", listOf(question.copy(choices = listOf("a", " "))))), "测试")
    }

    @Test fun wordListsCanHaveNoQuestionsAndNoMeaning() {
        val imported = ImportedWord("Word", "")
        assertEquals(imported, VocabImportValidation.normalize(listOf(imported), "CSV").words.single())
        assertEquals("word", VocabImportValidation.wordKey(imported.word))
    }
}
