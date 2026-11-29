package xusu616.vormor.scantranslate.vocab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StudySessionTest {
    private fun entry(id: Long, due: Long = 10, created: Long = 1) = VocabEntry(id, "word$id", "释义$id", created, due, 0, 0, 0)

    @Test fun sessionOrdersByDueThenCreationThenId() {
        val session = StudySession(listOf(entry(3, 20), entry(2, 10, 2), entry(4, 10, 1), entry(1, 10, 1)))
        val order = mutableListOf<Long>()
        while (session.current != null) {
            val id = session.current!!.id
            order.add(id); session.revealAnswer(); session.completeCurrent(id)
        }
        assertEquals(listOf(1L, 4L, 2L, 3L), order)
        assertEquals(4, session.completed)
    }

    @Test fun completingCurrentHidesTheNextAnswerAndDoesNotRequeueIt() {
        val session = StudySession(listOf(entry(1), entry(2)))
        assertFalse(session.answerVisible)
        session.revealAnswer(); assertTrue(session.answerVisible)
        session.completeCurrent(1)
        assertEquals(2L, session.current!!.id)
        assertFalse(session.answerVisible)
        assertEquals(1, session.remaining)
    }

    @Test(expected = IllegalStateException::class) fun cannotGradeBeforeRevealingTheAnswer() {
        StudySession(listOf(entry(1))).completeCurrent(1)
    }

    @Test(expected = IllegalStateException::class) fun cannotCompleteADifferentWord() {
        val session = StudySession(listOf(entry(1), entry(2)))
        session.revealAnswer(); session.completeCurrent(2)
    }

    @Test fun finishingAnEmptySessionHasNoCurrentWord() {
        val session = StudySession(emptyList())
        assertNull(session.current)
        assertEquals(0, session.remaining)
        assertEquals(0, session.completed)
    }
}
