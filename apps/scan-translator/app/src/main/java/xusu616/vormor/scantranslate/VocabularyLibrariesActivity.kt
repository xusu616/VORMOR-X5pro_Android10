package xusu616.vormor.scantranslate

import android.content.Intent
import android.database.sqlite.SQLiteException
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors
import xusu616.vormor.scantranslate.vocab.VocabStore
import xusu616.vormor.scantranslate.vocab.VocabularyImportException
import xusu616.vormor.scantranslate.vocab.VocabularyImportParser
import xusu616.vormor.scantranslate.vocab.VocabularyLibrary
import xusu616.vormor.scantranslate.vocab.VocabularyLibraryIdentity

/** Select study sources without deleting words, shared review progress or SD documents. */
class VocabularyLibrariesActivity : WorkspaceActivity() {
    private lateinit var store: VocabStore
    private lateinit var status: TextView
    private lateinit var list: ListView
    private val worker = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var active = true
    private var busy = false
    private var files = emptyList<PlacedPack>()
    private var libraries = emptyList<VocabularyLibrary>()
    private var rows = emptyList<Row>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyOrientation(this)
        store = VocabStore(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.background)
            setPadding(d(8), d(6), d(8), d(6))
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(Ui.button(this, "返回").apply { setOnClickListener { finish() } }, LinearLayout.LayoutParams(d(60), d(38)))
        top.addView(Ui.text(this, "  选择词库", 18f), LinearLayout.LayoutParams(0, d(38), 1f))
        top.addView(Ui.button(this, "导入文件").apply {
            setOnClickListener { startActivity(Intent(this@VocabularyLibrariesActivity, VocabularyImportActivity::class.java)) }
        }, LinearLayout.LayoutParams(d(96), d(38)))
        root.addView(top)
        status = Ui.text(this, "正在读取词库和已放入的 SD 词表…", 13f)
        root.addView(status, LinearLayout.LayoutParams(-1, d(42)).apply { topMargin = d(4) })
        list = ListView(this).apply { dividerHeight = d(5) }
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        val slider = SeekBar(this).apply {
            max = 1000; contentDescription = "沿长轴滚动词库列表"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && rows.isNotEmpty()) list.setSelection(progress * (rows.size - 1) / 1000)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        root.addView(slider, LinearLayout.LayoutParams(-1, d(32)))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume(); Ui.applyOrientation(this); Ui.immersive(this)
        load()
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) Ui.immersive(this) }

    private fun load() {
        if (busy) return
        busy = true
        list.isEnabled = false
        worker.execute {
            try {
                val loadedLibraries = store.libraries()
                val loadedFiles = placedPacks()
                handler.post { if (active) {
                    libraries = loadedLibraries; files = loadedFiles; busy = false; render()
                } }
            } catch (_: SQLiteException) {
                handler.post { if (active) { busy = false; status.text = "词库读取失败，请检查存储空间后重新进入。" } }
            }
        }
    }

    private fun placedPacks(): List<PlacedPack> {
        val directory = File(filesDir, "vocabulary-packs")
        // Only one child directory; never scan the rest of the user's SD card.
        val candidates = directory.listFiles().orEmpty().flatMap { child ->
            if (child.isDirectory) child.listFiles().orEmpty().toList() else listOf(child)
        }.filter { it.isFile && it.canRead() && it.extension.lowercase(Locale.ROOT) in setOf("json", "csv", "tsv") }
            .sortedBy { it.relativeTo(directory).path }
        return candidates.map { file ->
            try {
                val batch = file.inputStream().use { VocabularyImportParser.parse(it, file.name) }
                PlacedPack(file, batch.title, VocabularyLibraryIdentity.key(batch), batch.words.size,
                    batch.words.sumOf { it.questions.size }, null)
            } catch (failure: VocabularyImportException) {
                PlacedPack(file, file.name, null, 0, 0, failure.message.orEmpty())
            } catch (_: IOException) {
                PlacedPack(file, file.name, null, 0, 0, "读取失败，请检查 SD 卡和文件。")
            } catch (_: SecurityException) {
                PlacedPack(file, file.name, null, 0, 0, "此文件不可读，请重新授权或选择路径。")
            }
        }
    }

    private fun render() {
        val matchedKeys = libraries.map { it.key }.toSet()
        rows = libraries.map { library -> Row(library, files.firstOrNull { it.key == library.key }) } +
            files.filter { it.key == null || it.key !in matchedKeys }.map { Row(null, it) }
        status.text = "启用的词库用于卡片和选择题；禁用只停止出题，保留词条和进度。\n" +
            "${libraries.count { it.enabled }} 个已启用 · ${files.size} 份 SD 文件；未分类内容可用原文件确认关联。"
        list.isEnabled = !busy
        list.adapter = object : BaseAdapter() {
            override fun getCount(): Int = rows.size
            override fun getItem(position: Int): Row = rows[position]
            override fun getItemId(position: Int): Long = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val row = rows[position]
                val library = row.library
                val file = row.file
                return LinearLayout(this@VocabularyLibrariesActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL; background = Ui.card()
                    setPadding(d(10), d(6), d(10), d(6))
                    val description = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                    description.addView(Ui.text(context, library?.title ?: checkNotNull(file).title, 17f))
                    val detail = when {
                        library != null -> "${library.wordCount} 词 · ${library.questionCount} 题" +
                            if (library.kind == "legacy") " · 来源未分类，保留原进度" else
                                if (library.kind == "legacy_source") " · 原有题目已知来源" else ""
                        file?.error != null -> file.error
                        else -> "${checkNotNull(file).wordCount} 条 · ${file.questionCount} 题 · 尚未导入 / 关联"
                    }
                    description.addView(Ui.text(context, detail, 13f))
                    addView(description, LinearLayout.LayoutParams(0, -2, 1f))
                    if (library != null) {
                        addView(CheckBox(context).apply {
                            text = "启用"; textSize = 16f; isChecked = library.enabled
                            isEnabled = !busy
                            contentDescription = "启用词库 ${library.title}"
                            setOnCheckedChangeListener { button, checked ->
                                if (!busy) { button.isEnabled = false; setEnabled(library.id, checked) }
                            }
                        }, LinearLayout.LayoutParams(d(100), d(46)))
                    } else if (file?.error == null) {
                        addView(Ui.button(context, "导入 / 关联").apply {
                            isEnabled = !busy
                            setOnClickListener {
                                startActivity(Intent(this@VocabularyLibrariesActivity, VocabularyImportActivity::class.java)
                                    .putExtra(VocabularyImportActivity.EXTRA_SOURCE_PATH, checkNotNull(file).file.absolutePath))
                            }
                        }, LinearLayout.LayoutParams(d(120), d(44)))
                    }
                }
            }
        }
    }

    private fun setEnabled(id: Long, enabled: Boolean) {
        busy = true; render()
        worker.execute {
            try {
                store.setLibraryEnabled(id, enabled)
            } catch (_: SQLiteException) {
                handler.post { if (active) {
                    busy = false; render(); status.text = "启用状态保存失败，显示的仍是之前状态；请检查存储空间。"
                } }
                return@execute
            }
            try {
                val loaded = store.libraries()
                handler.post { if (active) { libraries = loaded; busy = false; render() } }
            } catch (_: SQLiteException) {
                handler.post { if (active) {
                    // The preceding update succeeded; keep its confirmed flag even if statistics cannot refresh.
                    libraries = libraries.map { if (it.id == id) it.copy(enabled = enabled) else it }
                    busy = false; render()
                    status.text = "启用状态已保存；词库统计刷新失败，请检查存储后重新进入。"
                } }
            }
        }
    }

    override fun onDestroy() {
        active = false; handler.removeCallbacksAndMessages(null)
        worker.execute { store.close() }; worker.shutdown(); super.onDestroy()
    }

    private fun d(value: Int): Int = Ui.dp(this, value)
    private data class Row(val library: VocabularyLibrary?, val file: PlacedPack?)
    private data class PlacedPack(val file: File, val title: String, val key: String?, val wordCount: Int,
        val questionCount: Int, val error: String?)
}
