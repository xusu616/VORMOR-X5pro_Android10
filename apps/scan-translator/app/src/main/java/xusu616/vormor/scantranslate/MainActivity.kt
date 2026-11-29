package xusu616.vormor.scantranslate

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.transition.ChangeBounds
import android.transition.TransitionManager
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.Surface
import android.view.TextureView
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.FrameLayout
import android.widget.Toast
import java.util.concurrent.Executors
import java.util.concurrent.Future
import xusu616.vormor.scantranslate.backend.AiClient
import xusu616.vormor.scantranslate.backend.BackendException
import xusu616.vormor.scantranslate.backend.OcrEngine
import xusu616.vormor.scantranslate.backend.RequestCancelledException
import xusu616.vormor.scantranslate.backend.TranslationDirection
import xusu616.vormor.scantranslate.camera.ImageLoader
import xusu616.vormor.scantranslate.camera.InlineScanner
import xusu616.vormor.scantranslate.camera.GrayImage
import xusu616.vormor.scantranslate.camera.ScanBitmaps
import xusu616.vormor.scantranslate.camera.ScanGuideView
import xusu616.vormor.scantranslate.config.SettingsStore
import xusu616.vormor.scantranslate.config.SecretStorageException
import xusu616.vormor.scantranslate.config.ListenerMode
import xusu616.vormor.scantranslate.config.ModelStorage
import xusu616.vormor.scantranslate.config.OcrMode
import xusu616.vormor.scantranslate.config.ScanPane
import xusu616.vormor.scantranslate.service.StandbyService
import xusu616.vormor.scantranslate.vocab.VocabStore
import xusu616.vormor.scantranslate.speech.SpeechPlayer

class MainActivity : Activity() {
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        Ui.applyTheme(this)
    }

    private lateinit var source: EditText
    private lateinit var result: TextView
    private lateinit var status: TextView
    private lateinit var language: android.widget.Button
    private lateinit var translate: android.widget.Button
    private lateinit var standby: android.widget.Button
    private lateinit var ocr: OcrEngine
    private val executor = Executors.newSingleThreadExecutor()
    private val vocabularyWorker = Executors.newSingleThreadExecutor()
    private var speechPlayer: SpeechPlayer? = null
    private var work: Future<*>? = null
    @Volatile private var ai: AiClient? = null
    @Volatile private var generation = 0
    private var busy = false
    private var capturing = false
    private var pendingHold = false
    private var updatingInput = false
    private var configurationVersion = -1
    private var afterRootGranted: (() -> Unit)? = null
    private lateinit var contentRow: LinearLayout
    private lateinit var layoutRoot: LinearLayout
    private lateinit var inputPane: LinearLayout
    private lateinit var outputPane: LinearLayout
    private lateinit var previewPane: FrameLayout
    private lateinit var inputBody: FrameLayout
    private lateinit var sourceContainer: LinearLayout
    private lateinit var texture: TextureView
    private lateinit var scan: android.widget.Button
    private lateinit var scanner: InlineScanner
    private lateinit var scanStatus: TextView
    private lateinit var scanGuide: ScanGuideView
    private lateinit var captureIndicator: ScanCaptureIndicator
    private lateinit var navigationRail: LinearLayout
    private lateinit var navigationHandle: android.widget.Button
    private lateinit var finishOverlay: android.widget.Button
    private val navigationPreferences by lazy { getSharedPreferences("navigation_ui", MODE_PRIVATE) }
    private var expandRailDuringScan = false
    private lateinit var clear: android.widget.Button
    private var pendingScanner = false
    private var scannerStarted = false
    private var stopAfterOpen = false
    private var previewWidth = 0
    private var previewHeight = 0
    private var previewRotation = 0
    private var scanRevision = 0
    private var scanFinishing = false
    private var liveRevision = 0
    private var liveWork: Future<*>? = null
    private var liveBusy = false
    private var lastProgressAt = 0L
    private var lastPartialWarning: String? = null
    private lateinit var sourceBubbles: WordBubbleView
    private lateinit var resultBubbles: WordBubbleView
    private val scanListener: (Boolean) -> Unit = { pressed ->
        if (pressed && !capturing) openCamera(true)
        else if (!pressed && capturing && pendingHold) finishScan()
    }
    private val stateListener: (String) -> Unit = { refreshStandby() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyOrientation(this)
        ocr = OcrEngine(this)
        buildUi()
        createScanner()
        updatingInput = true
        source.setText(savedInstanceState?.getString("source") ?: "")
        updatingInput = false
        result.text = savedInstanceState?.getString("result") ?: "译文会显示在这里"
        configurationVersion = savedInstanceState?.getInt("configuration_version") ?: SettingsStore(this).configurationVersion()
        handleIntent(intent)
    }

    private fun buildUi() {
        val d = { value: Int -> Ui.dp(this, value) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Ui.background); setPadding(d(8), d(8), d(8), d(8))
            isFocusableInTouchMode = true
        }
        layoutRoot = root
        val rail = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        navigationRail = rail
        fun railButton(label: String, action: () -> Unit): android.widget.Button {
            val button = Ui.button(this, label).apply { setOnClickListener { action() } }
            if (rail.childCount > 0) {
                (rail.getChildAt(rail.childCount - 1).layoutParams as LinearLayout.LayoutParams).bottomMargin = d(7)
            }
            rail.addView(button, LinearLayout.LayoutParams(-1, 0, 1f))
            return button
        }
        railButton("收起") {
            check(navigationPreferences.edit().putBoolean("collapsed", true).commit()) { "无法保存侧栏偏好" }
            expandRailDuringScan = false; updateNavigationRail()
        }
        scan = railButton("扫描") { if (capturing) finishScan() else openCamera(false) }
        railButton("图片") {
            cancelWork(false)
            startActivity(Intent(this, ImageTranslateActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
        standby = railButton("待命") {
            val store = SettingsStore(this)
            val enabled = !store.isStandbyEnabled()
            val enable = {
                store.setStandby(true)
                startForegroundService(Intent(this, StandbyService::class.java))
                refreshStandby()
            }
            if (enabled && store.load(false).listenerMode == ListenerMode.ROOT) requestRoot(enable)
            else if (enabled) enable()
            else { store.setStandby(false); stopService(Intent(this, StandbyService::class.java)); refreshStandby() }
        }
        root.addView(rail, LinearLayout.LayoutParams(d(58), -1).apply { rightMargin = d(8) })
        contentRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(contentRow, LinearLayout.LayoutParams(0, -1, 1f))
        fun pane(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = Ui.card(); setPadding(d(12), d(8), d(12), d(8))
        }
        inputPane = pane()
        sourceContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val inputHeader = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        inputHeader.addView(Ui.text(this, "原文", 16f), LinearLayout.LayoutParams(0, d(36), 1f))
        clear = Ui.button(this, "清空").apply { setOnClickListener { cancelWork(); source.setText(""); result.text = "译文会显示在这里" } }
        inputHeader.addView(clear, LinearLayout.LayoutParams(d(58), d(32)))
        sourceContainer.addView(inputHeader)
        source = EditText(this).apply {
            hint = "扫描或输入要翻译的文字"; textSize = 17f; gravity = Gravity.TOP or Gravity.START
            setTextColor(Ui.ink); setHintTextColor(Ui.muted); background = null
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setPadding(0, d(6), 0, 0); contentDescription = "扫描原文"
        }
        val sourceArea = FrameLayout(this)
        sourceArea.addView(source, FrameLayout.LayoutParams(-1, -1))
        sourceBubbles = WordBubbleView(this).apply { onWordClick = { anchor, word -> showWord(anchor, word) } }
        val sourceBubbleScroll = ScrollView(this).apply { addView(sourceBubbles); visibility = View.GONE }
        sourceArea.addView(sourceBubbleScroll, FrameLayout.LayoutParams(-1, -1))
        sourceBubbleScroll.setOnLongClickListener {
            if (!capturing) { sourceBubbleScroll.visibility = View.GONE; source.visibility = View.VISIBLE; source.requestFocus() }
            true
        }
        sourceContainer.addView(sourceArea, LinearLayout.LayoutParams(-1, 0, 1f))
        inputBody = FrameLayout(this)
        inputBody.addView(sourceContainer, FrameLayout.LayoutParams(-1, -1))
        previewPane = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); visibility = View.GONE }
        texture = TextureView(this).apply {
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) { startInlineCamera(); fitInlinePreview() }
                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) { fitInlinePreview() }
                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                    // Do not change visibility/detach views inside TextureView's own release callback.
                    if (capturing) texture.post { if (capturing && !texture.isAvailable) cancelScan() }
                    return true
                }
                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
            }
        }
        previewPane.addView(texture, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        scanGuide = ScanGuideView(this)
        previewPane.addView(scanGuide, FrameLayout.LayoutParams(-1, -1))
        captureIndicator = ScanCaptureIndicator(this)
        previewPane.addView(captureIndicator,
            FrameLayout.LayoutParams(d(18), d(18), Gravity.TOP or Gravity.END).apply {
                topMargin = d(8); rightMargin = d(8)
            })
        scanStatus = TextView(this).apply {
            textSize = 12f; setTextColor(Color.WHITE); setBackgroundColor(0x99000000.toInt())
            setPadding(d(6), d(4), d(6), d(4)); maxLines = 2
        }
        previewPane.addView(scanStatus, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        previewPane.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitInlinePreview() }
        contentRow.addView(previewPane, LinearLayout.LayoutParams(0, -1, 1f).apply { rightMargin = d(8) })
        inputPane.addView(inputBody, LinearLayout.LayoutParams(-1, 0, 1f))
        status = Ui.text(this, "按扫描头，或导入图片", 12f).apply { setTextColor(Ui.muted); maxLines = 2 }
        inputPane.addView(status, LinearLayout.LayoutParams(-1, -2))
        contentRow.addView(inputPane, LinearLayout.LayoutParams(0, -1, 1f).apply { rightMargin = d(8) })
        outputPane = pane()
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(Ui.text(this, "译文", 16f), LinearLayout.LayoutParams(0, d(36), 1f))
        language = Ui.button(this, "中文").apply {
            setOnClickListener {
                val choices = arrayOf(TranslationDirection.AUTO_LABEL, "中文", "English", "日本語", "한국어", "Français", "Deutsch")
                Ui.showDialog(AlertDialog.Builder(this@MainActivity).setTitle("译为").setItems(choices) { _, index ->
                    cancelWork(false); result.text = "译文会显示在这里"
                    val store = SettingsStore(this@MainActivity)
                    store.setLanguage(choices[index]); configurationVersion = store.configurationVersion()
                    text = if (choices[index] == TranslationDirection.AUTO_LABEL) TranslationDirection.AUTO_SHORT_LABEL else choices[index]
                })
            }
        }
        header.addView(language, LinearLayout.LayoutParams(d(84), d(32)))
        outputPane.addView(header)
        result = Ui.text(this, "译文会显示在这里", 18f).apply { setTextIsSelectable(true); setPadding(0, d(6), 0, d(8)); contentDescription = "翻译结果" }
        val resultArea = FrameLayout(this)
        resultArea.addView(ScrollView(this).apply { addView(result) }, FrameLayout.LayoutParams(-1, -1))
        resultBubbles = WordBubbleView(this).apply { onWordClick = { anchor, word -> showWord(anchor, word) } }
        val resultBubbleScroll = ScrollView(this).apply { addView(resultBubbles); visibility = View.GONE }
        resultArea.addView(resultBubbleScroll, FrameLayout.LayoutParams(-1, -1))
        outputPane.addView(resultArea, LinearLayout.LayoutParams(-1, 0, 1f))
        fun showBubbles(value: String, textView: TextView, scroll: ScrollView, bubbles: WordBubbleView) {
            val english = Regex("[A-Za-z]").containsMatchIn(value)
            if (english) bubbles.setText(value)
            scroll.visibility = if (english) View.VISIBLE else View.GONE
            textView.visibility = if (english) View.INVISIBLE else View.VISIBLE
        }
        result.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(text: android.text.Editable?) { showBubbles(result.text.toString(), result, resultBubbleScroll, resultBubbles) }
        })
        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        actions.addView(Ui.button(this, "复制").apply { setOnClickListener {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("译文", result.text))
            Toast.makeText(this@MainActivity, "已复制译文", Toast.LENGTH_SHORT).show()
        } }, LinearLayout.LayoutParams(d(64), d(38)).apply { rightMargin = d(8) })
        translate = Ui.button(this, "翻译", true).apply { setOnClickListener { if (busy) cancelWork() else translateText() } }
        actions.addView(translate, LinearLayout.LayoutParams(0, d(38), 1f))
        outputPane.addView(actions)
        contentRow.addView(outputPane, LinearLayout.LayoutParams(0, -1, 1.05f))
        val screen = FrameLayout(this)
        screen.addView(root, FrameLayout.LayoutParams(-1, -1))
        navigationHandle = Ui.button(this, "›").apply {
            contentDescription = "展开侧栏"
            setOnClickListener {
                if (capturing) expandRailDuringScan = true
                else check(navigationPreferences.edit().putBoolean("collapsed", false).commit()) { "无法保存侧栏偏好" }
                updateNavigationRail()
            }
        }
        screen.addView(navigationHandle, FrameLayout.LayoutParams(d(24), d(36), Gravity.START or Gravity.CENTER_VERTICAL))
        finishOverlay = Ui.button(this, "完成").apply { setOnClickListener { finishScan() } }
        screen.addView(finishOverlay, FrameLayout.LayoutParams(d(48), d(34), Gravity.START or Gravity.BOTTOM).apply {
            leftMargin = d(8); bottomMargin = d(8)
        })
        setContentView(screen)
        updateNavigationRail()
        root.requestFocus()
        source.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(text: android.text.Editable?) {
                if (updatingInput || !source.hasFocus()) showBubbles(source.text.toString(), source, sourceBubbleScroll, sourceBubbles)
                if (!updatingInput) {
                    if (busy) cancelWork(false)
                    result.text = "译文会显示在这里"
                    status.text = "点击翻译，或按扫描头继续识别"
                }
            }
        })
        source.setOnFocusChangeListener { _, focused ->
            if (!focused) showBubbles(source.text.toString(), source, sourceBubbleScroll, sourceBubbles)
        }
    }

    private fun showWord(anchor: View, word: String) {
        val theme = android.view.ContextThemeWrapper(this, R.style.WordPopupTheme)
        android.widget.PopupMenu(theme, anchor).apply {
            menu.add(0, 0, 0, "复制 $word")
            menu.add(0, 2, 1, "加入生词")
            menu.add(0, 3, 2, "朗读 $word")
            if (!capturing) menu.add(0, 1, 3, "编辑原文")
            setOnMenuItemClickListener { item ->
            when (item.itemId) {
            0 -> getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("单词", word))
            2 -> addVocabulary(word)
            3 -> speak(word)
            1 -> if (!capturing) {
                val editor = EditText(this@MainActivity).apply { setText(source.text); setTextColor(Ui.ink) }
                Ui.showDialog(AlertDialog.Builder(this@MainActivity).setTitle("编辑原文").setView(editor).setPositiveButton("保存") { _, _ -> source.setText(editor.text) }.setNegativeButton("取消", null))
            }
            }
            true
            }
            setOnDismissListener { Ui.immersive(this@MainActivity) }
        }.show()
    }

    private fun addVocabulary(word: String) {
        val meaning = EditText(this).apply { hint = "释义（可稍后在生词本编辑）"; setTextColor(Ui.ink) }
        Ui.showDialog(AlertDialog.Builder(this).setTitle(word).setView(meaning)
            .setPositiveButton("加入生词") { _, _ ->
                val definition = meaning.text.toString().trim()
                vocabularyWorker.execute {
                    try {
                        val added = VocabStore(this).use { it.add(word, definition).added }
                        runOnUiThread { if (!isDestroyed) Toast.makeText(this,
                            if (added) "已加入生词" else "生词本已有这个词", Toast.LENGTH_SHORT).show() }
                    } catch (_: android.database.sqlite.SQLiteException) {
                        runOnUiThread { if (!isDestroyed) Toast.makeText(this, "无法保存生词，请检查存储空间", Toast.LENGTH_LONG).show() }
                    }
                }
            }.setNegativeButton("取消", null))
    }

    private fun speak(text: String) {
        if (text.isBlank() || text == "译文会显示在这里") { status.text = "请先识别或翻译文字"; return }
        val player = speechPlayer ?: SpeechPlayer(this,
            onState = { message -> runOnUiThread { if (!isDestroyed) status.text = message } },
            onError = { message -> runOnUiThread { if (!isDestroyed) { status.text = message; Toast.makeText(this, message, Toast.LENGTH_LONG).show() } } }
        ).also { speechPlayer = it }
        player.speak(text)
    }

    override fun onResume() {
        super.onResume(); Ui.applyOrientation(this); Ui.immersive(this)
        ScanSignal.addListener(scanListener); ScanSignal.addStatusListener(stateListener)
        val store = SettingsStore(this)
        if (store.isStandbyEnabled() && !StandbyService.running) startForegroundService(Intent(this, StandbyService::class.java))
        if (configurationVersion != store.configurationVersion()) {
            cancelWork(false); result.text = "译文会显示在这里"
            configurationVersion = store.configurationVersion()
        }
        val targetLanguage = store.load(false).targetLanguage
        language.text = if (targetLanguage == TranslationDirection.AUTO_LABEL) TranslationDirection.AUTO_SHORT_LABEL else targetLanguage
        refreshStandby()
        updateNavigationRail()
    }
    override fun onPause() {
        if (capturing) cancelScan()
        speechPlayer?.close(); speechPlayer = null
        ScanSignal.removeListener(scanListener); ScanSignal.removeStatusListener(stateListener)
        super.onPause()
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Ui.immersive(this)
    }
    private fun refreshStandby() {
        val enabled = SettingsStore(this).isStandbyEnabled()
        standby.text = if (enabled) "停用" else "待命"
        standby.contentDescription = if (enabled) "停止后台待命" else "开启后台待命"
        if (!busy && !capturing) status.text = if (enabled) ScanSignal.standbyStatus else "按住扫描头滑动，松开识别"
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); handleIntent(intent) }
    private fun handleIntent(intent: Intent) {
        if (intent.action == SCAN_ACTION && SettingsStore(this).isStandbyEnabled() && ScanSignal.hasRecentPress()) openCamera(true)
        if (intent.action == MANUAL_SCAN_ACTION) openCamera(false)
        if (intent.action == TOGGLE_STANDBY_ACTION) standby.performClick()
        intent.action = null
    }
    private fun openCamera(hold: Boolean) {
        if (ScanTestHooks.interceptCapture(this)) { status.text = "扫描事件测试通过（未开启镜头）"; return }
        if (capturing) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            pendingHold = hold; requestPermissions(arrayOf(Manifest.permission.CAMERA), CAMERA_PERMISSION); return
        }
        cancelWork(false); scanRevision++; liveWork?.cancel(true); liveWork = null
        capturing = true; scanFinishing = false; pendingHold = hold; pendingScanner = true; scannerStarted = false; stopAfterOpen = hold && !ScanSignal.pressed
        expandRailDuringScan = false
        invalidateLiveWork(); lastProgressAt = 0; lastPartialWarning = null
        ScanSignal.captureOpening = true
        source.clearFocus()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(source.windowToken, 0)
        source.isEnabled = false; clear.isEnabled = false; language.isEnabled = false; translate.isEnabled = false
        scan.text = "完成"
        setScanLayout(true)
        updateNavigationRail()
        status.text = "按住贴纸滑动，松开后识别"
        scanStatus.text = "正在连接扫描头…"
        startInlineCamera()
    }

    private fun createScanner() {
        scanner = InlineScanner(cacheDir,
            onReady = { width, height, direction, light ->
                previewWidth = width; previewHeight = height; previewRotation = direction.previewDegrees
                texture.scaleX = if (direction.unmirrorPreview) -1f else 1f
                fitInlinePreview(); ScanSignal.captureOpening = false
                scanStatus.text = if (light) "照明已开启，沿文字缓慢滑动" else "镜头未开启照明，请检查光线"
                if (stopAfterOpen) scanner.finish()
            },
            onProgress = { message, width, frames ->
                val now = android.os.SystemClock.uptimeMillis()
                if (capturing && !scanFinishing && now - lastProgressAt >= 200) {
                    lastProgressAt = now
                    scanStatus.text = message
                }
            },
            onPartial = { image -> if (capturing && !scanFinishing) recognizePartial(image) },
            onFrameRetained = { if (capturing && captureIndicator.visibility == View.VISIBLE) captureIndicator.pulse() },
            onComplete = { image ->
                if (capturing) {
                    endScanUi()
                    recognize(scanSegments = image.segments) {
                        ScanBitmaps.fromGray(image.width, image.height, image.pixels)
                    }
                }
            },
            onFailure = { message -> if (capturing) { endScanUi(); status.text = message } }
        )
    }

    private fun startInlineCamera() {
        if (!capturing || !pendingScanner || !texture.isAvailable) return
        pendingScanner = false; scannerStarted = true
        val settings = SettingsStore(this).load(false)
        val degrees = when (windowManager.defaultDisplay.rotation) {
            Surface.ROTATION_0 -> 0; Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180; Surface.ROTATION_270 -> 270
            else -> error("Invalid display rotation")
        }
        captureIndicator.reset()
        captureIndicator.visibility = if (settings.showCaptureIndicator) View.VISIBLE else View.GONE
        scanner.start(checkNotNull(texture.surfaceTexture), settings.cameraId, degrees, settings.liveScanText,
            captureIntervalMillis = settings.scanCaptureRate.intervalMs)
    }

    private fun fitInlinePreview() {
        if (previewWidth <= 0 || previewPane.width <= 0 || previewPane.height <= 0) return
        val rotated = previewRotation % 180 != 0
        val width = if (rotated) previewHeight else previewWidth
        val height = if (rotated) previewWidth else previewHeight
        val settings = SettingsStore(this).load(false)
        val scale = if (settings.cropScanPreview) maxOf(previewPane.width.toFloat() / width, previewPane.height.toFloat() / height)
            else minOf(previewPane.width.toFloat() / width, previewPane.height.toFloat() / height)
        val viewWidth = (width * scale).toInt(); val viewHeight = (height * scale).toInt()
        if (texture.width != viewWidth || texture.height != viewHeight)
            texture.layoutParams = FrameLayout.LayoutParams(viewWidth, viewHeight, Gravity.CENTER)
        val left = (previewPane.width - viewWidth) / 2f
        val top = (previewPane.height - viewHeight) / 2f
        scanGuide.previewBounds = android.graphics.RectF(left, top, left + viewWidth, top + viewHeight)
    }

    private fun finishScan() {
        if (!capturing) return
        if (scanFinishing) return
        scanFinishing = true; stopAfterOpen = true; scan.isEnabled = false
        invalidateLiveWork()
        if (scannerStarted) scanner.finish()
        scanStatus.text = "正在完成拼接…"
    }

    private fun cancelScan() { scanner.cancel(); endScanUi() }
    private fun endScanUi() {
        scanRevision++; invalidateLiveWork()
        capturing = false; pendingScanner = false; scannerStarted = false; ScanSignal.captureOpening = false
        scanFinishing = false
        source.isEnabled = true; clear.isEnabled = true; language.isEnabled = true; translate.isEnabled = true
        scan.isEnabled = true; scan.text = "扫描"
        captureIndicator.reset()
        setScanLayout(false)
        updateNavigationRail()
    }

    private fun updateNavigationRail() {
        val collapsed = navigationPreferences.getBoolean("collapsed", false) || (capturing && !expandRailDuringScan)
        if (layoutRoot.isLaidOut && (navigationRail.visibility == View.VISIBLE) == collapsed) {
            TransitionManager.beginDelayedTransition(layoutRoot, ChangeBounds().apply { duration = 160 })
        }
        navigationRail.visibility = if (collapsed) View.GONE else View.VISIBLE
        navigationHandle.visibility = if (collapsed) View.VISIBLE else View.GONE
        finishOverlay.visibility = if (collapsed && capturing) View.VISIBLE else View.GONE
    }

    private fun setScanLayout(scanning: Boolean) {
        val settings = SettingsStore(this).load(false)
        val threePanes = scanning && settings.scanPane == ScanPane.BOTH
        TransitionManager.beginDelayedTransition(layoutRoot, ChangeBounds().apply { duration = 160 })
        // TextureView remains attached to the same parent for the Activity's entire lifetime.
        val cameraPercent = settings.scanPreviewPercent.toFloat()
        (previewPane.layoutParams as LinearLayout.LayoutParams).weight = cameraPercent
        previewPane.visibility = if (scanning) View.VISIBLE else View.GONE
        inputPane.visibility = if (!scanning || settings.scanPane != ScanPane.TRANSLATION) View.VISIBLE else View.GONE
        outputPane.visibility = if (!scanning || settings.scanPane != ScanPane.SOURCE) View.VISIBLE else View.GONE
        (inputPane.layoutParams as LinearLayout.LayoutParams).weight = when { !scanning -> 1f; threePanes -> settings.scanSourceEndPercent - cameraPercent; else -> 100 - cameraPercent }
        (outputPane.layoutParams as LinearLayout.LayoutParams).weight = when { !scanning -> 1.05f; threePanes -> 100f - settings.scanSourceEndPercent; else -> 100 - cameraPercent }
        contentRow.requestLayout()
    }

    private fun invalidateLiveWork() {
        liveRevision++; liveWork?.cancel(true); liveWork = null; liveBusy = false
        ocr.cancel(); ai?.cancel()
    }

    private fun recognizePartial(image: GrayImage) {
        if (liveBusy) return
        val session = scanRevision
        val request = ++liveRevision
        val store = SettingsStore(this)
        val settings = try { store.load() } catch (failure: SecretStorageException) { status.text = failure.message; return }
        liveBusy = true
        liveWork = executor.submit {
            try {
                val bitmap = ScanBitmaps.fromGray(image.width, image.height, image.pixels)
                val translateLive = settings.autoTranslate && settings.scanPane != ScanPane.SOURCE
                val recognized = try {
                    ocr.recognizeWithTranslation(bitmap, settings.ocr, settings.api,
                        targetLanguage = settings.targetLanguage,
                        autoTranslate = translateLive,
                        combineAiOcrAndTranslation = settings.combineAiOcrAndTranslation,
                        modelStorage = settings.modelStorage, layout = settings.ocrLayout,
                        reuseAiConfig = settings.ocrUseAiFallback, segments = image.segments)
                } finally { bitmap.recycle() }
                val text = recognized.text
                if (Thread.currentThread().isInterrupted) throw RequestCancelledException()
                runOnUiThread { if (capturing && !scanFinishing && session == scanRevision && request == liveRevision) {
                    updatingInput = true; source.setText(text); updatingInput = false
                    result.text = recognized.translation ?: "等待当前原文翻译…"
                } }
                if (translateLive && recognized.translation == null) {
                    val client = AiClient(settings.api); ai = client
                    try {
                        val answer = client.translate(text, settings.targetLanguage)
                        runOnUiThread { if (capturing && !scanFinishing && session == scanRevision && request == liveRevision) result.text = answer }
                    } finally { client.close(); ai = null }
                }
            } catch (_: RequestCancelledException) { }
            catch (failure: BackendException) { runOnUiThread {
                if (capturing && !scanFinishing && session == scanRevision && request == liveRevision) {
                    val message = failure.message.orEmpty()
                    status.text = message
                    if (lastPartialWarning != message) {
                        lastPartialWarning = message
                        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    }
                }
            } }
            finally { runOnUiThread { if (request == liveRevision) liveBusy = false } }
        }
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CAMERA_PERMISSION) {
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamera(pendingHold)
            else status.text = "需要相机权限才能扫描；仍可导入图片或输入文字"
        }
    }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == ROOT_PERMISSION) {
            val continuation = afterRootGranted; afterRootGranted = null
            if (resultCode == RESULT_OK) continuation?.invoke()
            else status.text = "未获 Root 授权；可在设置中选择无障碍或内部模型"
            return
        }
        if (resultCode != RESULT_OK) {
            data?.getStringExtra("capture_error")?.let { status.text = it }; return
        }
        if (requestCode == PICK_IMAGE) {
            val uri = data?.data ?: return
            recognize { ImageLoader.load(this, uri) }
        }
    }

    private fun translateText() {
        val text = source.text.toString()
        if (text.isBlank()) { status.text = "请先输入或扫描文字"; return }
        submit("翻译中…") { id ->
            val settings = SettingsStore(this).load()
            val client = AiClient(settings.api); ai = client
            try { checkWork(id); val answer = client.translate(text, settings.targetLanguage); publish(id) { result.text = answer; status.text = "翻译完成" } }
            finally { client.close(); ai = null }
        }
    }
    private fun requestRoot(action: () -> Unit) {
        if (afterRootGranted != null) return
        afterRootGranted = action
        startActivityForResult(Intent(this, RootAccessActivity::class.java), ROOT_PERMISSION)
    }
    private fun recognize(rootChecked: Boolean = false, scanSegments: Int? = null, image: () -> Bitmap) {
        val configuration = SettingsStore(this).load(false)
        val modelDirectory = java.io.File("/data/sdext2/scan-translator/ocr-models/tessdata")
        if (!rootChecked && configuration.ocr.mode == OcrMode.LOCAL && configuration.modelStorage == ModelStorage.APPS2SD &&
            !(modelDirectory.isDirectory && modelDirectory.canRead() && modelDirectory.canWrite())) {
            requestRoot { recognize(rootChecked = true, scanSegments = scanSegments, image = image) }
            return
        }
        val scanSummary = if (scanSegments != null) "已保留 $scanSegments 段 · " else ""
        submit(scanSummary + "识别中…") { id ->
            val settings = SettingsStore(this).load()
            val bitmap = image()
            val recognized = try {
                checkWork(id)
                ocr.recognizeWithTranslation(bitmap, settings.ocr, settings.api,
                    targetLanguage = settings.targetLanguage,
                    autoTranslate = settings.autoTranslate,
                    combineAiOcrAndTranslation = settings.combineAiOcrAndTranslation,
                    modelStorage = settings.modelStorage, layout = settings.ocrLayout,
                    reuseAiConfig = settings.ocrUseAiFallback, segments = scanSegments ?: 1)
            } finally { bitmap.recycle() }
            val text = recognized.text
            checkWork(id)
            publish(id) {
                updatingInput = true; source.setText(text); updatingInput = false
                result.text = recognized.translation ?: "译文会显示在这里"
                status.text = scanSummary + (if (recognized.translation != null) "识别并翻译完成" else "识别完成")
            }
            if (recognized.translation != null) return@submit
            if (settings.autoTranslate && settings.api.baseUrl.isNotBlank() && settings.api.model.isNotBlank()) {
                publish(id) { status.text = scanSummary + "翻译中…" }
                val client = AiClient(settings.api); ai = client
                try { checkWork(id); val answer = client.translate(text, settings.targetLanguage); publish(id) { result.text = answer; status.text = scanSummary + "识别并翻译完成" } }
                finally { client.close(); ai = null }
            } else if (settings.autoTranslate) publish(id) { status.text = scanSummary + "已识别文字，请在设置中填写 AI 地址和模型" }
        }
    }
    private fun submit(label: String, action: (Int) -> Unit) {
        cancelWork(false); val id = ++generation; busy = true; translate.text = "取消"; status.text = label
        work = executor.submit {
            try { checkWork(id); action(id) }
            catch (_: RequestCancelledException) { }
            catch (failure: BackendException) { publish(id) { status.text = failure.message; Toast.makeText(this, failure.message, Toast.LENGTH_LONG).show() } }
            catch (failure: SecretStorageException) { publish(id) { status.text = failure.message } }
            catch (failure: java.io.IOException) { publish(id) { status.text = "无法读取图片，请重新选择" } }
            finally { publish(id) { busy = false; translate.text = "翻译" } }
        }
    }
    private fun publish(id: Int, action: () -> Unit) { runOnUiThread { if (id == generation && !isDestroyed) action() } }
    private fun checkWork(id: Int) { if (id != generation || Thread.currentThread().isInterrupted) throw RequestCancelledException() }
    private fun cancelWork(show: Boolean = true) {
        generation++; ai?.cancel(); ocr.cancel(); work?.cancel(true); work = null
        busy = false; if (::translate.isInitialized) translate.text = "翻译"
        if (show && ::status.isInitialized) status.text = "已取消"
    }
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (ScanKeyMatcher.matches(event, SettingsStore(this).load(false))) {
            if (event.repeatCount == 0) ScanSignal.update(true); return true
        }
        return super.onKeyDown(keyCode, event)
    }
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (ScanKeyMatcher.matches(event, SettingsStore(this).load(false))) { ScanSignal.update(false); return true }
        return super.onKeyUp(keyCode, event)
    }
    override fun onBackPressed() {
        if (capturing) { cancelScan(); status.text = "扫描已取消" }
        else { cancelWork(false); startActivity(Intent(this, MenuActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
    }
    override fun onSaveInstanceState(outState: Bundle) { outState.putString("source", source.text.toString()); outState.putString("result", result.text.toString()); outState.putInt("configuration_version", configurationVersion); super.onSaveInstanceState(outState) }
    override fun onDestroy() { scanner.destroy(); cancelWork(false); speechPlayer?.close(); vocabularyWorker.shutdownNow(); executor.shutdownNow(); super.onDestroy() }
    companion object {
        const val SCAN_ACTION = "xusu616.vormor.scantranslate.SCAN"
        const val MANUAL_SCAN_ACTION = "xusu616.vormor.scantranslate.MANUAL_SCAN"
        const val TOGGLE_STANDBY_ACTION = "xusu616.vormor.scantranslate.TOGGLE_STANDBY"
        private const val PICK_IMAGE = 10; private const val CAMERA_PERMISSION = 12; private const val ROOT_PERMISSION = 13
    }
}
