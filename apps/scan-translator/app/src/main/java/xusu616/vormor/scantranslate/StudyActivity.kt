package xusu616.vormor.scantranslate

import android.content.Intent
import android.database.sqlite.SQLiteException
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors
import xusu616.vormor.scantranslate.speech.SpeechPlayer
import xusu616.vormor.scantranslate.speech.SpeechState
import xusu616.vormor.scantranslate.vocab.ReviewRating
import xusu616.vormor.scantranslate.vocab.ReviewSaveStatus
import xusu616.vormor.scantranslate.vocab.ReviewScheduler
import xusu616.vormor.scantranslate.vocab.StudySession
import xusu616.vormor.scantranslate.vocab.VocabStore

class StudyActivity : WorkspaceActivity() {
    private lateinit var store: VocabStore
    private lateinit var progress: TextView
    private lateinit var word: TextView
    private lateinit var answer: TextView
    private lateinit var reveal: Button
    private lateinit var ratings: LinearLayout
    private lateinit var refresh: Button
    private lateinit var readWord: Button
    private var speechPlayer: SpeechPlayer? = null
    private val ratingButtons = mutableMapOf<ReviewRating, Button>()
    private val databaseExecutor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var active = true
    private var busy = false
    private var databaseFailure = false
    private var session: StudySession? = null
    private var nextDueAt: Long? = null
    private var selectionVersion: String? = null
    private var checkingSources = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyOrientation(this)
        store = VocabStore(this)
        val d = { value: Int -> Ui.dp(this, value) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(d(8), d(6), d(8), d(6)); setBackgroundColor(Ui.background)
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(Ui.button(this, "返回").apply { setOnClickListener { finish() } }, LinearLayout.LayoutParams(d(60), d(38)))
        progress = Ui.text(this, "  读取到期词…", 16f).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        top.addView(progress, LinearLayout.LayoutParams(0, d(38), 1f))
        top.addView(Ui.button(this, "词库").apply {
            setOnClickListener { startActivity(Intent(this@StudyActivity, VocabularyLibrariesActivity::class.java)) }
        }, LinearLayout.LayoutParams(d(64), d(38)).apply { rightMargin = d(6) })
        top.addView(Ui.button(this, "选择题").apply {
            maxLines = 1
            setOnClickListener { startActivity(Intent(this@StudyActivity, QuizReviewActivity::class.java)) }
        }, LinearLayout.LayoutParams(d(82), d(38)).apply { rightMargin = d(6) })
        top.addView(Ui.button(this, "发音设置").apply {
            maxLines = 1
            setOnClickListener { startActivity(Intent(this@StudyActivity, TtsSettingsActivity::class.java)) }
        }, LinearLayout.LayoutParams(d(110), d(38)).apply { rightMargin = d(6) })
        refresh = Ui.button(this, "更新").apply { maxLines = 1; setOnClickListener { loadSession() } }
        top.addView(refresh, LinearLayout.LayoutParams(d(80), d(38)))
        root.addView(top)
        val body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = Ui.card(); setPadding(d(8), d(8), d(8), d(8))
        }
        word = Ui.text(this, "", 32f).apply {
            gravity = Gravity.CENTER; setTextIsSelectable(true)
        }
        left.addView(ScrollView(this).apply { isFillViewport = true; addView(word) }, LinearLayout.LayoutParams(-1, 0, 1f))
        readWord = Ui.button(this, "朗读").apply { setOnClickListener { toggleWordSpeech() } }
        left.addView(readWord, LinearLayout.LayoutParams(-1, d(38)).apply { topMargin = d(4) })
        body.addView(left, LinearLayout.LayoutParams(0, -1, 1f))
        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = Ui.card(); setPadding(d(10), d(8), d(10), d(8))
        }
        answer = Ui.text(this, "", 19f).apply { setTextIsSelectable(true) }
        right.addView(ScrollView(this).apply { addView(answer) }, LinearLayout.LayoutParams(-1, 0, 1f))
        val controls = FrameLayout(this)
        reveal = Ui.button(this, "显示答案", true).apply {
            setOnClickListener { session!!.revealAnswer(); render() }
        }
        controls.addView(reveal, FrameLayout.LayoutParams(-1, -1))
        ratings = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val labels = mapOf(ReviewRating.AGAIN to "忘记", ReviewRating.GOOD to "记得", ReviewRating.EASY to "轻松")
        for (rating in ReviewRating.entries) {
            val button = Ui.button(this, labels.getValue(rating), rating == ReviewRating.GOOD).apply {
                setOnClickListener { grade(rating) }
            }
            ratingButtons[rating] = button
            ratings.addView(button, LinearLayout.LayoutParams(0, -1, 1f).apply { if (rating != ReviewRating.AGAIN) leftMargin = d(4) })
        }
        controls.addView(ratings, FrameLayout.LayoutParams(-1, -1))
        right.addView(controls, LinearLayout.LayoutParams(-1, d(48)))
        body.addView(right, LinearLayout.LayoutParams(0, -1, 1.4f).apply { leftMargin = d(8) })
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = d(6) })
        setContentView(root)
        loadSession()
    }

    override fun onResume() {
        super.onResume(); Ui.applyOrientation(this); Ui.immersive(this)
        if (selectionVersion != null && !checkingSources) {
            checkingSources = true; render()
            runDatabase({ store.librarySelectionVersion() }) { version ->
                checkingSources = false
                if (version != selectionVersion) loadSession() else render()
            }
        }
    }
    override fun onPause() {
        speechPlayer?.close(); speechPlayer = null
        updateSpeechButton()
        super.onPause()
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) Ui.immersive(this) }

    private fun loadSession() {
        if (busy) return
        speechPlayer?.stop()
        busy = true; databaseFailure = false; render()
        runDatabase({ store.studySourceSnapshot() }) { (entries, due, version) ->
            session = StudySession(entries); nextDueAt = due; selectionVersion = version; busy = false; render()
        }
    }

    private fun grade(rating: ReviewRating) {
        val currentSession = checkNotNull(session)
        val entry = checkNotNull(currentSession.current)
        check(currentSession.answerVisible)
        if (busy || checkingSources) return
        speechPlayer?.stop()
        busy = true; render()
        runDatabase({ store.saveStudyReview(entry.id, rating, entry.reviewCount) }) { saved ->
            when (saved.status) {
                ReviewSaveStatus.APPLIED -> { currentSession.completeCurrent(entry.id); busy = false; render() }
                ReviewSaveStatus.ALREADY_REVIEWED -> {
                    currentSession.completeCurrent(entry.id); busy = false; render()
                    Toast.makeText(this, "此词进度已更新，本次不重复评分。", Toast.LENGTH_SHORT).show()
                }
                ReviewSaveStatus.SOURCE_DISABLED, ReviewSaveStatus.ENTRY_REMOVED -> {
                    val message = if (saved.status == ReviewSaveStatus.SOURCE_DISABLED) "此词的来源已停用，没有写入评分。" else "此词已删除，没有写入评分。"
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    busy = false; loadSession()
                }
                ReviewSaveStatus.QUESTION_REMOVED -> error("卡片评分不应返回题目删除状态")
            }
        }
    }

    private fun render() {
        val currentSession = session
        val entry = currentSession?.current
        refresh.isEnabled = !busy && !checkingSources
        reveal.isEnabled = !busy && !checkingSources && entry != null
        ratingButtons.values.forEach { it.isEnabled = !busy && !checkingSources }
        updateSpeechButton()
        if (currentSession == null || entry == null) {
            if (databaseFailure) {
                progress.text = "  词库未加载"; word.text = "读取失败"
                answer.visibility = View.VISIBLE
                answer.text = "词库读写失败。请点“更新”重新读取已保存的进度。"
                reveal.visibility = View.INVISIBLE; ratings.visibility = View.INVISIBLE
                return
            }
            progress.text = if (busy) "  读取到期词…" else "  已完成 ${currentSession?.completed ?: 0} 个到期词"
            word.text = if (busy) "读取中" else "本轮完成"
            answer.visibility = View.VISIBLE
            answer.text = if ((currentSession?.completed ?: 0) > 0) "本轮到期词已完成，复习进度已保存。稍后点“更新”检查新的到期词。" else if (nextDueAt == null) "启用的词库没有可复习词。点“词库”选择来源，或返回词典添加单词和释义。" else
                "暂无其他到期词。下次：${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(nextDueAt!!))}\n到期后点“更新”。"
            reveal.visibility = View.INVISIBLE; ratings.visibility = View.INVISIBLE
            return
        }
        progress.text = "  已复习 ${currentSession.completed} · 本轮剩余 ${currentSession.remaining}"
        word.text = entry.word; answer.text = entry.meaning
        answer.visibility = if (currentSession.answerVisible) View.VISIBLE else View.INVISIBLE
        reveal.visibility = if (currentSession.answerVisible) View.INVISIBLE else View.VISIBLE
        ratings.visibility = if (currentSession.answerVisible) View.VISIBLE else View.INVISIBLE
        ratingButtons.getValue(ReviewRating.AGAIN).text = "忘记\n${ReviewScheduler.label(entry, ReviewRating.AGAIN)}"
        ratingButtons.getValue(ReviewRating.GOOD).text = "记得\n${ReviewScheduler.label(entry, ReviewRating.GOOD)}"
        ratingButtons.getValue(ReviewRating.EASY).text = "轻松\n${ReviewScheduler.label(entry, ReviewRating.EASY)}"
    }

    private fun toggleWordSpeech() {
        val entry = checkNotNull(session?.current)
        val existing = speechPlayer
        if (existing != null && existing.state != SpeechState.IDLE) {
            existing.stop()
            return
        }
        val player = existing ?: SpeechPlayer(this,
            onState = { if (active) updateSpeechButton() },
            onError = { message ->
                if (active) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            }
        ).also { speechPlayer = it }
        player.speak(entry.word)
    }

    private fun updateSpeechButton() {
        readWord.isEnabled = !busy && !checkingSources && session?.current != null
        readWord.text = when (speechPlayer?.state ?: SpeechState.IDLE) {
            SpeechState.IDLE -> "朗读"
            SpeechState.PREPARING -> "取消朗读"
            SpeechState.PLAYING -> "停止朗读"
        }
        readWord.contentDescription = readWord.text
    }

    private fun <T> runDatabase(action: () -> T, onSuccess: (T) -> Unit) {
        databaseExecutor.execute {
            try {
                val result = action()
                handler.post { if (active) onSuccess(result) }
            } catch (failure: SQLiteException) {
                handler.post { if (active) {
                    busy = false; checkingSources = false; databaseFailure = true; session = null; nextDueAt = null; render()
                    Toast.makeText(this, "词库读写失败，请重新读取已保存的进度", Toast.LENGTH_LONG).show()
                } }
            }
        }
    }

    override fun onDestroy() {
        active = false; handler.removeCallbacksAndMessages(null)
        speechPlayer?.close(); speechPlayer = null
        databaseExecutor.execute { store.close() }; databaseExecutor.shutdown()
        super.onDestroy()
    }
}
