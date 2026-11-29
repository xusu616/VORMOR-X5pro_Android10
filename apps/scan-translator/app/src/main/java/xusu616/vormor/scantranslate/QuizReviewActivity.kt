package xusu616.vormor.scantranslate

import android.content.Intent
import android.database.sqlite.SQLiteException
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import xusu616.vormor.scantranslate.vocab.QuizSession
import xusu616.vormor.scantranslate.vocab.QuizSessionSnapshot
import xusu616.vormor.scantranslate.vocab.ReviewRating
import xusu616.vormor.scantranslate.vocab.ReviewSaveStatus
import xusu616.vormor.scantranslate.vocab.VocabStore

class QuizReviewActivity : WorkspaceActivity() {
    private lateinit var store: VocabStore
    private lateinit var progress: TextView
    private lateinit var prompt: TextView
    private lateinit var feedback: TextView
    private lateinit var choices: LinearLayout
    private lateinit var questionScroll: ScrollView
    private lateinit var choicesScroll: ScrollView
    private lateinit var next: Button
    private lateinit var refresh: Button
    private val worker = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var active = true
    private var busy = false
    private var session: QuizSession? = null
    private var pendingRestore: QuizSessionSnapshot? = null
    private var saveMessage = ""
    private var databaseFailure = false
    private var renderedQuestionId: Long? = null
    private val choiceButtons = mutableListOf<Button>()
    private var wordId: Long? = null
    private var selectionVersion: String? = null
    private var checkingSources = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyOrientation(this)
        store = VocabStore(this)
        wordId = if (intent.hasExtra(EXTRA_WORD_ID)) intent.getLongExtra(EXTRA_WORD_ID, -1) else null
        require(wordId == null || checkNotNull(wordId) > 0) { "词条 ID 无效" }
        buildUi()
        pendingRestore = savedInstanceState?.let(::restoreSnapshot)
        loadSession()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.background)
            setPadding(d(8), d(6), d(8), d(6))
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(Ui.button(this, "返回").apply { setOnClickListener { finish() } },
            LinearLayout.LayoutParams(d(60), d(38)))
        progress = Ui.text(this, "  读取选择题…", 15f).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        top.addView(progress, LinearLayout.LayoutParams(0, d(38), 1f))
        top.addView(Ui.button(this, "词库").apply {
            setOnClickListener { startActivity(Intent(this@QuizReviewActivity, VocabularyLibrariesActivity::class.java)) }
        }, LinearLayout.LayoutParams(d(64), d(38)).apply { rightMargin = d(6) })
        refresh = Ui.button(this, "更新").apply { setOnClickListener { loadSession() } }
        top.addView(refresh, LinearLayout.LayoutParams(d(64), d(38)))
        root.addView(top)

        val body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val description = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.card()
            setPadding(d(10), d(8), d(10), d(8))
        }
        prompt = Ui.text(this, "", 18f).apply { setTextIsSelectable(true) }
        feedback = Ui.text(this, "", 16f).apply { setTextIsSelectable(true); setPadding(0, d(10), 0, 0) }
        description.addView(prompt)
        description.addView(feedback)
        questionScroll = ScrollView(this).apply { addView(description); isFillViewport = true }
        body.addView(questionScroll, LinearLayout.LayoutParams(0, -1, 1f))

        val answerPane = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        choices = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        choicesScroll = ScrollView(this).apply { addView(choices) }
        answerPane.addView(choicesScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        next = Ui.button(this, "下一题", true).apply {
            setOnClickListener {
                val currentSession = checkNotNull(session)
                if (currentSession.answerSaved) {
                    currentSession.advance(); saveMessage = ""; render()
                } else saveAnswer()
            }
        }
        answerPane.addView(next, LinearLayout.LayoutParams(-1, d(38)).apply { topMargin = d(6) })
        body.addView(answerPane, LinearLayout.LayoutParams(0, -1, 1.3f).apply { leftMargin = d(8) })
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = d(6) })
        setContentView(root)
    }

    private fun loadSession() {
        if (busy) return
        val snapshot = pendingRestore
        busy = true; databaseFailure = false; saveMessage = ""; render()
        runDatabase({
            val source = store.quizSourceSnapshot(wordId, snapshot?.questionIds)
            val loaded = if (snapshot == null) QuizSession(source.items) else QuizSession.restore(source.items, snapshot)
            loaded to source.selectionVersion
        }, onFailure = {
            busy = false; databaseFailure = true; session = null; render()
        }) { (loaded, version) ->
            session = loaded; selectionVersion = version; pendingRestore = null; busy = false
            if (snapshot != null && loaded.remaining != snapshot.questionIds.size)
                Toast.makeText(this, "已跳过离开期间删除或停用来源的词条 / 题目", Toast.LENGTH_LONG).show()
            if (loaded.selectedIndex != null && !loaded.answerSaved)
                saveMessage = "上次保存状态待核对，请点“重试保存”；已提交的进度不会再次评分。"
            render()
        }
    }

    private fun choose(index: Int) {
        if (busy || checkingSources) return
        val currentSession = checkNotNull(session)
        currentSession.selectAnswer(index)
        saveAnswer()
    }

    private fun saveAnswer() {
        if (busy || checkingSources) return
        val currentSession = checkNotNull(session)
        val item = checkNotNull(currentSession.current)
        val rating = checkNotNull(currentSession.rating)
        check(!currentSession.answerSaved)
        busy = true; saveMessage = "正在保存本词复习进度…"; render()
        runDatabase({ store.saveQuizAnswer(item.entry.id, item.question.id, rating, item.expectedReviewCount) }, onFailure = {
            busy = false; saveMessage = "保存失败，请检查存储后点“重试保存”。"; render()
        }) { saved ->
            if (saved.status in setOf(ReviewSaveStatus.SOURCE_DISABLED, ReviewSaveStatus.ENTRY_REMOVED, ReviewSaveStatus.QUESTION_REMOVED)) {
                val message = when (saved.status) {
                    ReviewSaveStatus.SOURCE_DISABLED -> "当前题目的来源已停用，没有写入评分。"
                    ReviewSaveStatus.ENTRY_REMOVED -> "此词已删除，没有写入评分。"
                    ReviewSaveStatus.QUESTION_REMOVED -> "此题已删除，没有写入评分。"
                    else -> error("必须是未评分的来源或内容变更结果")
                }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                pendingRestore = null; busy = false; loadSession()
                return@runDatabase
            }
            currentSession.markAnswerSaved(item.entry.id)
            saveMessage = when {
                saved.status == ReviewSaveStatus.ALREADY_REVIEWED -> "此词进度已经更新，保留现有进度；本轮不重复评分。"
                rating == ReviewRating.AGAIN -> "已按“忘记”保存，10 分钟后复习。"
                else -> "已按“记得”保存，${checkNotNull(saved.entry).intervalDays} 天后复习。"
            }
            busy = false; render()
        }
    }

    private fun render() {
        val currentSession = session
        val item = currentSession?.current
        refresh.isEnabled = !busy && !checkingSources && (currentSession == null || currentSession.selectedIndex == null || currentSession.answerSaved)
        if (currentSession == null || item == null) {
            renderedQuestionId = null; choices.removeAllViews(); choiceButtons.clear()
            next.visibility = View.GONE
            progress.text = if (busy) "  读取选择题…" else "  选择题 · 已完成 ${currentSession?.completed ?: 0} 词"
            prompt.text = when {
                databaseFailure -> "题库读取失败"
                busy -> "读取中…"
                (currentSession?.completed ?: 0) > 0 -> "本轮选择题已完成。"
                wordId != null -> "这个词没有导入的选择题。"
                else -> "启用的词库没有到期且带选择题的词。"
            }
            feedback.text = when {
                databaseFailure -> "请检查存储空间，再点“更新”读取已保存的题库。"
                (currentSession?.completed ?: 0) > 0 -> "本轮复习进度已处理。答错的词按“忘记”安排稍后复习，不会在本轮立即重复评分。"
                else -> "点“词库”选择启用的题库，或导入带 questions 的 JSON。答错按“忘记”、答对按“记得”保存同一词的复习进度；每词本轮只评一次。"
            }
            return
        }
        next.visibility = View.VISIBLE
        progress.text = "  选择题 · 已完成 ${currentSession.completed} · 剩余 ${currentSession.remaining} 词"
        prompt.text = "${item.entry.word}\n\n${item.question.prompt}\n\n来源：${item.question.sourceTitle}"
        if (renderedQuestionId != item.question.id) {
            renderedQuestionId = item.question.id
            questionScroll.scrollTo(0, 0); choicesScroll.scrollTo(0, 0)
            choices.removeAllViews(); choiceButtons.clear()
            // Two columns keep a usual four-choice question visible on the short landscape screen.
            for (rowStart in item.question.choices.indices step 2) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for (column in 0..1) {
                    val index = rowStart + column
                    if (index < item.question.choices.size) {
                        val button = Ui.button(this, "${index + 1}. ${item.question.choices[index]}").apply {
                            gravity = Gravity.START or Gravity.CENTER_VERTICAL
                            setPadding(d(10), d(8), d(10), d(8))
                            minHeight = d(44); minimumHeight = d(44)
                            setOnClickListener { choose(index) }
                        }
                        choiceButtons.add(button)
                        row.addView(button, LinearLayout.LayoutParams(0, -1, 1f).apply {
                            if (column == 1) leftMargin = d(6)
                        })
                    } else row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { leftMargin = d(6) })
                }
                choices.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = d(6) })
            }
        }
        val selected = currentSession.selectedIndex
        for ((index, button) in choiceButtons.withIndex()) {
            button.isEnabled = !busy && !checkingSources && selected == null
            val correct = selected != null && index == item.question.answerIndex
            val wrong = selected != null && index == selected && !correct
            button.background = Ui.card(when {
                correct -> Ui.primary
                wrong -> Ui.errorSurface
                else -> Ui.secondary
            })
            button.setTextColor(if (correct) Color.WHITE else Ui.ink)
        }
        feedback.text = if (selected == null) "请选择一个答案。答错＝忘记，答对＝记得；提交后显示正确答案和解析。" else {
            val outcome = if (selected == item.question.answerIndex) "回答正确" else "回答错误"
            val explanation = item.question.explanation.ifEmpty { "题库未提供解析。" }
            "$outcome\n正确答案：${item.question.answerIndex + 1}. ${item.question.choices[item.question.answerIndex]}\n\n$explanation\n\n$saveMessage"
        }
        next.isEnabled = !busy && !checkingSources && selected != null
        next.text = when {
            busy -> "保存中…"
            selected == null -> "请选择答案"
            !currentSession.answerSaved -> "重试保存"
            currentSession.remaining == 1 -> "完成本轮"
            else -> "下一题"
        }
    }

    private fun <T> runDatabase(action: () -> T, onFailure: () -> Unit, onSuccess: (T) -> Unit) {
        worker.execute {
            try {
                val result = action()
                handler.post { if (active) onSuccess(result) }
            } catch (_: SQLiteException) {
                handler.post { if (active) onFailure() }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        (session?.snapshot() ?: pendingRestore)?.let { snapshot ->
            outState.putLongArray("quiz_questions", snapshot.questionIds.toLongArray())
            outState.putIntArray("quiz_review_counts", snapshot.expectedReviewCounts.toIntArray())
            outState.putInt("quiz_completed", snapshot.completed)
            outState.putInt("quiz_selected", snapshot.selectedIndex ?: -1)
            outState.putBoolean("quiz_answer_saved", snapshot.answerSaved)
        }
        super.onSaveInstanceState(outState)
    }

    private fun restoreSnapshot(state: Bundle): QuizSessionSnapshot? {
        val ids = state.getLongArray("quiz_questions") ?: return null
        val expected = checkNotNull(state.getIntArray("quiz_review_counts"))
        val selected = state.getInt("quiz_selected", -1)
        return QuizSessionSnapshot(ids.toList(), expected.toList(), state.getInt("quiz_completed"),
            selected.takeIf { it >= 0 }, state.getBoolean("quiz_answer_saved"))
    }

    override fun onResume() {
        super.onResume(); Ui.applyOrientation(this); Ui.immersive(this)
        if (selectionVersion != null && !checkingSources) {
            checkingSources = true; render()
            runDatabase({ store.librarySelectionVersion() }, onFailure = {
                checkingSources = false; databaseFailure = true; session = null; render()
            }) { version ->
                checkingSources = false
                if (version != selectionVersion) { pendingRestore = null; loadSession() } else render()
            }
        }
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) Ui.immersive(this) }
    override fun onDestroy() {
        active = false; handler.removeCallbacksAndMessages(null)
        worker.execute { store.close() }; worker.shutdown()
        super.onDestroy()
    }

    private fun d(value: Int): Int = Ui.dp(this, value)

    companion object { const val EXTRA_WORD_ID = "quiz_word_id" }
}
