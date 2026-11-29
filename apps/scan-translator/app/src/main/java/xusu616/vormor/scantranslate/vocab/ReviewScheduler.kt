package xusu616.vormor.scantranslate.vocab

object ReviewScheduler {
    const val DAY_MS = 24L * 60 * 60 * 1000
    const val AGAIN_DELAY_MS = 10L * 60 * 1000
    const val MAX_INTERVAL_DAYS = 365

    fun next(entry: VocabEntry, rating: ReviewRating, nowMs: Long): ReviewSchedule {
        require(entry.intervalDays in 0..MAX_INTERVAL_DAYS)
        require(entry.reviewCount >= 0 && entry.lapseCount >= 0)
        val days = intervalDays(entry.intervalDays, rating)
        val delayMs = if (rating == ReviewRating.AGAIN) AGAIN_DELAY_MS else days * DAY_MS
        return ReviewSchedule(
            dueAtMs = nowMs + delayMs,
            intervalDays = days,
            reviewCount = entry.reviewCount + 1,
            lapseCount = entry.lapseCount + if (rating == ReviewRating.AGAIN) 1 else 0
        )
    }

    fun intervalDays(previous: Int, rating: ReviewRating): Int {
        require(previous in 0..MAX_INTERVAL_DAYS)
        return when (rating) {
            ReviewRating.AGAIN -> 0
            ReviewRating.GOOD -> if (previous == 0) 1 else (previous * 2).coerceAtMost(MAX_INTERVAL_DAYS)
            ReviewRating.EASY -> if (previous == 0) 3 else (previous * 3).coerceAtMost(MAX_INTERVAL_DAYS)
        }
    }

    fun label(entry: VocabEntry, rating: ReviewRating): String =
        if (rating == ReviewRating.AGAIN) "10 分钟" else "${intervalDays(entry.intervalDays, rating)} 天"
}
