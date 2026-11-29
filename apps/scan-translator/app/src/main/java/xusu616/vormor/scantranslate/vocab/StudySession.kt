package xusu616.vormor.scantranslate.vocab

class StudySession(entries: List<VocabEntry>) {
    private val queue = java.util.ArrayDeque(entries.sortedWith(
        compareBy<VocabEntry> { it.dueAtMs }.thenBy { it.createdAtMs }.thenBy { it.id }
    ))
    var answerVisible: Boolean = false
        private set
    var completed: Int = 0
        private set

    val current: VocabEntry? get() = queue.peekFirst()
    val remaining: Int get() = queue.size

    fun revealAnswer() {
        check(current != null) { "复习会话没有当前词条" }
        answerVisible = true
    }

    fun completeCurrent(id: Long) {
        check(answerVisible) { "显示答案后才能评估" }
        check(current?.id == id) { "只能完成当前词条" }
        queue.removeFirst()
        completed++
        answerVisible = false
    }
}
