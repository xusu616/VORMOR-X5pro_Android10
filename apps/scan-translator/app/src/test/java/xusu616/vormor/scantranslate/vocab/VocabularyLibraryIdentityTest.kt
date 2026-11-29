package xusu616.vormor.scantranslate.vocab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class VocabularyLibraryIdentityTest {
    private val question = ImportedQuestion("Choose", listOf("yes", "no"), 0, "explanation")
    private val words = listOf(ImportedWord("One", "一", listOf(question)), ImportedWord("Two", "二"))

    @Test fun reorderingAndIdenticalDuplicateRowsKeepTheSameLibrary() {
        assertEquals(VocabularyLibraryIdentity.key(ImportBatch("初中", words)),
            VocabularyLibraryIdentity.key(ImportBatch("初中", words.reversed() + words.first())))
    }

    @Test fun movableFileNameDoesNotParticipateInTheContentIdentity() {
        val first = VocabularyImportParser.parse("{\"title\":\"初中\",\"words\":[{\"word\":\"One\",\"meaning\":\"一\"}]}".byteInputStream(), "first.json")
        val second = VocabularyImportParser.parse("{\"title\":\"初中\",\"words\":[{\"word\":\"One\",\"meaning\":\"一\"}]}".byteInputStream(), "elsewhere.json")
        assertEquals(VocabularyLibraryIdentity.key(first), VocabularyLibraryIdentity.key(second))
    }

    @Test fun overlappingDifferentSourcesHaveDifferentLibraryIdentities() {
        assertNotEquals(VocabularyLibraryIdentity.key(ImportBatch("初中", words)),
            VocabularyLibraryIdentity.key(ImportBatch("高中", words)))
    }

    @Test fun changedMeaningOrQuestionIsANewExplicitFileVersion() {
        val original = VocabularyLibraryIdentity.key(ImportBatch("初中", words))
        assertNotEquals(original, VocabularyLibraryIdentity.key(ImportBatch("初中", listOf(words.first().copy(meaning = "第一"), words.last()))))
        assertNotEquals(original, VocabularyLibraryIdentity.key(ImportBatch("初中", listOf(words.first().copy(questions = listOf(question.copy(answerIndex = 1))), words.last()))))
    }

    @Test fun normalizedWhitespaceAndWordCaseDoNotDuplicateLibraries() {
        assertEquals(VocabularyLibraryIdentity.key(ImportBatch("初中", words)), VocabularyLibraryIdentity.key(
            ImportBatch(" 初中 ", listOf(ImportedWord(" one ", " 一 ", listOf(question)), ImportedWord("two", "二")))))
    }
}
