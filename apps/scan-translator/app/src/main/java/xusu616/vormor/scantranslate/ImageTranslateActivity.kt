package xusu616.vormor.scantranslate

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import xusu616.vormor.scantranslate.backend.AiClient
import xusu616.vormor.scantranslate.backend.BackendException
import xusu616.vormor.scantranslate.backend.OcrEngine
import xusu616.vormor.scantranslate.backend.RequestCancelledException
import xusu616.vormor.scantranslate.backend.RecognitionResult
import xusu616.vormor.scantranslate.backend.TranslationCancellation
import xusu616.vormor.scantranslate.backend.TranslationMemo
import xusu616.vormor.scantranslate.camera.ImageLoader
import xusu616.vormor.scantranslate.camera.PictureAxisAlignment
import xusu616.vormor.scantranslate.config.OcrLayout
import xusu616.vormor.scantranslate.config.AppSettings
import xusu616.vormor.scantranslate.config.ImageTextDisplayMode
import xusu616.vormor.scantranslate.config.ImageWorkspaceSettingsStore
import xusu616.vormor.scantranslate.config.SecretStorageException
import xusu616.vormor.scantranslate.config.SettingsStore
import xusu616.vormor.scantranslate.speech.SpeechPlayer

/** Image-only workspace. Current input/crop live in memory; no image history is retained. */
class ImageTranslateActivity : Activity() {
    private enum class Tab { PICTURE, SOURCE, TRANSLATION }
    private class Task {
        @Volatile var cancelled = false
        var thread: Thread? = null
        var ocr: OcrEngine? = null
        var ai: AiClient? = null
        val translationCancellation = TranslationCancellation()
    }

    private data class RecognitionCache(val image: WorkspaceImage, val settings: AppSettings,
                                        val result: RecognitionResult)

    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var task: Task? = null
    private val translations = TranslationMemo()
    // Accessed only by the single worker. Image identity changes whenever input/crop is replaced.
    private var lastRecognition: RecognitionCache? = null
    private lateinit var cropView: ImageCropView
    private lateinit var textWorkspace: LinearLayout
    private lateinit var sourcePane: LinearLayout
    private lateinit var translationPane: LinearLayout
    private lateinit var textDivider: View
    private lateinit var sourceWords: WordBubbleView
    private lateinit var translationWords: WordBubbleView
    private lateinit var status: TextView
    private lateinit var recognizeButton: Button
    private lateinit var cropButton: Button
    private lateinit var pictureTab: Button
    private lateinit var sourceTab: Button
    private lateinit var translationTab: Button
    private lateinit var confirmCrop: Button
    private lateinit var cancelCrop: Button
    private lateinit var copySource: Button
    private lateinit var copyTranslation: Button
    private lateinit var translateResult: Button
    private var inputImage: WorkspaceImage? = null
    private var croppedImage: WorkspaceImage? = null
    private var cropRectangle: Rect? = null
    private var cropping = false
    private var selectedTab = Tab.PICTURE
    private var textDisplayMode = ImageTextDisplayMode.SIDE_BY_SIDE
    private var sourceText = ""
    private var translationText = ""
    private var pendingCameraUri: Uri? = null
    private var requestedCamera = false
    private var speechPlayer: SpeechPlayer? = null
    private val inputDirectory get() = File(cacheDir, "image-input")
    private val cameraFile get() = File(inputDirectory, "camera.jpg")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyOrientation(this)
        textDisplayMode = ImageWorkspaceSettingsStore(this).loadDisplayMode()
        pendingCameraUri = savedInstanceState?.getString("camera_uri")?.let(Uri::parse)
        requestedCamera = savedInstanceState?.getBoolean("camera_requested") ?: false
        buildUi()
    }

    private fun buildUi() {
        val d = { value: Int -> Ui.dp(this, value) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Ui.background)
            setPadding(d(8), d(8), d(8), d(8))
        }
        val rail = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun command(label: String, action: () -> Unit): Button {
            return Ui.button(this, label).apply {
                setOnClickListener { action() }
                if (rail.childCount > 0) {
                    (rail.getChildAt(rail.childCount - 1).layoutParams as LinearLayout.LayoutParams).bottomMargin = d(6)
                }
                rail.addView(this, LinearLayout.LayoutParams(-1, 0, 1f))
            }
        }
        command("返回") { finish() }
        command("拍照") { takePhoto() }
        command("选图") { chooseImage() }
        cropButton = command("裁剪") { beginCrop() }
        recognizeButton = command("识别") { if (task != null) cancelTask("已停止") else recognize() }
        root.addView(rail, LinearLayout.LayoutParams(d(58), -1).apply { rightMargin = d(8) })
        val workspace = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.card()
            setPadding(d(8), d(6), d(8), d(6))
        }
        val toolbar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        pictureTab = Ui.button(this, "图片").apply { setOnClickListener { selectedTab = Tab.PICTURE; render() } }
        sourceTab = Ui.button(this, "原文").apply { setOnClickListener { selectedTab = Tab.SOURCE; render() } }
        translationTab = Ui.button(this, "译文").apply { setOnClickListener { selectedTab = Tab.TRANSLATION; render() } }
        for (button in listOf(pictureTab, sourceTab, translationTab)) {
            toolbar.addView(button, LinearLayout.LayoutParams(d(60), d(34)).apply { rightMargin = d(6) })
        }
        toolbar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        translateResult = Ui.button(this, "翻译").apply { setOnClickListener { translateText() } }
        confirmCrop = Ui.button(this, "确认", true).apply { setOnClickListener { finishCrop() } }
        cancelCrop = Ui.button(this, "取消").apply { setOnClickListener { cancelCrop() } }
        for (button in listOf(translateResult, confirmCrop, cancelCrop)) {
            toolbar.addView(button, LinearLayout.LayoutParams(d(58), d(34)).apply { leftMargin = d(6) })
        }
        workspace.addView(toolbar)
        val content = FrameLayout(this)
        cropView = ImageCropView(this)
        textWorkspace = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sourcePane = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        translationPane = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun textHeader(pane: LinearLayout, label: String, value: () -> String): Button {
            val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            header.addView(Ui.text(this, label, 14f), LinearLayout.LayoutParams(0, -2, 1f))
            val copy = Ui.button(this, "复制").apply {
                maxLines = 1
                contentDescription = "复制$label"
                setOnClickListener { value().takeIf { it.isNotBlank() }?.let(::copyText) }
            }
            header.addView(copy, LinearLayout.LayoutParams(d(54), d(32)).apply { leftMargin = d(4) })
            pane.addView(header, LinearLayout.LayoutParams(-1, d(32)))
            return copy
        }
        copySource = textHeader(sourcePane, "原文") { sourceText }
        copyTranslation = textHeader(translationPane, "译文") { translationText }
        sourceWords = WordBubbleView(this).apply { onWordClick = { anchor, word -> showWord(anchor, word) } }
        translationWords = WordBubbleView(this).apply { onWordClick = { anchor, word -> showWord(anchor, word) } }
        fun wordScroll(words: WordBubbleView): ScrollView = ScrollView(this).apply {
            setPadding(d(4), d(6), d(4), d(6))
            addView(words, FrameLayout.LayoutParams(-1, -2))
        }
        sourcePane.addView(wordScroll(sourceWords), LinearLayout.LayoutParams(-1, 0, 1f))
        translationPane.addView(wordScroll(translationWords), LinearLayout.LayoutParams(-1, 0, 1f))
        textWorkspace.addView(sourcePane, LinearLayout.LayoutParams(0, -1, 1f))
        textDivider = View(this).apply { setBackgroundColor(android.graphics.Color.rgb(210, 224, 213)) }
        textWorkspace.addView(textDivider, LinearLayout.LayoutParams(d(1), -1).apply {
            leftMargin = d(6); rightMargin = d(6)
        })
        textWorkspace.addView(translationPane, LinearLayout.LayoutParams(0, -1, 1f))
        content.addView(cropView, FrameLayout.LayoutParams(-1, -1))
        content.addView(textWorkspace, FrameLayout.LayoutParams(-1, -1))
        workspace.addView(content, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = d(6) })
        status = Ui.text(this, "拍照或选图，然后裁剪、识别。", 12f).apply {
            setTextColor(Ui.muted); setPadding(d(4), d(4), d(4), 0)
        }
        workspace.addView(status, LinearLayout.LayoutParams(-1, -2))
        root.addView(workspace, LinearLayout.LayoutParams(0, -1, 1f))
        setContentView(root)
        render()
    }

    private fun render() {
        val hasImage = inputImage != null
        val showingImage = cropping || selectedTab == Tab.PICTURE
        val sideBySide = textDisplayMode == ImageTextDisplayMode.SIDE_BY_SIDE
        cropView.visibility = if (showingImage) View.VISIBLE else View.GONE
        textWorkspace.visibility = if (showingImage) View.GONE else View.VISIBLE
        sourcePane.visibility = if (sideBySide || selectedTab == Tab.SOURCE) View.VISIBLE else View.GONE
        translationPane.visibility = if (sideBySide || selectedTab == Tab.TRANSLATION) View.VISIBLE else View.GONE
        textDivider.visibility = if (sideBySide) View.VISIBLE else View.GONE
        // WordBubbleView keeps its existing children and page when text is unchanged.
        sourceWords.setText(sourceText)
        translationWords.setText(translationText)
        sourceTab.text = if (sideBySide) "文本" else "原文"
        sourceTab.contentDescription = sourceTab.text
        for ((button, tab) in listOf(pictureTab to Tab.PICTURE, sourceTab to Tab.SOURCE, translationTab to Tab.TRANSLATION)) {
            button.visibility = if (cropping || (sideBySide && tab == Tab.TRANSLATION)) View.GONE else View.VISIBLE
            val selected = selectedTab == tab || (sideBySide && tab == Tab.SOURCE && selectedTab == Tab.TRANSLATION)
            button.background = Ui.card(if (selected) Ui.green else android.graphics.Color.rgb(226, 237, 228))
            button.setTextColor(if (selected) android.graphics.Color.WHITE else Ui.green)
        }
        confirmCrop.visibility = if (cropping) View.VISIBLE else View.GONE
        cancelCrop.visibility = if (cropping) View.VISIBLE else View.GONE
        confirmCrop.isEnabled = task == null
        copySource.isEnabled = sourceText.isNotBlank()
        copyTranslation.isEnabled = translationText.isNotBlank()
        translateResult.visibility = if (!showingImage) View.VISIBLE else View.GONE
        translateResult.isEnabled = sourceText.isNotBlank() && task == null
        cropButton.isEnabled = hasImage && !cropping && task == null
        recognizeButton.isEnabled = task != null || (hasImage && !cropping)
        recognizeButton.text = if (task == null) "识别" else "停止"
    }

    private fun chooseImage() {
        cancelTask()
        cancelCrop()
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                .setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), PICK_IMAGE)
        } catch (_: ActivityNotFoundException) {
            status.text = "系统没有可用的图片选择器。"
        }
    }

    private fun takePhoto() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestedCamera = true
            requestPermissions(arrayOf(Manifest.permission.CAMERA), CAMERA_PERMISSION)
            return
        }
        cancelTask()
        cancelCrop()
        runTask("正在准备拍照…") { operation ->
            ensureDirectory()
            cameraFile.outputStream().use { }
            checkCancelled(operation)
            val uri = FileProvider.getUriForFile(this, "$packageName.imageinput", cameraFile)
            publish(operation) {
                pendingCameraUri = uri
                completeTask(operation)
                try {
                    startActivityForResult(Intent(this, ImageCameraActivity::class.java)
                        .putExtra(MediaStore.EXTRA_OUTPUT, uri)
                        .apply { clipData = ClipData.newRawUri("camera-output", uri) }
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION), TAKE_PHOTO)
                } catch (_: ActivityNotFoundException) {
                    releaseCameraPermission()
                    status.text = "拍照应用已不可用，请重新选择。"
                } catch (_: SecurityException) {
                    releaseCameraPermission()
                    status.text = "系统拒绝向拍照应用提供临时图片文件。"
                }
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CAMERA_PERMISSION && requestedCamera) {
            requestedCamera = false
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) takePhoto()
            else status.text = "拍照需要相机权限；仍可从文件选择图片。"
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == TAKE_PHOTO) {
            releaseCameraPermission()
            if (resultCode == RESULT_OK) importImage(true) { ImageLoader.loadFile(cameraFile.absolutePath) }
            else {
                status.text = "已取消拍照，保留当前图片。"
                executor.execute {
                    try { deleteCameraFile() }
                    catch (_: IOException) {
                        runOnUiThread { if (!isFinishing && !isDestroyed) Toast.makeText(this,
                            "本次拍照临时文件暂时无法删除；下次拍照会覆盖它。", Toast.LENGTH_LONG).show() }
                    }
                }
            }
        } else if (requestCode == PICK_IMAGE) {
            if (resultCode != RESULT_OK) { status.text = "已取消选图，保留当前图片。"; return }
            val uri = data?.data
            if (uri == null) { status.text = "图片选择器没有返回图片地址。"; return }
            importImage { ImageLoader.load(this, uri) }
        }
    }

    private fun releaseCameraPermission() {
        pendingCameraUri?.let { revokeUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        pendingCameraUri = null
    }

    private fun importImage(fromCamera: Boolean = false, load: () -> Bitmap) {
        cancelTask()
        runTask("正在载入图片…") { operation ->
            val loaded = load()
            // Align the complete bitmap once on import. Crop coordinates are
            // thereafter owned by this aligned bitmap, not by view dimensions.
            val image = WorkspaceImage(ImageLoader.rotate(loaded,
                PictureAxisAlignment.initialDegrees(loaded.width, loaded.height)))
            var transferred = false
            try {
                checkCancelled(operation)
                if (fromCamera) deleteCameraFile()
                publish(operation, image::close) {
                    cropView.setImage(null)
                    croppedImage?.close(); croppedImage = null
                    inputImage?.close(); inputImage = image
                    cropRectangle = null
                    sourceText = ""; translationText = ""
                    completeTask(operation)
                    beginCrop()
                    status.text = "拖动四角或边框选择范围，确认后识别。"
                }
                transferred = true
            } finally { if (!transferred) image.close() }
        }
    }

    private fun beginCrop() {
        val image = inputImage ?: return
        check(task == null) { "An image crop cannot begin while a worker owns the operation" }
        cropping = true
        cropView.setImage(image.bitmap)
        cropView.setCropping(true, cropRectangle)
        status.text = "拖动边框或四角；拖动选区内部可移动。"
        render()
    }

    private fun cancelCrop() {
        if (!cropping) return
        cancelTask()
        cropping = false
        cropView.setCropping(false)
        cropView.setImage((croppedImage ?: inputImage)?.bitmap)
        selectedTab = Tab.PICTURE
        status.text = "已取消裁剪，保留当前图片。"
        render()
    }

    private fun finishCrop() {
        val original = checkNotNull(inputImage) { "A confirmed crop requires its original image" }
        val rectangle = cropView.cropRectangle()
        val full = rectangle.left == 0 && rectangle.top == 0 && rectangle.right == original.bitmap.width && rectangle.bottom == original.bitmap.height
        val lease = original.acquire()
        runTask("正在确认裁剪…", lease) { operation ->
            if (full) {
                publish(operation) {
                    cropView.setImage(null)
                    croppedImage?.close(); croppedImage = null
                    cropRectangle = null; cropping = false
                    sourceText = ""; translationText = ""
                    cropView.setCropping(false); cropView.setImage(original.bitmap)
                    selectedTab = Tab.PICTURE
                    completeTask(operation)
                    status.text = "已选择整张图片，点击识别。"
                }
            } else {
                checkCancelled(operation)
                val image = WorkspaceImage(Bitmap.createBitmap(lease.bitmap, rectangle.left, rectangle.top, rectangle.width(), rectangle.height()))
                var transferred = false
                try {
                    checkCancelled(operation)
                    publish(operation, image::close) {
                        cropView.setImage(null)
                        croppedImage?.close(); croppedImage = image
                        cropRectangle = rectangle; cropping = false
                        sourceText = ""; translationText = ""
                        cropView.setCropping(false); cropView.setImage(image.bitmap)
                        selectedTab = Tab.PICTURE
                        completeTask(operation)
                        status.text = "已裁剪 ${rectangle.width()}×${rectangle.height()}，点击识别。"
                    }
                    transferred = true
                } finally { if (!transferred) image.close() }
            }
        }
    }

    private fun recognize() {
        val image = croppedImage ?: inputImage ?: return
        val lease = image.acquire()
        runTask("正在识别图片…", lease) { operation ->
            val settings = SettingsStore(applicationContext).load()
            checkCancelled(operation)
            val cached = lastRecognition
            val result = if (cached != null && cached.image === image && cached.settings == settings) cached.result else {
                val engine = OcrEngine(applicationContext)
                synchronized(operation) { operation.ocr = engine }
                checkCancelled(operation)
                engine.recognizeWithTranslation(lease.bitmap, settings.ocr, settings.api,
                    targetLanguage = settings.targetLanguage, autoTranslate = settings.autoTranslate,
                    combineAiOcrAndTranslation = settings.combineAiOcrAndTranslation,
                    modelStorage = settings.modelStorage, layout = OcrLayout.PAGE,
                    reuseAiConfig = settings.ocrUseAiFallback, segments = 1)
            }
            checkCancelled(operation)
            lastRecognition = RecognitionCache(image, settings, result)
            publish(operation) {
                sourceText = result.text; translationText = result.translation ?: ""
                selectedTab = Tab.SOURCE; render()
            }
            val mergedTranslation = result.translation
            val translated = if (mergedTranslation != null) {
                translations.getOrCompute(translationKey(result.text, settings), operation.translationCancellation) {
                    mergedTranslation
                }
            } else if (settings.autoTranslate) requestTranslation(result.text, settings, operation) else null
            checkCancelled(operation)
            publish(operation) {
                if (translated != null) { translationText = translated; selectedTab = Tab.TRANSLATION }
                completeTask(operation)
                status.text = if (translated == null) "图片识别完成；可点击翻译。" else "图片识别并翻译完成。"
            }
        }
    }

    private fun translateText() {
        if (sourceText.isBlank()) return
        val text = sourceText
        runTask("正在翻译…") { operation ->
            val settings = SettingsStore(applicationContext).load()
            val answer = requestTranslation(text, settings, operation)
            checkCancelled(operation)
            publish(operation) {
                translationText = answer; selectedTab = Tab.TRANSLATION
                completeTask(operation); status.text = "翻译完成。"
            }
        }
    }

    private fun translationKey(text: String, settings: AppSettings) = TranslationMemo.requestKey(
        text, settings.targetLanguage, settings.api.baseUrl, settings.api.model, settings.api.apiKey)

    private fun requestTranslation(text: String, settings: AppSettings, operation: Task): String {
        return translations.getOrCompute(translationKey(text, settings), operation.translationCancellation) {
            val client = AiClient(settings.api)
            synchronized(operation) { operation.ai = client }
            try { checkCancelled(operation); client.translate(text, settings.targetLanguage) }
            finally { client.close() }
        }
    }

    private fun runTask(message: String, lease: WorkspaceImage.Lease? = null, work: (Task) -> Unit) {
        check(task == null) { "The image workspace must cancel its previous task before replacing it" }
        val operation = Task()
        task = operation
        status.text = message; render()
        executor.execute {
            synchronized(operation) { operation.thread = Thread.currentThread() }
            try {
                checkCancelled(operation)
                work(operation)
            } catch (_: RequestCancelledException) {
                // The user left or explicitly stopped this operation; the current image stays intact.
            } catch (failure: BackendException) { failTask(operation, checkNotNull(failure.message)) }
            catch (failure: SecretStorageException) { failTask(operation, checkNotNull(failure.message)) }
            catch (failure: IOException) { failTask(operation, "图片读写失败：${failure.message}") }
            catch (_: SecurityException) { failTask(operation, "图片访问权限已失效，请重新选择图片。") }
            finally {
                lease?.close()
                synchronized(operation) { operation.thread = null; operation.ocr = null; operation.ai = null }
                Thread.interrupted()
            }
        }
    }

    private fun checkCancelled(operation: Task) {
        if (operation.cancelled || Thread.currentThread().isInterrupted) throw RequestCancelledException()
    }

    private fun publish(operation: Task, discard: () -> Unit = {}, action: () -> Unit) {
        runOnUiThread {
            if (task === operation && !operation.cancelled && !isFinishing && !isDestroyed) action()
            else discard()
        }
    }

    private fun completeTask(operation: Task) {
        check(task === operation) { "Only the active image operation can finish the workspace" }
        task = null; render()
    }

    private fun failTask(operation: Task, message: String) {
        publish(operation) { completeTask(operation); status.text = message }
    }

    private fun cancelTask(message: String? = null) {
        val previous = task
        if (previous != null) {
            synchronized(previous) {
                previous.cancelled = true
                previous.translationCancellation.cancel()
                previous.ocr?.cancel(); previous.ai?.cancel(); previous.thread?.interrupt()
            }
            task = null
            status.text = message ?: "已停止，保留当前图片。"
        }
        else if (message != null) status.text = message
        render()
    }

    private fun ensureDirectory() {
        if (!inputDirectory.isDirectory && !inputDirectory.mkdirs()) throw IOException("无法建立当前图片缓存目录")
    }

    private fun deleteCameraFile() {
        if (cameraFile.exists() && !cameraFile.delete()) throw IOException("无法删除本次拍照临时文件")
    }

    private fun copyText(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("图片翻译", text))
        Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show()
    }

    private fun showWord(anchor: View, word: String) {
        val theme = android.view.ContextThemeWrapper(this, R.style.WordPopupTheme)
        PopupMenu(theme, anchor).apply {
            menu.add("复制 $word").setOnMenuItemClickListener { copyText(word); true }
            menu.add("加入生词").setOnMenuItemClickListener {
                startActivity(Intent(this@ImageTranslateActivity, VocabularyActivity::class.java)
                    .putExtra(VocabularyActivity.EXTRA_WORD, word))
                true
            }
            menu.add("朗读 $word").setOnMenuItemClickListener {
                val player = speechPlayer ?: SpeechPlayer(this@ImageTranslateActivity,
                    onState = { message -> runOnUiThread { if (!isDestroyed) status.text = message } },
                    onError = { message -> runOnUiThread { if (!isDestroyed) {
                        status.text = message
                        Toast.makeText(this@ImageTranslateActivity, message, Toast.LENGTH_LONG).show()
                    } } }).also { speechPlayer = it }
                player.speak(word)
                true
            }
            menu.add("编辑原文").setOnMenuItemClickListener {
                val editor = EditText(this@ImageTranslateActivity).apply {
                    setText(sourceText); setTextColor(Ui.ink)
                }
                Ui.showDialog(AlertDialog.Builder(this@ImageTranslateActivity)
                    .setTitle("编辑原文").setView(editor)
                    .setPositiveButton("保存") { _, _ ->
                        val edited = editor.text.toString()
                        if (edited != sourceText) {
                            cancelTask(); sourceText = edited; translationText = ""
                            selectedTab = Tab.SOURCE; render()
                        }
                    }.setNegativeButton("取消", null))
                true
            }
            setOnDismissListener { Ui.immersive(this@ImageTranslateActivity) }
            show()
        }
    }

    override fun onResume() {
        super.onResume()
        Ui.applyOrientation(this); Ui.immersive(this)
        val displayMode = ImageWorkspaceSettingsStore(this).loadDisplayMode()
        if (textDisplayMode != displayMode) {
            textDisplayMode = displayMode
            render()
        }
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) Ui.immersive(this) }
    override fun onPause() {
        cancelTask(); speechPlayer?.close(); speechPlayer = null
        super.onPause()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("camera_uri", pendingCameraUri?.toString())
        outState.putBoolean("camera_requested", requestedCamera)
        super.onSaveInstanceState(outState)
    }
    override fun onDestroy() {
        cancelTask()
        cropView.setImage(null)
        croppedImage?.close(); croppedImage = null
        inputImage?.close(); inputImage = null
        // Already queued jobs still run their finally blocks and release their bitmap leases.
        executor.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val PICK_IMAGE = 31
        private const val TAKE_PHOTO = 32
        private const val CAMERA_PERMISSION = 33
    }
}
