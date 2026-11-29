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

data class ReviewSchedule(
    val dueAtMs: Long,
    val intervalDays: Int,
    val reviewCount: Int,
    val lapseCount: Int
)
