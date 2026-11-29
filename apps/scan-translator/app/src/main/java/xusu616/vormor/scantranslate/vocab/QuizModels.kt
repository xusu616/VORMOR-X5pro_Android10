package xusu616.vormor.scantranslate.vocab

data class VocabQuestion(
    val id: Long,
    val wordId: Long,
    val prompt: String,
    val choices: List<String>,
    val answerIndex: Int,
    val explanation: String,
    val sourceTitle: String
)

data class QuizReviewItem(
    val entry: VocabEntry,
    val question: VocabQuestion,
    val expectedReviewCount: Int = entry.reviewCount
)

data class QuizReviewSaveResult(val entry: VocabEntry, val applied: Boolean)

data class QuizSourceSnapshot(val items: List<QuizReviewItem>, val selectionVersion: String)
