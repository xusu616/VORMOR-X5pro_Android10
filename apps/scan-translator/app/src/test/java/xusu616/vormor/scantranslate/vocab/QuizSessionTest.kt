package xusu616.vormor.scantranslate.vocab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuizSessionTest {
    private fun item(id: Long, expectedCount: Int = 0): QuizReviewItem {
        val entry = VocabEntry(id, "word$id", "释义", 1, 1, 0, expectedCount, 0)
        val question = VocabQuestion(id * 10, id, "请选择", listOf("错误", "正确"), 1, "解释", "测试题库")
        return QuizReviewItem(entry, question)
    }

    @Test fun correctAnswerGradesGoodAndWrongAnswerGradesAgain() {
        val correct = QuizSession(listOf(item(1)))
        correct.selectAnswer(1)
        assertEquals(ReviewRating.GOOD, correct.rating)
        val wrong = QuizSession(listOf(item(1)))
        wrong.selectAnswer(0)
        assertEquals(ReviewRating.AGAIN, wrong.rating)
    }

    @Test fun aWordIsCommittedOnceAndTheNextQuestionStartsUnanswered() {
        val session = QuizSession(listOf(item(1), item(2)))
        session.selectAnswer(1); session.markAnswerSaved(1); session.advance()
        assertEquals(1, session.completed)
        assertEquals(2L, session.current!!.entry.id)
        assertNull(session.selectedIndex)
        assertFalse(session.answerSaved)
        assertEquals(1, session.remaining)
    }

    @Test(expected = IllegalStateException::class) fun cannotAdvanceBeforeTheDatabaseCommit() {
        val session = QuizSession(listOf(item(1)))
        session.selectAnswer(1); session.advance()
    }

    @Test(expected = IllegalStateException::class) fun cannotChangeAnAlreadySelectedAnswer() {
        val session = QuizSession(listOf(item(1)))
        session.selectAnswer(0); session.selectAnswer(1)
    }

    @Test(expected = IllegalStateException::class) fun cannotCommitTheSameQuestionTwice() {
        val session = QuizSession(listOf(item(1)))
        session.selectAnswer(1); session.markAnswerSaved(1); session.markAnswerSaved(1)
    }

    @Test(expected = IllegalArgumentException::class) fun cannotQueueTheSameWordTwice() {
        QuizSession(listOf(item(1), item(1)))
    }

    @Test fun restoredUncommittedAnswerKeepsTheOriginalReviewCount() {
        val session = QuizSession(listOf(item(1, 4), item(2)))
        session.selectAnswer(0)
        val restored = QuizSession.restore(listOf(item(1, 5), item(2)), session.snapshot())
        assertEquals(4, restored.current!!.expectedReviewCount)
        assertEquals(0, restored.selectedIndex)
        assertFalse(restored.answerSaved)
        assertEquals(ReviewRating.AGAIN, restored.rating)
    }

    @Test fun committedFeedbackSurvivesRecreationWithoutAnotherGrade() {
        val session = QuizSession(listOf(item(1)))
        session.selectAnswer(1); session.markAnswerSaved(1)
        val restored = QuizSession.restore(listOf(item(1, 1)), session.snapshot())
        assertTrue(restored.answerSaved)
        restored.advance()
        assertNull(restored.current)
        assertEquals(1, restored.completed)
    }

    @Test fun deletingTheCurrentQuestionDoesNotApplyItsAnswerToTheNextWord() {
        val session = QuizSession(listOf(item(1), item(2)))
        session.selectAnswer(0)
        val restored = QuizSession.restore(listOf(item(2)), session.snapshot())
        assertEquals(2L, restored.current!!.entry.id)
        assertNull(restored.selectedIndex)
        assertFalse(restored.answerSaved)
    }

    @Test fun finishingTheRoundDoesNotRequeueWrongAnswers() {
        val session = QuizSession(listOf(item(1)))
        session.selectAnswer(0); session.markAnswerSaved(1); session.advance()
        assertNull(session.current)
        assertEquals(0, session.remaining)
        assertEquals(1, session.completed)
    }
}
