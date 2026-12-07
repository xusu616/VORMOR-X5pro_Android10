package xusu616.vormor.scantranslate

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.HorizontalScrollView
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.PopupMenu
import android.widget.Toast
import android.widget.SeekBar
import androidx.core.widget.NestedScrollView
import xusu616.vormor.scantranslate.config.*
import xusu616.vormor.scantranslate.service.StandbyService

class SettingsActivity : WorkspaceActivity() {
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Ui.immersive(this)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyOrientation(this)
        val store = SettingsStore(this)
        val imageWorkspaceStore = ImageWorkspaceSettingsStore(this)
        val menuIconStyleStore = MenuIconStyleStore(this)
        val themeModeStore = UiThemeModeStore(this)
        val diagnosticStore = DiagnosticSettingsStore(this)
        var draftLogLevel = diagnosticStore.load()
        var draftMenuIconStyle = menuIconStyleStore.loadStyle()
        var writeSecrets = true
        val current = try { store.load() } catch (failure: SecretStorageException) {
            writeSecrets = false
            Toast.makeText(this, failure.message, Toast.LENGTH_LONG).show(); store.load(false)
        }
        val d = { value: Int -> Ui.dp(this, value) }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.background); setPadding(d(12), d(8), d(12), d(8)) }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(Ui.button(this, "返回").apply { setOnClickListener { finish() } }, LinearLayout.LayoutParams(d(60), d(36)))
        top.addView(Ui.text(this, "  译笔设置", 18f).apply { maxLines = 1 }, LinearLayout.LayoutParams(0, d(36), 1f))
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(d(2), d(6), d(2), d(12)) }
        val sections = linkedMapOf<String, View>()
        fun section(label: String): LinearLayout {
            val group = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Ui.card()
                setPadding(d(8), d(8), d(8), d(10))
            }
            group.addView(Ui.text(this, label, 16f).apply {
                setTextColor(Ui.green); setPadding(0, 0, 0, d(8))
            })
            val fields = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            group.addView(fields, LinearLayout.LayoutParams(-1, -2))
            content.addView(group, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = d(8) })
            sections[label] = group
            return fields
        }
        val apiSection = section("翻译/API")
        val ocrSection = section("OCR")
        val scanSection = section("扫描")
        val interfaceSection = section("界面")
        fun field(parent: LinearLayout, label: String, value: String, secret: Boolean = false): EditText {
            parent.addView(Ui.text(this, label, 14f))
            return EditText(this).apply {
                setText(value); textSize = 16f; isSingleLine = true; contentDescription = label
                inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                parent.addView(this, LinearLayout.LayoutParams(-1, d(44)))
            }
        }
        fun choice(parent: LinearLayout, label: String, entries: Array<String>, selected: Int): Spinner {
            parent.addView(Ui.text(this, label, 14f))
            return Spinner(this).apply {
                adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item, entries)
                setSelection(selected); contentDescription = label
                parent.addView(this, LinearLayout.LayoutParams(-1, d(44)))
            }
        }
        val url = field(apiSection, "AI 基础地址（OpenAI 兼容，例如 https://服务地址/v1）", current.api.baseUrl)
        val model = field(apiSection, "翻译模型 ID", current.api.model)
        val key = field(apiSection, "AI API 密钥", current.api.apiKey, true)
        val vision = field(apiSection, "视觉模型 ID（留空沿用翻译模型，需支持图片）", current.api.visionModel)
        val ocrMode = choice(ocrSection, "OCR 方式", arrayOf("本地 OCR（离线，中/英）", "视觉 AI OCR", "自建 RapidOCR 服务"), current.ocr.mode.ordinal)
        ocrSection.addView(Ui.button(this, "使用 DeepSeek 视觉 OCR").apply { setOnClickListener {
            url.setText("https://api.deepseek.com"); model.setText("deepseek-flash"); vision.setText("deepseek-flash")
            ocrMode.setSelection(OcrMode.VISION_AI.ordinal)
            Toast.makeText(this@SettingsActivity, "保存后生效；扫描图会发送到 DeepSeek，使用上方 API 密钥", Toast.LENGTH_LONG).show()
        } }, LinearLayout.LayoutParams(-1, d(42)))
        val layoutMode = choice(ocrSection, "本地 OCR 版式", arrayOf("扫描行（默认）", "整页图片"), current.ocrLayout.ordinal)
        val ocrUrl = field(ocrSection, "OCR 地址（完整 /ocr 地址，仅自建模式使用）", current.ocr.endpoint)
        val ocrKey = field(ocrSection, "OCR 密钥（可选，用于自建服务鉴权）", current.ocr.apiKey, true)
        val reuseAi = CheckBox(this).apply {
            text = "远程 OCR 地址或密钥不全时，使用 AI 配置识别（默认）"
            isChecked = current.ocrUseAiFallback
        }
        ocrSection.addView(reuseAi)
        ocrSection.addView(Ui.text(this, "AI 图片识别连续失败 5 次暂停；重新启动应用进程后重新计数，切换页面不重置。成功会清零，取消不计数。本地 OCR 不会因此上传图片。", 13f))
        val listener = choice(scanSection, "后台扫描键监听", arrayOf("Root（优先，阻塞等待）", "无障碍（备用，需系统启用）"), current.listenerMode.ordinal)
        val orientation = choice(interfaceSection, "横屏方向", arrayOf("默认方向", "翻转 180°"), if (current.reverseLandscape) 0 else 1)
        val themeMode = choice(interfaceSection, "界面主题", UiThemeMode.entries.map { it.label }.toTypedArray(), themeModeStore.loadMode().ordinal)
        val logLevelButton = Ui.button(this, "日志等级：${draftLogLevel.label}").apply {
            contentDescription = "日志等级：${draftLogLevel.label}"
        }
        logLevelButton.setOnClickListener { anchor ->
            PopupMenu(ContextThemeWrapper(this, R.style.WordPopupTheme), anchor).apply {
                for (level in DiagnosticLogLevel.entries) {
                    menu.add(0, level.ordinal, level.ordinal, level.label).apply {
                        isCheckable = true
                        isChecked = level == draftLogLevel
                        setOnMenuItemClickListener {
                            draftLogLevel = level
                            logLevelButton.text = "日志等级：${level.label}"
                            logLevelButton.contentDescription = "日志等级：${level.label}"
                            true
                        }
                    }
                }
                menu.setGroupCheckable(0, true, true)
                setOnDismissListener { Ui.immersive(this@SettingsActivity) }
                show()
            }
        }
        interfaceSection.addView(logLevelButton, LinearLayout.LayoutParams(-1, d(42)))
        interfaceSection.addView(Ui.text(this, "默认静默，点击保存后立即生效。", 13f))
        interfaceSection.addView(Ui.text(this, "主题点击保存后生效；深色模式中的文字和线条图标使用浅色。", 13f))
        val iconStyleButton = Ui.button(this, "菜单图标：${draftMenuIconStyle.label}").apply {
            maxLines = 1
            contentDescription = "菜单图标风格：${draftMenuIconStyle.label}"
        }
        iconStyleButton.setOnClickListener { anchor ->
            PopupMenu(ContextThemeWrapper(this@SettingsActivity, R.style.WordPopupTheme), anchor).apply {
                for (style in MenuIconStyle.entries) {
                    menu.add(0, style.ordinal, style.ordinal, style.label).apply {
                        isCheckable = true
                        isChecked = style == draftMenuIconStyle
                        setOnMenuItemClickListener {
                            // Selection remains a draft until the page's Save action succeeds.
                            draftMenuIconStyle = style
                            iconStyleButton.text = "菜单图标：${style.label}"
                            iconStyleButton.contentDescription = "菜单图标风格：${style.label}"
                            true
                        }
                    }
                }
                menu.setGroupCheckable(0, true, true)
                setOnDismissListener { Ui.immersive(this@SettingsActivity) }
                show()
            }
        }
        interfaceSection.addView(iconStyleButton, LinearLayout.LayoutParams(-1, d(42)))
        interfaceSection.addView(Ui.text(this, "菜单图标风格点击保存后生效，返回不会保存本次选择。", 13f))
        val storage = choice(ocrSection, "离线模型位置", arrayOf("SD p3（Apps2SD，需要 Root）", "应用内部存储"), current.modelStorage.ordinal)
        ocrSection.addView(Ui.text(this, "SD 模型目录：/data/sdext2/scan-translator/ocr-models\n这里是真正的 SD 分区，不是 /sdcard 的 2 GiB 数据镜像。", 13f))
        val camera = field(scanSection, "扫描镜头 ID", current.cameraId.toString()).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        val scanCode = field(scanSection, "实体扫描头 scanCode（本机已确认 231）", current.scanScanCodes.joinToString(",")).apply { inputType = InputType.TYPE_CLASS_TEXT }
        val captureRate = choice(
            scanSection,
            "采集频率上限",
            arrayOf("自动（默认，不额外限频）", "10 帧/秒", "5 帧/秒", "3 帧/秒", "2 帧/秒"),
            current.scanCaptureRate.ordinal
        )
        scanSection.addView(Ui.text(this, "自动不额外限制采集频率；其他选项设置上限，实际速度受处理性能限制。", 13f))
        val captureIndicator = CheckBox(this).apply {
            text = "保留画面时闪烁红点"
            isChecked = current.showCaptureIndicator
        }
        scanSection.addView(captureIndicator)
        scanSection.addView(Ui.button(this, "查看上次采集").apply {
            setOnClickListener { startActivity(Intent(this@SettingsActivity, ScanCaptureReviewActivity::class.java)) }
        }, LinearLayout.LayoutParams(-1, d(42)))
        val remember = CheckBox(this).apply { text = "保存密钥（Android Keystore 加密）"; isChecked = current.rememberSecrets }
        val auto = CheckBox(this).apply { text = "OCR 完成后自动翻译"; isChecked = current.autoTranslate }
        val combineAi = CheckBox(this).apply {
            text = "AI 识别和翻译合并一次请求"
            isChecked = current.combineAiOcrAndTranslation
        }
        val scanPane = choice(interfaceSection, "扫描时右侧显示", arrayOf("原文（默认）", "译文", "原文和译文（三栏）"), current.scanPane.ordinal)
        val imageTextMode = choice(interfaceSection, "图片页文字显示方式", arrayOf("原文和译文并排（默认）", "原文与译文分别切换"), imageWorkspaceStore.loadDisplayMode().ordinal)
        interfaceSection.addView(Ui.text(this, "只改变图片页的文字布局，保留当前图片、裁剪和识别结果；两栏可分别复制。", 13f))
        fun widthSlider(label: String, value: Int): SeekBar {
            val caption = Ui.text(this, "$label：$value%", 14f)
            interfaceSection.addView(caption)
            return SeekBar(this).apply {
                min = 20; max = 80; progress = value
                tickMark = android.graphics.drawable.GradientDrawable().apply { setColor(Ui.muted); setSize(d(1), d(5)) }
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) { caption.text = "$label：$progress%" }
                    override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
                    override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
                })
                interfaceSection.addView(this, LinearLayout.LayoutParams(-1, d(40)))
            }
        }
        val previewPercent = widthSlider("相机宽度（第一个分隔点）", current.scanPreviewPercent)
        val sourceEndPercent = widthSlider("原文右边界（三栏第二个分隔点）", current.scanSourceEndPercent)
        val secondCaption = interfaceSection.getChildAt(interfaceSection.indexOfChild(sourceEndPercent) - 1)
        scanPane.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                val visibility = if (position == ScanPane.BOTH.ordinal) android.view.View.VISIBLE else android.view.View.GONE
                secondCaption.visibility = visibility; sourceEndPercent.visibility = visibility
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        val cropPreview = CheckBox(this).apply { text = "预览居中裁剪以填满相机区域"; isChecked = current.cropScanPreview }
        val liveScan = CheckBox(this).apply { text = "扫描期间识别文字（联网 OCR 会多次请求）"; isChecked = current.liveScanText }
        apiSection.addView(remember); apiSection.addView(auto)
        ocrSection.addView(combineAi)
        ocrSection.addView(Ui.text(this, "仅 AI OCR 和自动翻译均开启时生效，使用视觉模型一次返回原文和译文；关闭后分步请求。", 13f))
        scanSection.addView(liveScan); interfaceSection.addView(cropPreview)
        if (!writeSecrets) {
            key.isEnabled = false; ocrKey.isEnabled = false; remember.isEnabled = false
            apiSection.addView(Ui.text(this, "已有密钥暂时无法读取，保存其他设置会保留原密文。", 13f))
            apiSection.addView(Ui.button(this, "重新设置密钥").apply { setOnClickListener {
                Ui.showDialog(AlertDialog.Builder(this@SettingsActivity)
                    .setMessage("重新输入后将替换原 AI/OCR 密钥；留空会清除对应密钥。只有点击保存成功后才生效。")
                    .setPositiveButton("重新输入") { _, _ -> writeSecrets = true; key.isEnabled = true; ocrKey.isEnabled = true; remember.isEnabled = true }
                    .setNegativeButton("保留原密钥", null))
            } }, LinearLayout.LayoutParams(-1, d(42)))
        }
        apiSection.addView(Ui.text(this, "HTTP 地址适合本地测试/自建局域网服务，远端服务请使用 HTTPS。关闭保存密钥后，只在本次运行保留。", 13f))
        scanSection.addView(Ui.text(this, "Root 模式首次开启待命时请求授权；无障碍只监听扫描键。", 13f))
        scanSection.addView(Ui.button(this, "打开无障碍设置").apply { setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } }, LinearLayout.LayoutParams(-1, d(42)).apply { topMargin = d(10) })
        scanSection.addView(Ui.button(this, "查看后台电池设置").apply { setOnClickListener { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } }, LinearLayout.LayoutParams(-1, d(42)).apply { topMargin = d(8) })
        top.addView(Ui.button(this, "保存", true).apply { setOnClickListener {
            val id = camera.text.toString().toIntOrNull()
            val codes = scanCode.text.toString().split(',').map { it.trim().toIntOrNull() }
            if (id == null || id < 0 || codes.any { it == null || it <= 0 }) {
                Toast.makeText(this@SettingsActivity, "镜头 ID 和扫描键码需为有效数字", Toast.LENGTH_LONG).show(); return@setOnClickListener
            }
            if (scanPane.selectedItemPosition == ScanPane.BOTH.ordinal && sourceEndPercent.progress - previewPercent.progress < 15) {
                Toast.makeText(this@SettingsActivity, "三栏的第二分隔点需比第一分隔点至少多 15%，为原文保留宽度", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            val configured = store.load(false).copy(
                api = ApiSettings(url.text.toString().trim(), key.text.toString(), model.text.toString().trim(), vision.text.toString().trim()),
                ocr = OcrSettings(OcrMode.entries[ocrMode.selectedItemPosition], ocrUrl.text.toString().trim(), ocrKey.text.toString()),
                cameraId = id, scanScanCodes = codes.map { it!! }.toSet(), rememberSecrets = remember.isChecked,
                autoTranslate = auto.isChecked, listenerMode = ListenerMode.entries[listener.selectedItemPosition],
                standbyEnabled = store.isStandbyEnabled(),
                reverseLandscape = orientation.selectedItemPosition == 0,
                modelStorage = ModelStorage.entries[storage.selectedItemPosition],
                ocrLayout = OcrLayout.entries[layoutMode.selectedItemPosition],
                liveScanText = liveScan.isChecked,
                scanPane = ScanPane.entries[scanPane.selectedItemPosition],
                scanPreviewPercent = previewPercent.progress,
                scanSourceEndPercent = sourceEndPercent.progress,
                cropScanPreview = cropPreview.isChecked,
                ocrUseAiFallback = reuseAi.isChecked,
                combineAiOcrAndTranslation = combineAi.isChecked,
                scanCaptureRate = ScanCaptureRate.entries[captureRate.selectedItemPosition],
                showCaptureIndicator = captureIndicator.isChecked
            )
            try {
                if (configured != current) store.save(configured, writeSecrets)
                imageWorkspaceStore.saveDisplayMode(ImageTextDisplayMode.entries[imageTextMode.selectedItemPosition])
                menuIconStyleStore.saveStyle(draftMenuIconStyle)
                themeModeStore.saveMode(UiThemeMode.entries[themeMode.selectedItemPosition])
                diagnosticStore.save(draftLogLevel)
                AppLog.configure(draftLogLevel)
                if (configured.standbyEnabled) startForegroundService(Intent(this@SettingsActivity, StandbyService::class.java))
                else stopService(Intent(this@SettingsActivity, StandbyService::class.java))
                finish()
            } catch (failure: SecretStorageException) {
                Ui.showDialog(AlertDialog.Builder(this@SettingsActivity).setMessage(failure.message).setPositiveButton("知道了", null))
            } catch (failure: UiThemeWriteException) {
                Ui.showDialog(AlertDialog.Builder(this@SettingsActivity).setMessage(failure.message).setPositiveButton("知道了", null))
            } catch (failure: DiagnosticSettingsWriteException) {
                Ui.showDialog(AlertDialog.Builder(this@SettingsActivity).setMessage(failure.message).setPositiveButton("知道了", null))
            }
        } }, LinearLayout.LayoutParams(d(72), d(36)))
        val header = LinearLayout(this).apply { this.orientation = LinearLayout.VERTICAL }
        header.addView(top, LinearLayout.LayoutParams(-1, d(36)))
        val headerContainer = android.widget.FrameLayout(this).apply {
            addView(header, android.widget.FrameLayout.LayoutParams(-1, d(76)))
        }
        root.addView(headerContainer, LinearLayout.LayoutParams(-1, d(76)))
        val scroll = ControlledScrollView(this).apply { addView(content) }
        val chapters = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        for ((label, group) in sections) {
            chapters.addView(Ui.button(this, label).apply {
                maxLines = 1
                contentDescription = "跳转到${label}设置"
                setOnClickListener { scroll.scrollToPosition(group.top) }
            }, LinearLayout.LayoutParams(d(if (label == "翻译/API") 112 else 66), d(34)).apply {
                rightMargin = d(6)
            })
        }
        header.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chapters)
        }, LinearLayout.LayoutParams(-1, d(36)).apply { topMargin = d(4) })
        val headerController = SettingsHeaderController(headerContainer, header, d(76))
        scroll.onPositionMoved = headerController::onPositionMoved
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val positionRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        positionRow.addView(Ui.text(this, "滚动", 12f), LinearLayout.LayoutParams(d(36), -2))
        val positionSlider = SeekBar(this).apply {
            max = SettingsScrollPosition.STEPS
            contentDescription = "横向滑动，滚动设置页面"
        }
        val positionLabel = Ui.text(this, "0%", 12f).apply { gravity = Gravity.RIGHT }
        positionRow.addView(positionSlider, LinearLayout.LayoutParams(0, d(36), 1f))
        positionRow.addView(positionLabel, LinearLayout.LayoutParams(d(44), -2))
        root.addView(positionRow, LinearLayout.LayoutParams(-1, d(36)))
        var draggingPosition = false
        val sliderDirection = SettingsSliderDirection(positionSlider.progress)
        fun maximumScroll(): Int = maxOf(0, content.height - scroll.height)
        fun syncPosition() {
            val maximum = maximumScroll()
            val progress = SettingsScrollPosition.toProgress(scroll.scrollY, maximum)
            positionSlider.isEnabled = maximum > 0
            if (!draggingPosition) positionSlider.progress = progress
            positionLabel.text = "${progress * 100 / SettingsScrollPosition.STEPS}%"
        }
        positionSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                // Layout changes alter the range; only the user's progress change steers the header.
                val direction = sliderDirection.progressChanged(progress, fromUser)
                if (direction != null) {
                    scroll.scrollToPosition(SettingsScrollPosition.toScroll(progress, maximumScroll()), direction)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) {
                draggingPosition = true
                sliderDirection.start(seekBar.progress)
                scroll.stopMotion()
            }
            override fun onStopTrackingTouch(seekBar: SeekBar) { draggingPosition = false; syncPosition() }
        })
        scroll.setOnScrollChangeListener(NestedScrollView.OnScrollChangeListener { _, _, _, _, _ -> syncPosition() })
        scroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncPosition() }
        content.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncPosition() }
        setContentView(root)
        scroll.post { syncPosition() }
    }
    override fun onResume() { super.onResume(); Ui.applyOrientation(this); Ui.immersive(this) }
}
