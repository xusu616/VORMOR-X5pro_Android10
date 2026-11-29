package xusu616.vormor.scantranslate.vocab

data class QuizSessionSnapshot(
    val questionIds: List<Long>,
    val expectedReviewCounts: List<Int>,
    val completed: Int,
    val selectedIndex: Int?,
    val answerSaved: Boolean
)

/** One question and one committed grade per word in this round. */
class QuizSession(items: List<QuizReviewItem>) {
    private val queue = java.util.ArrayDeque(items)
    var completed: Int = 0
        private set
    var selectedIndex: Int? = null
        private set
    var answerSaved: Boolean = false
        private set

    init {
        require(items.map { it.entry.id }.distinct().size == items.size) { "同一词条不能重复进入本轮选择题" }
        for (item in items) {
            require(item.entry.id == item.question.wordId) { "题目必须属于当前词条" }
            require(item.question.choices.size >= 2 && item.question.answerIndex in item.question.choices.indices)
            require(item.expectedReviewCount >= 0)
        }
    }

    val current: QuizReviewItem? get() = queue.peekFirst()
    val remaining: Int get() = queue.size
    val rating: ReviewRating? get() = selectedIndex?.let { selected ->
        if (selected == checkNotNull(current).question.answerIndex) ReviewRating.GOOD else ReviewRating.AGAIN
    }

    fun selectAnswer(index: Int) {
        val question = checkNotNull(current) { "本轮没有当前题目" }.question
        check(selectedIndex == null) { "当前题目已经作答" }
        require(index in question.choices.indices) { "答案超出选项范围" }
        selectedIndex = index
    }

    fun markAnswerSaved(wordId: Long) {
        check(current?.entry?.id == wordId) { "只能保存当前词条的评估" }
        check(selectedIndex != null) { "作答后才能保存评估" }
        check(!answerSaved) { "当前题目不能重复评分" }
        answerSaved = true
    }

    fun advance() {
        check(answerSaved) { "保存评估后才能进入下一题" }
        queue.removeFirst()
        completed++
        selectedIndex = null
        answerSaved = false
    }

    fun snapshot(): QuizSessionSnapshot = QuizSessionSnapshot(
        queue.map { it.question.id }, queue.map { it.expectedReviewCount }, completed, selectedIndex, answerSaved
    )

    companion object {
        /** Missing IDs were deleted while away; only the surviving current question restores its answer. */
        fun restore(items: List<QuizReviewItem>, snapshot: QuizSessionSnapshot): QuizSession {
            require(snapshot.questionIds.size == snapshot.expectedReviewCounts.size)
            require(snapshot.questionIds.distinct().size == snapshot.questionIds.size)
            require(snapshot.completed >= 0)
            require(!snapshot.answerSaved || snapshot.selectedIndex != null)
            val byId = items.associateBy { it.question.id }
            val ordered = snapshot.questionIds.mapIndexedNotNull { index, questionId ->
                byId[questionId]?.copy(expectedReviewCount = snapshot.expectedReviewCounts[index])
            }
            return QuizSession(ordered).apply {
                completed = snapshot.completed
                if (current?.question?.id == snapshot.questionIds.firstOrNull() && snapshot.selectedIndex != null) {
                    selectAnswer(snapshot.selectedIndex)
                    if (snapshot.answerSaved) markAnswerSaved(checkNotNull(current).entry.id)
                }
            }
        }
    }
}
