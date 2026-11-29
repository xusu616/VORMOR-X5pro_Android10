package xusu616.vormor.scantranslate

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import xusu616.vormor.scantranslate.config.SecretStorageException
import xusu616.vormor.scantranslate.config.SettingsStore
import xusu616.vormor.scantranslate.config.TtsKind
import xusu616.vormor.scantranslate.config.TtsPreferences
import xusu616.vormor.scantranslate.config.TtsSettingsStore
import xusu616.vormor.scantranslate.config.TtsSettingsWriteException
import xusu616.vormor.scantranslate.backend.SpeechKeyPolicy

class TtsSettingsActivity : WorkspaceActivity() {
    private lateinit var directoryView: TextView
    private lateinit var refreshHint: () -> Unit
    private lateinit var refreshInstalledModel: () -> Unit
    private var installedModel: InstalledModelInfo? = null
    private var selectedTreeUri = ""
    private val storageExecutor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var active = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyOrientation(this)
        val store = TtsSettingsStore(this)
        var writeSecrets = false
        var readFinished = false
        var saving = false
        var keyReadError: String? = null
        val current = store.load(includeSecrets = false)
        val translationApi = SettingsStore(this).loadApi(includeSecrets = false)
        val hasExistingConfiguration = store.hasExistingConfiguration()
        var reuseWasChosen = store.hasApiKeyReusePreference()
        var applyingReuseDefault = false
        selectedTreeUri = savedInstanceState?.getString("selected_tree_uri") ?: current.localModelTreeUri
        val d = { value: Int -> Ui.dp(this, value) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(d(8), d(6), d(8), d(6)); setBackgroundColor(Ui.background)
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(Ui.button(this, "返回").apply { setOnClickListener { finish() } }, LinearLayout.LayoutParams(d(60), d(38)))
        top.addView(Ui.text(this, "  发音与 TTS 设置", 18f), LinearLayout.LayoutParams(0, d(38), 1f))
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(d(8), d(6), d(8), d(16)) }
        fun choice(label: String, entries: List<String>, position: Int): Spinner {
            content.addView(Ui.text(this, label, 14f))
            return Spinner(this).apply {
                adapter = ArrayAdapter(this@TtsSettingsActivity, android.R.layout.simple_spinner_dropdown_item, entries)
                setSelection(position); contentDescription = label
                content.addView(this, LinearLayout.LayoutParams(-1, d(42)))
            }
        }
        fun field(label: String, value: String, secret: Boolean = false): EditText {
            content.addView(Ui.text(this, label, 14f))
            return EditText(this).apply {
                setText(value); isSingleLine = true; textSize = 16f; contentDescription = label
                inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                content.addView(this, LinearLayout.LayoutParams(-1, d(44)))
            }
        }
        val kind = choice("发音方式", listOf("系统 TTS（默认）", "OpenAI 兼容语音接口", "DeepSeek 原生语音接口", "Seed TTS", "本地模型目录"), current.kind.ordinal)
        val engines = packageManager.queryIntentServices(Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0)
            .map { it.serviceInfo.packageName to it.loadLabel(packageManager).toString() }.distinctBy { it.first }.sortedBy { it.second }
        val enginePackages = mutableListOf("")
        val engineLabels = mutableListOf("系统默认引擎")
        engines.forEach { (packageName, label) -> enginePackages.add(packageName); engineLabels.add("$label（$packageName）") }
        if (current.enginePackage.isNotEmpty() && current.enginePackage !in enginePackages) {
            enginePackages.add(current.enginePackage); engineLabels.add("未安装：${current.enginePackage}")
        }
        val engine = choice("系统语音引擎", engineLabels, enginePackages.indexOf(current.enginePackage))
        val address = field("语音服务地址（完整接口或基础地址）", current.baseUrl)
        val model = field("语音模型或资源 ID（按服务协议填写）", current.model)
        val voice = field("音色 ID", current.voice)
        val reuseKey = CheckBox(this).apply {
            text = "复用翻译 API 密钥（同一服务）"; textSize = 16f
            isChecked = current.reuseTranslationApiKey
        }
        content.addView(reuseKey, LinearLayout.LayoutParams(-1, d(44)))
        val key = field("语音 API 密钥（独立 Keystore 加密保存）", "", true).apply { isEnabled = false }
        val keyStatus = Ui.text(this, "正在后台读取语音密钥；此时保存其他配置会保留原密钥。", 13f)
        content.addView(keyStatus)
        val deepSeekPreset = Ui.button(this, "填入 DeepSeek 原生语音示例").apply {
            setOnClickListener {
                kind.setSelection(TtsKind.DEEPSEEK_NATIVE.ordinal)
                address.setText("https://api.deepseek.com/v1/tools/tts"); voice.setText("stella")
                Toast.makeText(this@TtsSettingsActivity, "已填入官方端点和 stella 音色；可复用同一服务的翻译密钥", Toast.LENGTH_LONG).show()
            }
        }
        content.addView(deepSeekPreset, LinearLayout.LayoutParams(-1, d(42)))
        directoryView = Ui.text(this, "", 13f)
        content.addView(directoryView)
        val installedStatus = Ui.text(this, "正在检查已安装的本地模型…", 13f)
        val useInstalledModel = Ui.button(this, "使用已安装的本地模型").apply {
            isEnabled = false
            setOnClickListener {
                selectedTreeUri = INSTALLED_MODEL_URI
                kind.setSelection(TtsKind.LOCAL_MODEL.ordinal)
                updateDirectoryLabel()
                refreshHint()
            }
        }
        content.addView(useInstalledModel, LinearLayout.LayoutParams(-1, d(42)))
        content.addView(installedStatus)
        updateDirectoryLabel()
        val chooseDirectory = Ui.button(this, "选择本地模型目录（支持 SD 卡）").apply {
            setOnClickListener {
                try {
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                    ), PICK_MODEL_DIRECTORY)
                } catch (failure: ActivityNotFoundException) {
                    Toast.makeText(this@TtsSettingsActivity, "系统没有可用的目录选择器，请启用文档应用", Toast.LENGTH_LONG).show()
                }
            }
        }
        content.addView(chooseDirectory, LinearLayout.LayoutParams(-1, d(42)))
        val hint = Ui.text(this, "", 13f)
        content.addView(hint)
        fun updateHint() {
            val selected = current.copy(kind = TtsKind.entries[kind.selectedItemPosition], baseUrl = address.text.toString().trim())
            val supportsReuse = SpeechKeyPolicy.supportsTranslationKeyReuse(selected.kind)
            if (!reuseWasChosen) {
                applyingReuseDefault = true
                reuseKey.isChecked = SpeechKeyPolicy.reuseByDefault(selected, translationApi, hasExistingConfiguration)
                applyingReuseDefault = false
            }
            val sharing = supportsReuse && reuseKey.isChecked
            val compatible = sharing && SpeechKeyPolicy.canReuse(selected, translationApi)
            reuseKey.isEnabled = !saving && supportsReuse
            key.isEnabled = !saving && readFinished && writeSecrets && !sharing
            keyStatus.text = when {
                !readFinished -> "正在后台读取语音密钥；此时保存其他配置会保留原密钥。"
                keyReadError != null -> "$keyReadError；保存其他配置会保留原密文。"
                sharing && !compatible -> "翻译与语音地址须使用相同协议、主机和端口；不匹配时不会发送翻译密钥。"
                sharing -> "朗读时读取当前翻译密钥；已保存的独立语音密钥保持不变。"
                else -> "语音密钥使用独立 Keystore 加密保存。"
            }
            hint.text = when (selected.kind) {
                TtsKind.SYSTEM -> when {
                    engines.isEmpty() -> "未发现已安装的系统语音引擎。请先安装并配置可用的 TTS 引擎。"
                    enginePackages[engine.selectedItemPosition].isNotEmpty() && engines.none { it.first == enginePackages[engine.selectedItemPosition] } -> "所选引擎未安装，发音时会明确提示；请选择已安装引擎。"
                    else -> "使用已安装的系统引擎；发音能力及语言数据取决于该引擎。"
                }
                TtsKind.OPENAI_COMPAT -> "留空时使用 https://api.openai.com/v1、gpt-4o-mini-tts、alloy；可复用同一服务的翻译密钥，自建服务按其鉴权要求填写。"
                TtsKind.DEEPSEEK_NATIVE -> when {
                    voice.text.isNotBlank() && voice.text.toString().trim() !in listOf("stella", "tide") -> "DeepSeek 音色须为 stella 或 tide，留空使用 stella。"
                    sharing && !compatible -> "请填写与翻译相同的 DeepSeek 服务地址，或取消复用并填写独立语音密钥。"
                    readFinished && !sharing && key.text.isBlank() -> "尚未填写 DeepSeek 语音密钥。地址留空使用官方 /v1/tools/tts，音色留空使用 stella。"
                    else -> "原生协议使用 text、voice_id、format=wav；地址留空使用官方 /v1/tools/tts，音色留空使用 stella。"
                }
                TtsKind.SEED_TTS -> when {
                    model.text.isNotBlank() && model.text.toString().trim() !in listOf("seed-tts-2.0", "seed-icl-2.0") -> "资源 ID 请填 seed-tts-2.0 或 seed-icl-2.0，留空默认 seed-tts-2.0。"
                    voice.text.isBlank() || (readFinished && !sharing && key.text.isBlank()) -> "Seed TTS 尚未配置音色和语音密钥。地址可留空，模型栏作为资源 ID，默认 seed-tts-2.0。"
                    else -> "使用 X-Api-Key、X-Api-Resource-Id 和 req_params.speaker；地址留空使用官方单向流式接口。"
                }
                TtsKind.LOCAL_MODEL -> when {
                    selectedTreeUri.isEmpty() -> "尚未选择已解压的 sherpa-onnx VITS 模型目录。需要 ONNX、tokens.txt 和 lexicon.txt，可放在 SD 卡。"
                    selectedTreeUri == INSTALLED_MODEL_URI && installedModel == null -> "正在检查已安装模型及其实际目录。"
                    selectedTreeUri == INSTALLED_MODEL_URI && installedModel?.available == false -> "已安装模型文件不完整或无法读取；请安装完整模型，或手动选择自己的模型目录。"
                    selectedTreeUri == INSTALLED_MODEL_URI && model.text.isNotBlank() && model.text.toString().trim() !in checkNotNull(installedModel).modelFiles ->
                        "已安装的 ONNX：${checkNotNull(installedModel).modelFiles.joinToString()}。模型栏请填写其中的文件名；只有一个 ONNX 时可留空。"
                    voice.text.isNotBlank() && (voice.text.toString().trim().toIntOrNull() ?: -1) < 0 -> "本地音色填写数字 speaker ID，留空默认 0。"
                    else -> "选择含 ONNX、tokens.txt、lexicon.txt 的已解压 VITS 目录，如 vits-melo-tts-zh_en。多个 ONNX 时填写文件名；音色为数字 speaker ID（默认 0）。"
                }
            }
        }
        refreshHint = ::updateHint
        reuseKey.setOnCheckedChangeListener { _, _ ->
            if (!applyingReuseDefault) { reuseWasChosen = true; updateHint() }
        }
        val fieldListener = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { updateHint() }
            override fun afterTextChanged(s: Editable?) = Unit
        }
        listOf(address, model, voice, key).forEach { it.addTextChangedListener(fieldListener) }
        val selectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) { updateHint() }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        kind.onItemSelectedListener = selectedListener; engine.onItemSelectedListener = selectedListener
        updateHint()
        val resetKey = Ui.button(this, "重新设置语音密钥").apply {
            visibility = View.GONE
            setOnClickListener {
                Ui.showDialog(AlertDialog.Builder(this@TtsSettingsActivity)
                    .setMessage("重新输入并保存后将替换原语音密钥，留空会清除密钥。")
                    .setPositiveButton("重新输入") { _, _ -> writeSecrets = true; keyReadError = null; updateHint() }
                    .setNegativeButton("保留", null))
            }
        }
        content.addView(resetKey, LinearLayout.LayoutParams(-1, d(42)))
        val saveButton = Ui.button(this, "保存", true)
        fun setSaving(value: Boolean) {
            saving = value; saveButton.isEnabled = !value
            listOf(kind, engine, address, model, voice, deepSeekPreset, chooseDirectory, resetKey).forEach { it.isEnabled = !value }
            useInstalledModel.isEnabled = !value && installedModel?.available == true
            updateHint()
        }
        refreshInstalledModel = {
            storageExecutor.execute {
                val inspected = inspectInstalledModel()
                handler.post { if (active) {
                    installedModel = inspected
                    useInstalledModel.isEnabled = !saving && inspected.available
                    installedStatus.text = "已安装模型的实际目录：${inspected.path ?: "无法解析"}\n${inspected.description}"
                    updateDirectoryLabel(); updateHint()
                } }
            }
        }
        saveButton.setOnClickListener {
                val configured = TtsPreferences(
                    kind = TtsKind.entries[kind.selectedItemPosition], baseUrl = address.text.toString().trim(),
                    apiKey = key.text.toString(), model = model.text.toString().trim(), voice = voice.text.toString().trim(),
                    enginePackage = enginePackages[engine.selectedItemPosition], localModelTreeUri = selectedTreeUri,
                    reuseTranslationApiKey = reuseKey.isChecked
                )
                val persistSecrets = writeSecrets && !(configured.reuseTranslationApiKey && SpeechKeyPolicy.supportsTranslationKeyReuse(configured.kind))
                setSaving(true)
                storageExecutor.execute {
                    try {
                        store.save(configured, persistSecrets)
                        handler.post { if (active) { Toast.makeText(this@TtsSettingsActivity, "发音配置已保存", Toast.LENGTH_SHORT).show(); finish() } }
                    } catch (failure: SecretStorageException) {
                        handler.post { if (active) { setSaving(false); Ui.showDialog(AlertDialog.Builder(this@TtsSettingsActivity).setMessage(failure.message).setPositiveButton("知道了", null)) } }
                    } catch (failure: TtsSettingsWriteException) {
                        handler.post { if (active) { setSaving(false); Ui.showDialog(AlertDialog.Builder(this@TtsSettingsActivity).setMessage(failure.message).setPositiveButton("知道了", null)) } }
                    }
                }
        }
        top.addView(saveButton, LinearLayout.LayoutParams(d(64), d(38)))
        root.addView(top)
        root.addView(ScrollView(this).apply { addView(content) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        storageExecutor.execute {
            try {
                val savedKey = store.load().apiKey
                handler.post { if (active) {
                    readFinished = true; writeSecrets = true; key.setText(savedKey); updateHint()
                } }
            } catch (failure: SecretStorageException) {
                handler.post { if (active) {
                    readFinished = true; writeSecrets = false; key.isEnabled = false
                    keyReadError = failure.message
                    resetKey.visibility = View.VISIBLE; resetKey.isEnabled = !saving; updateHint()
                } }
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK_MODEL_DIRECTORY || resultCode != RESULT_OK) return
        val uri = data?.data
        if (uri == null) {
            Toast.makeText(this, "系统没有返回目录，保留原设置", Toast.LENGTH_LONG).show(); return
        }
        val readFlags = checkNotNull(data).flags and Intent.FLAG_GRANT_READ_URI_PERMISSION
        if (readFlags == 0) {
            Toast.makeText(this, "目录没有授予读取权限，保留原设置", Toast.LENGTH_LONG).show(); return
        }
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            selectedTreeUri = uri.toString()
            updateDirectoryLabel()
            refreshHint()
        } catch (failure: SecurityException) {
            Toast.makeText(this, "目录提供器没有授予持久读取权限，请重新选择", Toast.LENGTH_LONG).show()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) { outState.putString("selected_tree_uri", selectedTreeUri); super.onSaveInstanceState(outState) }
    override fun onResume() { super.onResume(); Ui.applyOrientation(this); Ui.immersive(this); refreshInstalledModel() }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) Ui.immersive(this) }
    override fun onDestroy() {
        active = false; handler.removeCallbacksAndMessages(null); storageExecutor.shutdown()
        super.onDestroy()
    }

    private fun updateDirectoryLabel() {
        directoryView.text = when (selectedTreeUri) {
            "" -> "本地模型目录：未选择"
            INSTALLED_MODEL_URI -> "当前使用已安装模型；实际目录：${installedModel?.path ?: "正在检查…"}"
            else -> "用户授权的模型目录：$selectedTreeUri"
        }
    }

    /** Only metadata is inspected here; loading ONNX remains the speech worker's responsibility. */
    private fun inspectInstalledModel(): InstalledModelInfo {
        val directory = File(filesDir, INSTALLED_MODEL_DIRECTORY)
        return try {
            val path = directory.canonicalPath
            if (!directory.isDirectory) {
                InstalledModelInfo(path, false, emptyList(), "尚未安装；不改变当前选择。")
            } else {
                val files = directory.listFiles()
                if (files == null) {
                    InstalledModelInfo(path, false, emptyList(), "无法读取模型目录。")
                } else {
                    val models = files.filter { it.isFile && it.extension == "onnx" && it.length() > 0 && it.canRead() }
                        .map { it.name }.sorted()
                    val complete = models.isNotEmpty() && listOf("tokens.txt", "lexicon.txt").all { name ->
                        File(directory, name).let { it.isFile && it.length() > 0 && it.canRead() }
                    }
                    InstalledModelInfo(path, complete, models, if (complete)
                        "所需文件已齐备，可明确选择；不会自动替换手动授权目录。" else
                        "模型文件不完整；需要非空 ONNX、tokens.txt 和 lexicon.txt。")
                }
            }
        } catch (_: IOException) {
            InstalledModelInfo(null, false, emptyList(), "无法解析实际目录，请检查存储挂载。")
        } catch (_: SecurityException) {
            InstalledModelInfo(null, false, emptyList(), "没有已安装模型目录的读取权限。")
        }
    }

    private data class InstalledModelInfo(val path: String?, val available: Boolean,
        val modelFiles: List<String>, val description: String)

    companion object {
        private const val PICK_MODEL_DIRECTORY = 701
        private const val INSTALLED_MODEL_URI = "app-model://default-vits"
        private const val INSTALLED_MODEL_DIRECTORY = "tts-models/default-vits"
    }
}
