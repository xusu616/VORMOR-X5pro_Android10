package xusu616.vormor.scantranslate

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.ActivityNotFoundException
import android.database.sqlite.SQLiteException
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.io.IOException
import java.util.Date
import java.util.concurrent.Executors
import xusu616.vormor.scantranslate.vocab.VocabEntry
import xusu616.vormor.scantranslate.vocab.VocabStore
import xusu616.vormor.scantranslate.vocab.VocabularyExportFiles
import xusu616.vormor.scantranslate.vocab.VocabularyExportScope

class VocabularyActivity : WorkspaceActivity() {
    private lateinit var store: VocabStore
    private lateinit var search: EditText
    private lateinit var list: ListView
    private lateinit var wordView: TextView
    private lateinit var meaningView: TextView
    private lateinit var scheduleView: TextView
    private lateinit var deleteButton: Button
    private lateinit var exportButton: Button
    private var exportDialog: AlertDialog? = null
    private var resumed = false
    private var pendingShare: Pair<Intent, Int>? = null
    private val databaseExecutor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var active = true
    private var loadGeneration = 0
    private var entries = emptyList<VocabEntry>()
    private var selected: VocabEntry? = null
    private val searchTask = Runnable { loadWords() }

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
        top.addView(Ui.text(this, "  我的词典", 18f), LinearLayout.LayoutParams(0, d(38), 1f))
        top.addView(Ui.button(this, "添加", true).apply { setOnClickListener { showAddDialog() } }, LinearLayout.LayoutParams(d(64), d(38)))
        top.addView(Ui.button(this, "导入").apply {
            setOnClickListener { startActivity(Intent(this@VocabularyActivity, VocabularyImportActivity::class.java)) }
        }, LinearLayout.LayoutParams(d(64), d(38)).apply { leftMargin = d(6) })
        top.addView(Ui.button(this, "词库").apply {
            setOnClickListener { startActivity(Intent(this@VocabularyActivity, VocabularyLibrariesActivity::class.java)) }
        }, LinearLayout.LayoutParams(d(64), d(38)).apply { leftMargin = d(6) })
        exportButton = Ui.button(this, "导出").apply { setOnClickListener { showExportDialog() } }
        top.addView(exportButton, LinearLayout.LayoutParams(d(64), d(38)).apply { leftMargin = d(6) })
        top.addView(Ui.button(this, "复习").apply { setOnClickListener { startActivity(Intent(this@VocabularyActivity, StudyActivity::class.java)) } }, LinearLayout.LayoutParams(d(64), d(38)).apply { leftMargin = d(6) })
        root.addView(top)
        val body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        search = EditText(this).apply {
            hint = "搜索单词或释义"; textSize = 15f; isSingleLine = true
            contentDescription = "搜索词库"
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    handler.removeCallbacks(searchTask); handler.postDelayed(searchTask, 200)
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        left.addView(search, LinearLayout.LayoutParams(-1, d(40)))
        list = ListView(this).apply {
            background = Ui.card(); dividerHeight = d(1)
            setOnItemClickListener { _, _, position, _ -> showEntry(entries[position]) }
        }
        left.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        body.addView(left, LinearLayout.LayoutParams(0, -1, 1f))
        val detail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = Ui.card(); setPadding(d(10), d(6), d(10), d(6))
        }
        wordView = Ui.text(this, "选择一个单词", 24f).apply {
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setTextIsSelectable(true)
        }
        scheduleView = Ui.text(this, "词汇和复习进度保存在本机。", 12f)
        meaningView = Ui.text(this, "也可以点“添加”录入单词和释义。", 17f).apply { setTextIsSelectable(true) }
        deleteButton = Ui.button(this, "删除这个词").apply {
            isEnabled = false
            setOnClickListener { selected?.let { confirmDelete(it) } }
        }
        detail.addView(wordView)
        detail.addView(scheduleView)
        detail.addView(ScrollView(this).apply { addView(meaningView) }, LinearLayout.LayoutParams(-1, 0, 1f))
        val detailActions = LinearLayout(this)
        detailActions.addView(Ui.button(this, "编辑释义").apply {
            setOnClickListener { selected?.let { showMeaningDialog(it) } }
        }, LinearLayout.LayoutParams(0, d(38), 1f))
        detailActions.addView(deleteButton, LinearLayout.LayoutParams(0, d(38), 1f).apply { leftMargin = d(4) })
        detail.addView(detailActions)
        body.addView(detail, LinearLayout.LayoutParams(0, -1, 1.2f).apply { leftMargin = d(8) })
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = d(6) })
        setContentView(root)
        if (savedInstanceState == null && intent.hasExtra(EXTRA_WORD)) {
            showAddDialog(intent.getStringExtra(EXTRA_WORD).orEmpty(), intent.getStringExtra(EXTRA_MEANING).orEmpty())
        }
    }

    override fun onResume() {
        super.onResume(); resumed = true; Ui.applyOrientation(this); Ui.immersive(this); loadWords()
        openPendingShare()
    }
    override fun onPause() { resumed = false; super.onPause() }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) Ui.immersive(this) }

    private fun loadWords() {
        val generation = ++loadGeneration
        val query = search.text.toString()
        runDatabase({ store.all(query) }) { loaded ->
            if (generation != loadGeneration) return@runDatabase
            val selectedId = selected?.id
            entries = loaded
            list.adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, loaded.map { it.word }) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                    (super.getView(position, convertView, parent) as TextView).apply {
                        text = "${loaded[position].word}\n${loaded[position].meaning}"
                        textSize = 15f; setTextColor(Ui.ink); maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }
            }
            showEntry(loaded.firstOrNull { it.id == selectedId } ?: loaded.firstOrNull())
        }
    }

    private fun showEntry(entry: VocabEntry?) {
        selected = entry
        deleteButton.isEnabled = entry != null
        if (entry == null) {
            wordView.text = "没有词条"
            meaningView.text = "添加单词和释义后即可复习。"
            scheduleView.text = "搜索结果为空时，可先清空搜索。"
        } else {
            wordView.text = entry.word
            meaningView.text = entry.meaning.ifEmpty { "尚未填写释义，可点“编辑释义”。" }
            val due = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(entry.dueAtMs))
            scheduleView.text = "复习 ${entry.reviewCount} 次 · 忘记 ${entry.lapseCount} 次\n下次：$due"
        }
    }

    private fun showAddDialog(initialWord: String = "", initialMeaning: String = "") {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(context, 12), Ui.dp(context, 6), Ui.dp(context, 12), 0)
        }
        val word = EditText(this).apply { hint = "英文单词"; setText(initialWord); isSingleLine = true; textSize = 17f; imeOptions = EditorInfo.IME_ACTION_NEXT }
        val meaning = EditText(this).apply { hint = "释义（可稍后填写）"; setText(initialMeaning); minLines = 2; maxLines = 3; textSize = 16f; imeOptions = EditorInfo.IME_ACTION_DONE }
        content.addView(word); content.addView(meaning)
        val dialog = Ui.showDialog(AlertDialog.Builder(this).setTitle("加入我的词典").setView(content)
            .setPositiveButton("添加", null).setNegativeButton("取消", null))
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val cleanWord = word.text.toString().trim()
            val cleanMeaning = meaning.text.toString().trim()
            if (cleanWord.isEmpty()) {
                Toast.makeText(this, "请填写单词", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
            runDatabase({ store.add(cleanWord, cleanMeaning) }, onFailure = {
                if (dialog.isShowing) dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
            }) { result ->
                selected = result.entry
                Toast.makeText(this, if (result.added) "已加入词典" else "词典已收录，保留原释义和复习进度", Toast.LENGTH_LONG).show()
                dialog.dismiss(); search.setText(""); loadWords()
            }
        }
        meaning.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) { dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); true } else false
        }
    }

    private fun confirmDelete(entry: VocabEntry) {
        Ui.showDialog(AlertDialog.Builder(this).setTitle("删除这个词？")
            .setMessage("仅删除“${entry.word}”和它的复习进度。")
            .setNegativeButton("保留", null).setPositiveButton("删除") { _, _ ->
                runDatabase({ store.delete(entry.id) }) {
                    if (selected?.id == entry.id) selected = null
                    loadWords()
                }
            })
    }

    private fun showMeaningDialog(entry: VocabEntry) {
        val meaning = EditText(this).apply {
            setText(entry.meaning); hint = "释义（留空则暂不加入复习）"; minLines = 2; maxLines = 3; textSize = 17f; imeOptions = EditorInfo.IME_ACTION_DONE
        }
        val dialog = Ui.showDialog(AlertDialog.Builder(this).setTitle(entry.word).setView(meaning)
            .setPositiveButton("保存释义", null).setNegativeButton("取消", null))
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val text = meaning.text.toString()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
            runDatabase({ store.updateMeaning(entry.id, text) }, onFailure = {
                if (dialog.isShowing) dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
            }) { updated ->
                if (!updated) Toast.makeText(this, "此词已被删除", Toast.LENGTH_SHORT).show()
                dialog.dismiss(); loadWords()
            }
        }
        meaning.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) { dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); true } else false
        }
    }

    private fun showExportDialog() {
        if (exportDialog?.isShowing == true) return
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(context, 16), 0, Ui.dp(context, 16), 0)
        }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(Ui.text(this, "词语范围", 15f), LinearLayout.LayoutParams(Ui.dp(this, 96), -2))
        val scope = Spinner(this).apply {
            adapter = ArrayAdapter(this@VocabularyActivity, android.R.layout.simple_spinner_dropdown_item,
                VocabularyExportScope.entries.map { it.label })
            contentDescription = "导出词语范围"
        }
        row.addView(scope, LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1f))
        content.addView(row)
        content.addView(Ui.text(this, "UTF-8 TXT：单词与释义，覆盖整本词典。", 13f))
        val status = Ui.text(this, "保存到 Download，或通过蓝牙 / 分享发送给手机。", 13f)
        content.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@VocabularyActivity, 4) })
        val dialog = Ui.showDialog(AlertDialog.Builder(this).setTitle("导出词表")
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton("存到 Download", null).setNeutralButton("蓝牙 / 分享", null)
            .setNegativeButton("取消", null))
        exportDialog = dialog
        dialog.setOnDismissListener { exportDialog = null; Ui.immersive(this) }
        fun setBusy(busy: Boolean) {
            exportButton.isEnabled = !busy
            scope.isEnabled = !busy
            dialog.setCancelable(!busy)
            for (button in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEUTRAL, AlertDialog.BUTTON_NEGATIVE)) {
                dialog.getButton(button).isEnabled = !busy
            }
        }
        fun failure(message: String) {
            handler.post { if (active) { setBusy(false); status.text = message } }
        }
        fun export(saveToDownloads: Boolean) {
            val selection = VocabularyExportScope.entries[scope.selectedItemPosition]
            setBusy(true)
            status.text = "正在导出${selection.label}…"
            databaseExecutor.execute {
                try {
                    val files = VocabularyExportFiles(applicationContext)
                    val prepared = files.prepare(selection) { writer -> store.exportTo(writer, selection) }
                    if (prepared == null) {
                        handler.post { if (active) { setBusy(false); status.text = "这个范围还没有词语，可切换范围。" } }
                        return@execute
                    }
                    val share = if (saveToDownloads) {
                        files.saveToDownloads(prepared)
                        null
                    } else files.shareIntent(prepared)
                    handler.post { if (active) {
                        setBusy(false)
                        dialog.dismiss()
                        if (share == null) {
                            Toast.makeText(this, "已导出 ${prepared.wordCount} 词：Download/${prepared.file.name}", Toast.LENGTH_LONG).show()
                        } else {
                            pendingShare = share to prepared.wordCount
                            openPendingShare()
                        }
                    } }
                } catch (_: SQLiteException) {
                    failure("词库读取失败，请检查存储空间后重试。")
                } catch (_: IOException) {
                    failure("导出文件保存失败，请检查可用空间后重试。")
                } catch (_: SecurityException) {
                    failure("系统拒绝了导出文件的访问，请检查下载或分享应用是否可用。")
                }
            }
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { export(true) }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { export(false) }
    }

    private fun openPendingShare() {
        if (!resumed) return
        val share = pendingShare ?: return
        pendingShare = null
        try {
            startActivity(Intent.createChooser(share.first, "发送 ${share.second} 词：选择蓝牙或其他应用"))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "系统没有可用的文件分享应用，可先存到 Download。", Toast.LENGTH_LONG).show()
        }
    }

    private fun <T> runDatabase(action: () -> T, onFailure: () -> Unit = {}, onSuccess: (T) -> Unit) {
        databaseExecutor.execute {
            try {
                val result = action()
                handler.post { if (active) onSuccess(result) }
            } catch (failure: SQLiteException) {
                handler.post { if (active) {
                    Toast.makeText(this, "本机词库读写失败，请检查存储空间。", Toast.LENGTH_LONG).show()
                    onFailure()
                } }
            }
        }
    }

    override fun onDestroy() {
        active = false; exportDialog?.dismiss(); handler.removeCallbacksAndMessages(null)
        databaseExecutor.execute { store.close() }; databaseExecutor.shutdown()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_WORD = "word"
        const val EXTRA_MEANING = "meaning"
    }
}
