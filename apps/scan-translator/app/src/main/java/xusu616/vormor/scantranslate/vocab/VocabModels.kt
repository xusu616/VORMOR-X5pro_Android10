package xusu616.vormor.scantranslate.vocab

data class VocabEntry(
    val id: Long,
    val word: String,
    val meaning: String,
    val createdAtMs: Long,
    val dueAtMs: Long,
    val intervalDays: Int,
    val reviewCount: Int,
    val lapseCount: Int
)

data class AddVocabResult(val entry: VocabEntry, val added: Boolean)

enum class ReviewRating { AGAIN, GOOD, EASY }

enum class ReviewSaveStatus { APPLIED, ALREADY_REVIEWED, ENTRY_REMOVED, QUESTION_REMOVED, SOURCE_DISABLED }

/** Storage reports why a stale screen was rejected; callers must not report it as a deletion. */
data class ReviewSaveOutcome(val status: ReviewSaveStatus, val entry: VocabEntry?)

data class StudySourceSnapshot(val entries: List<VocabEntry>, val nextDueAt: Long?, val selectionVersion: String)

data class ReviewSchedule(
    val dueAtMs: Long,
    val intervalDays: Int,
    val reviewCount: Int,
    val lapseCount: Int
)
