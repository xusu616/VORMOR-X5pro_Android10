package xusu616.vormor.scantranslate.vocab

import org.junit.Assert.assertEquals
import org.junit.Test

class ReviewSchedulerTest {
    private val now = 1_700_000_000_000L
    private fun entry(days: Int = 0, reviews: Int = 0, lapses: Int = 0) =
        VocabEntry(1, "word", "释义", now - 1000, now, days, reviews, lapses)

    @Test fun againSchedulesTenMinutesAndRecordsOneLapse() {
        val next = ReviewScheduler.next(entry(7, 5, 1), ReviewRating.AGAIN, now)
        assertEquals(now + 600_000, next.dueAtMs)
        assertEquals(0, next.intervalDays)
        assertEquals(6, next.reviewCount)
        assertEquals(2, next.lapseCount)
    }

    @Test fun newWordGoodIsDueTomorrow() {
        val next = ReviewScheduler.next(entry(), ReviewRating.GOOD, now)
        assertEquals(now + ReviewScheduler.DAY_MS, next.dueAtMs)
        assertEquals(1, next.intervalDays)
        assertEquals(1, next.reviewCount)
        assertEquals(0, next.lapseCount)
    }

    @Test fun goodDoublesExistingInterval() {
        val next = ReviewScheduler.next(entry(7), ReviewRating.GOOD, now)
        assertEquals(14, next.intervalDays)
        assertEquals(now + 14 * ReviewScheduler.DAY_MS, next.dueAtMs)
    }

    @Test fun newWordEasyStartsAtThreeDays() {
        val next = ReviewScheduler.next(entry(), ReviewRating.EASY, now)
        assertEquals(3, next.intervalDays)
        assertEquals(now + 3 * ReviewScheduler.DAY_MS, next.dueAtMs)
    }

    @Test fun easyTriplesExistingInterval() {
        assertEquals(21, ReviewScheduler.next(entry(7), ReviewRating.EASY, now).intervalDays)
    }

    @Test fun longIntervalsUseTheDocumentedOneYearMaximum() {
        assertEquals(365, ReviewScheduler.next(entry(300), ReviewRating.GOOD, now).intervalDays)
        assertEquals(365, ReviewScheduler.next(entry(300), ReviewRating.EASY, now).intervalDays)
    }

    @Test fun goodAfterAgainRestartsAtOneDayWithoutAnotherLapse() {
        val again = ReviewScheduler.next(entry(10, 4, 2), ReviewRating.AGAIN, now)
        val forgotten = entry().copy(intervalDays = again.intervalDays, reviewCount = again.reviewCount, lapseCount = again.lapseCount)
        val good = ReviewScheduler.next(forgotten, ReviewRating.GOOD, again.dueAtMs)
        assertEquals(1, good.intervalDays)
        assertEquals(6, good.reviewCount)
        assertEquals(3, good.lapseCount)
        assertEquals(again.dueAtMs + ReviewScheduler.DAY_MS, good.dueAtMs)
    }
}
