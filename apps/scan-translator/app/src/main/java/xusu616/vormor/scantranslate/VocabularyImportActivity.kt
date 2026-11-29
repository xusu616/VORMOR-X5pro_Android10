package xusu616.vormor.scantranslate

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.ContextThemeWrapper
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicReference
import xusu616.vormor.scantranslate.vocab.ImportBatch
import xusu616.vormor.scantranslate.vocab.VocabImportResult
import xusu616.vormor.scantranslate.vocab.VocabStore
import xusu616.vormor.scantranslate.vocab.VocabularyImportException
import xusu616.vormor.scantranslate.vocab.VocabularyImportParser

/** Preview first, then commit one batch. Source documents are never copied or changed. */
class VocabularyImportActivity : Activity() {
    private lateinit var store: VocabStore
    private lateinit var path: EditText
    private lateinit var sourceLabel: TextView
    private lateinit var status: TextView
    private lateinit var preview: TextView
    private lateinit var chooseButton: Button
    private lateinit var packButton: Button
    private lateinit var parseButton: Button
    private lateinit var confirmButton: Button
    private lateinit var cancelButton: Button
    private lateinit var backButton: Button
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val readingInput = AtomicReference<InputStream?>()
    private var parseTask: Future<*>? = null
    private var generation = 0
    private var active = true
    private var parsing = false
    private var committing = false
    private var selectedUri: Uri? = null
    private var batch: ImportBatch? = null
    private var packFiles = emptyList<File>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyOrientation(this)
        store = VocabStore(this)
        selectedUri = savedInstanceState?.getString("source_uri")?.let(Uri::parse)
        val d = { value: Int -> Ui.dp(this, value) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(8), d(6), d(8), d(6))
            setBackgroundColor(Ui.background)
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        backButton = Ui.button(this, "返回").apply { setOnClickListener { leave() } }
        top.addView(backButton, LinearLayout.LayoutParams(d(60), d(36)))
        top.addView(Ui.text(this, "  导入词表 / 题库", 18f), LinearLayout.LayoutParams(0, d(36), 1f))
        root.addView(top)
        val body = LinearLayout(this)
        val controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        chooseButton = Ui.button(this, "选择 SD 上的文件").apply { setOnClickListener { chooseDocument() } }
        controls.addView(chooseButton, LinearLayout.LayoutParams(-1, d(38)))
        packButton = Ui.button(this, "SD 词表：正在查找…").apply {
            isEnabled = false
            setOnClickListener { choosePlacedPack() }
        }
        controls.addView(packButton, LinearLayout.LayoutParams(-1, d(38)).apply { topMargin = d(4) })
        sourceLabel = Ui.text(this, selectedUri?.toString() ?: "也可填写已可读的绝对路径", 12f).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        controls.addView(sourceLabel, LinearLayout.LayoutParams(-1, d(34)))
        path = EditText(this).apply {
            hint = "/storage/…/初中词表.json"
            textSize = 14f
            isSingleLine = true
            setText(savedInstanceState?.getString("source_path").orEmpty())
            contentDescription = "SD 词表文件的绝对路径"
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun afterTextChanged(s: Editable?) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    selectedUri = null
                    batch = null
                    confirmButton.isEnabled = false
                    sourceLabel.text = "按路径读取，不复制或修改源文件"
                    status.text = "先解析预览，再确认导入"
                    preview.text = FORMAT_HELP
                }
            })
        }
        controls.addView(path, LinearLayout.LayoutParams(-1, d(40)))
        parseButton = Ui.button(this, "解析预览", true).apply { setOnClickListener { parseSource() } }
        controls.addView(Ui.text(this, "UTF-8 · JSON / CSV / TSV\n最大 16 MiB、5 万词\n不联网，不复制进内部存储", 12f), LinearLayout.LayoutParams(-1, -2).apply { topMargin = d(6) })
        val actions = LinearLayout(this)
        cancelButton = Ui.button(this, "取消").apply { setOnClickListener { leave() } }
        confirmButton = Ui.button(this, "确认导入", true).apply {
            isEnabled = false
            setOnClickListener { confirmImport() }
        }
        actions.addView(parseButton, LinearLayout.LayoutParams(0, d(38), 1f))
        actions.addView(cancelButton, LinearLayout.LayoutParams(0, d(38), 1f).apply { leftMargin = d(6) })
        actions.addView(confirmButton, LinearLayout.LayoutParams(0, d(38), 1.3f).apply { leftMargin = d(4) })
        body.addView(ScrollView(this).apply { addView(controls) }, LinearLayout.LayoutParams(0, -1, 1f))
        val result = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.card()
            setPadding(d(10), d(8), d(10), d(8))
        }
        status = Ui.text(this, "先解析预览，再确认导入", 16f)
        preview = Ui.text(this, FORMAT_HELP, 15f).apply { setTextIsSelectable(true) }
        result.addView(status)
        result.addView(ScrollView(this).apply { addView(preview) }, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = d(6) })
        body.addView(result, LinearLayout.LayoutParams(0, -1, 1.8f).apply { leftMargin = d(8) })
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = d(6) })
        root.addView(actions, LinearLayout.LayoutParams(-1, d(38)).apply { topMargin = d(6) })
        setContentView(root)
        findPlacedPacks()
    }

    override fun onResume() { super.onResume(); Ui.applyOrientation(this); Ui.immersive(this) }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) Ui.immersive(this) }

    private fun findPlacedPacks() {
        val directory = File(filesDir, "vocabulary-packs")
        executor.execute {
            // Only the pack directory and one child level; no recursive scan of the user's SD card.
            val files = directory.listFiles().orEmpty().flatMap { child ->
                if (child.isDirectory) child.listFiles().orEmpty().toList() else listOf(child)
            }.filter { file ->
                file.isFile && file.canRead() && file.extension.lowercase(Locale.ROOT) in setOf("json", "csv", "tsv")
            }.sortedBy { it.relativeTo(directory).path }
            handler.post {
                if (!active) return@post
                packFiles = files
                packButton.text = if (files.isEmpty()) "SD 词表：暂无文件" else "已放入的 SD 词表（${files.size}）"
                packButton.contentDescription = packButton.text
                setBusy()
            }
        }
    }

    private fun choosePlacedPack() {
        if (parsing || committing || packFiles.isEmpty()) return
        val directory = File(filesDir, "vocabulary-packs")
        PopupMenu(ContextThemeWrapper(this, R.style.WordPopupTheme), packButton).apply {
            packFiles.forEachIndexed { index, file ->
                menu.add(0, index, index, file.relativeTo(directory).path)
            }
            setOnMenuItemClickListener { item ->
                path.setText(packFiles[item.itemId].absolutePath)
                parseSource()
                true
            }
            show()
        }
    }

    private fun chooseDocument() {
        if (parsing || committing) return
        batch = null
        confirmButton.isEnabled = false
        val request = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try { startActivityForResult(request, CHOOSE_FILE) }
        catch (failure: ActivityNotFoundException) { status.text = "系统没有文件选择器，请填写已可读的文件路径" }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != CHOOSE_FILE || resultCode != RESULT_OK) return
        val uri = data?.data
        if (uri == null) { status.text = "文件选择器没有返回文件"; return }
        path.setText("")
        selectedUri = uri
        sourceLabel.text = uri.toString()
        parseSource()
    }

    private fun parseSource() {
        if (parsing || committing) return
        val uri = selectedUri
        val sourcePath = path.text.toString().trim()
        if (uri == null && (sourcePath.isEmpty() || !File(sourcePath).isAbsolute)) {
            status.text = "请选择文件，或填写 /storage/… 这样的绝对路径"
            return
        }
        batch = null
        parsing = true
        val taskGeneration = ++generation
        setBusy()
        status.text = "正在离线解析，尚未写入词库…"
        preview.text = "取消可结束解析。源文件保持原样。"
        parseTask = executor.submit {
            try {
                val source = if (uri != null) documentSource(uri) else pathSource(sourcePath)
                val parsed = source.input.use { input ->
                    readingInput.set(input)
                    try {
                        // Cancellation may happen while a document provider is opening its stream.
                        if (Thread.currentThread().isInterrupted) return@submit
                        VocabularyImportParser.parse(input, source.name)
                    } finally { readingInput.compareAndSet(input, null) }
                }
                val summary = previewText(parsed)
                handler.post {
                    if (!active || generation != taskGeneration) return@post
                    batch = parsed
                    parsing = false
                    setBusy()
                    sourceLabel.text = source.name
                    status.text = "解析完成，尚未写入"
                    preview.text = summary
                }
            } catch (failure: VocabularyImportException) {
                parseFailed(taskGeneration, failure.message.orEmpty())
            } catch (failure: SecurityException) {
                parseFailed(taskGeneration, "没有读取此文件的权限。请通过“选择文件”授权读取，或换成应用已可读的路径。")
            } catch (failure: IOException) {
                parseFailed(taskGeneration, "读取失败：${failure.message ?: "请检查 SD 卡连接和文件是否存在"}")
            }
        }
    }

    private data class Source(val name: String, val input: InputStream)

    private fun documentSource(uri: Uri): Source {
        if (uri.scheme != "content") throw VocabularyImportException("文件选择器必须返回 content 类型的可读文档")
        var name = uri.lastPathSegment.orEmpty()
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0 && !cursor.isNull(nameIndex)) name = cursor.getString(nameIndex)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex) && cursor.getLong(sizeIndex) > VocabularyImportParser.MAX_FILE_BYTES) {
                    throw VocabularyImportException("文件超过 16 MiB，未导入任何词条")
                }
            }
        }
        val input = contentResolver.openInputStream(uri) ?: throw IOException("文件提供方未返回读取流")
        return Source(name, input)
    }

    private fun pathSource(sourcePath: String): Source {
        val file = File(sourcePath)
        if (!file.isFile) throw IOException("路径不是可读取的普通文件")
        if (file.length() > VocabularyImportParser.MAX_FILE_BYTES) throw VocabularyImportException("文件超过 16 MiB，未导入任何词条")
        return Source(file.name, file.inputStream())
    }

    private fun previewText(parsed: ImportBatch): String {
        val uniqueCount = parsed.words.asSequence().map { it.word.lowercase(Locale.ROOT) }.toSet().size
        val questionCount = parsed.words.sumOf { it.questions.size }
        val missingMeanings = parsed.words.count { it.meaning.isEmpty() }
        return buildString {
            append("标题：${parsed.title}\n")
            append("词条：${parsed.words.size} 条 · 不同单词：$uniqueCount 个\n")
            append("文件内重复：${parsed.words.size - uniqueCount} 条 · 选择题：$questionCount 道\n")
            if (missingMeanings > 0) append("未填释义：$missingMeanings 条\n")
            append("\n确认后一次性导入。已有单词保留原释义和复习进度；重复题目不会重复加入。\n\n")
            append("前 ${minOf(12, parsed.words.size)} 条样本：\n")
            parsed.words.take(12).forEach { word ->
                append("\n${word.word}  ${word.meaning.take(160).ifEmpty { "（无释义）" }}")
                if (word.questions.isNotEmpty()) append("\n  ${word.questions.size} 道题 · ${word.questions.first().prompt.take(120)}")
                append('\n')
            }
        }
    }

    private fun parseFailed(taskGeneration: Int, message: String) {
        handler.post {
            if (!active || generation != taskGeneration) return@post
            parsing = false
            batch = null
            setBusy()
            status.text = "解析失败，未导入"
            preview.text = message
        }
    }

    private fun confirmImport() {
        if (parsing || committing) return
        val confirmed = batch ?: return
        committing = true
        setBusy()
        status.text = "正在提交整批词条，请等待…"
        executor.execute {
            try {
                val result = store.importWords(confirmed.words, confirmed.title)
                handler.post {
                    if (!active) return@post
                    committing = false
                    batch = null
                    setBusy()
                    status.text = "导入完成"
                    preview.text = importResultText(result)
                }
            } catch (failure: SQLiteException) {
                handler.post {
                    if (!active) return@post
                    committing = false
                    setBusy()
                    status.text = "导入失败，整批写入已回滚"
                    preview.text = "本机词库读写失败，请检查存储空间。源文件未修改。"
                }
            }
        }
    }

    private fun importResultText(result: VocabImportResult): String =
        "新增 ${result.addedWords} 个单词，保留 ${result.retainedWords} 条已有或重复词条。\n" +
            "新增 ${result.addedQuestions} 道题，跳过 ${result.duplicateQuestions} 道重复题。\n\n" +
            "已有释义和复习进度保留。源文件保持原样。返回词库即可查看。"

    private fun setBusy() {
        chooseButton.isEnabled = !parsing && !committing
        packButton.isEnabled = !parsing && !committing && packFiles.isNotEmpty()
        path.isEnabled = !parsing && !committing
        parseButton.isEnabled = !parsing && !committing
        confirmButton.isEnabled = !parsing && !committing && batch != null
        backButton.isEnabled = !committing
        cancelButton.isEnabled = !committing
    }

    private fun cancelParsing() {
        generation++
        parseTask?.cancel(true)
        parseTask = null
        readingInput.getAndSet(null)?.let { input ->
            try { input.close() }
            catch (failure: IOException) { /* Read-only stream cleanup; the worker is already cancelled. */ }
        }
        parsing = false
    }

    private fun leave() {
        if (committing) {
            Toast.makeText(this, "已确认的整批导入正在提交，请稍候", Toast.LENGTH_SHORT).show()
            return
        }
        cancelParsing()
        finish()
    }

    @Deprecated("Legacy Activity back callback")
    override fun onBackPressed() { leave() }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("source_uri", selectedUri?.toString())
        outState.putString("source_path", path.text.toString())
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        if (parsing) {
            cancelParsing()
            batch = null
            setBusy()
            status.text = "解析已取消，未导入"
            preview.text = "返回页面后可重新解析源文件。"
        }
        super.onStop()
    }

    override fun onDestroy() {
        active = false
        cancelParsing()
        handler.removeCallbacksAndMessages(null)
        // A confirmed transaction finishes before the helper is closed; it is never reported as cancelled.
        executor.execute { store.close() }
        executor.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val CHOOSE_FILE = 1
        private const val FORMAT_HELP = "支持 UTF-8 JSON 词表 / 选择题，或带 word、meaning 表头的 CSV、TSV。\n\n" +
            "JSON 使用 title 和 words；每个词条可包含 questions。独立题库也可使用 questions，每题带 word。" +
            "answerIndex 从 0 开始。\n\n请选择 SD 文件或填写应用已可读的绝对路径。解析和预览不会写入词库。"
    }
}
