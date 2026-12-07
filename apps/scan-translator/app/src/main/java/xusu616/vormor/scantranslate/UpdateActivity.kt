package xusu616.vormor.scantranslate

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.core.content.FileProvider
import java.util.concurrent.Executors
import java.util.concurrent.Future
import xusu616.vormor.scantranslate.backend.BackendException
import xusu616.vormor.scantranslate.backend.RequestCancelledException
import xusu616.vormor.scantranslate.backend.update.ReleaseUpdater
import xusu616.vormor.scantranslate.backend.update.AtomGitRepository
import xusu616.vormor.scantranslate.backend.update.DirectUpdateManifest
import xusu616.vormor.scantranslate.backend.update.UpdateCandidate
import xusu616.vormor.scantranslate.backend.update.UpdateCheckReport
import xusu616.vormor.scantranslate.backend.update.VerifiedUpdate
import xusu616.vormor.scantranslate.config.UpdatePreferences
import xusu616.vormor.scantranslate.config.UpdateSettingsStore
import xusu616.vormor.scantranslate.config.UpdateSourceMode

/** Manual updates only. No request is made until the user presses Check or Download. */
class UpdateActivity : WorkspaceActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var generation = 0
    private var alive = true
    private var busy = false
    private var installerRunning = false
    private var activeUpdater: ReleaseUpdater? = null
    private var activeTask: Future<*>? = null
    private var candidate: UpdateCandidate? = null
    private var prepared: VerifiedUpdate? = null
    private var report: UpdateCheckReport? = null
    private val logs = mutableListOf<String>()
    private lateinit var store: UpdateSettingsStore
    private lateinit var source: Spinner
    private lateinit var prerelease: CheckBox
    private lateinit var status: TextView
    private lateinit var version: TextView
    private lateinit var checkButton: Button
    private lateinit var configureSourcesButton: Button
    private lateinit var downloadButton: Button
    private lateinit var installButton: Button
    private lateinit var releaseButton: Button
    private lateinit var cancelButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyOrientation(this)
        Ui.immersive(this)
        store = UpdateSettingsStore(this)
        val settings = store.load()
        val d = { value: Int -> Ui.dp(this, value) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(8), d(6), d(8), d(6))
            setBackgroundColor(Ui.background)
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(Ui.button(this, "返回").apply { setOnClickListener { finish() } }, LinearLayout.LayoutParams(d(60), d(36)))
        top.addView(Ui.text(this, "  译笔更新", 18f), LinearLayout.LayoutParams(0, d(36), 1f))
        root.addView(top)
        val body = LinearLayout(this)
        val controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, d(6), d(8), d(8)) }
        controls.addView(Ui.text(this, "更新来源", 14f))
        source = Spinner(this).apply {
            adapter = ArrayAdapter(this@UpdateActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("同时核对 GitHub / GitLab", "仅 GitHub", "仅 GitLab", "GitHub 优先，GitLab 备用", "GitLab 优先，GitHub 备用",
                    "国内优先，按序备用", "仅 AtomGit", "仅固定清单"))
            setSelection(settings.sourceMode.ordinal)
            contentDescription = "更新来源"
        }
        controls.addView(source, LinearLayout.LayoutParams(-1, d(42)))
        configureSourcesButton = Ui.button(this, "配置国内更新源").apply { setOnClickListener { configureSources() } }
        controls.addView(configureSourcesButton, LinearLayout.LayoutParams(-1, d(36)))
        prerelease = CheckBox(this).apply { text = "允许预发布"; textSize = 14f; isChecked = settings.allowPrerelease }
        controls.addView(prerelease, LinearLayout.LayoutParams(-1, d(38)))
        checkButton = Ui.button(this, "检查更新", true).apply { setOnClickListener { checkUpdates() } }
        controls.addView(checkButton, LinearLayout.LayoutParams(-1, d(38)))
        controls.addView(Ui.button(this, "查看本次日志").apply { setOnClickListener { showLog() } },
            LinearLayout.LayoutParams(-1, d(36)))
        cancelButton = Ui.button(this, "取消当前操作").apply { setOnClickListener { cancelOperation() } }
        controls.addView(cancelButton, LinearLayout.LayoutParams(-1, d(36)))
        controls.addView(Ui.text(this, "手动检查；下载和安装分别确认。只更新译笔 APK。", 12f))
        body.addView(ScrollView(this).apply { addView(controls) }, LinearLayout.LayoutParams(d(205), -1))

        val result = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(d(8), d(6), 0, d(8)) }
        version = Ui.text(this, "译笔手动更新", 15f)
        result.addView(version)
        status = Ui.text(this, "点击“检查更新”开始。进入页面不会自动联网。", 14f).apply { setTextIsSelectable(true) }
        result.addView(status, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = d(6) })
        downloadButton = Ui.button(this, "下载并校验 APK", true).apply { setOnClickListener { downloadUpdate() } }
        result.addView(downloadButton, LinearLayout.LayoutParams(-1, d(38)))
        installButton = Ui.button(this, "安装已校验 APK", true).apply { setOnClickListener { installUpdate() } }
        result.addView(installButton, LinearLayout.LayoutParams(-1, d(38)))
        releaseButton = Ui.button(this, "查看发布页面").apply { setOnClickListener { openRelease() } }
        result.addView(releaseButton, LinearLayout.LayoutParams(-1, d(36)))
        body.addView(ScrollView(this).apply { addView(result) }, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        source.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                savePreferences()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        prerelease.setOnCheckedChangeListener { _, _ -> savePreferences() }
        updateButtons()
        begin("正在核对本地安装交接记录…", { updater, _ -> updater.reclaimCompletedDownloads() }, { recovered ->
            version.text = "当前 ${recovered.installed.versionName} (${recovered.installed.versionCode})"
            logs.addAll(recovered.messages)
            status.text = "点击“检查更新”开始。进入页面只核对本地缓存，不自动联网。"
            if (recovered.messages.any { it.contains("保留") || it.contains("失败") }) status.append("\n部分交接缓存无法确证完成，已保留；详见日志。")
        })
    }

    private fun preferences() = store.load().copy(
        sourceMode = UpdateSourceMode.entries[source.selectedItemPosition], allowPrerelease = prerelease.isChecked)

    private fun savePreferences() {
        val previous = store.load()
        val selected = preferences()
        store.save(selected)
        if (previous.sourceMode != selected.sourceMode || previous.allowPrerelease != selected.allowPrerelease) {
            clearSelectedUpdate()
        }
    }

    private fun clearSelectedUpdate() {
        prepared?.close(); prepared = null; candidate = null; report = null
        status.text = "更新来源已修改，请点击“检查更新”。"
        updateButtons()
    }

    private fun configureSources() {
        if (busy || installerRunning) return
        val settings = preferences()
        val d = { value: Int -> Ui.dp(this, value) }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(16), d(4), d(16), d(4))
        }
        content.addView(Ui.text(this, "AtomGit 公开仓库", 14f))
        val repository = EditText(this).apply {
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            hint = "用户名/仓库，或完整 HTTPS 仓库地址"
            setText(settings.atomGitRepository)
            setTextColor(Ui.ink); setHintTextColor(Ui.muted)
        }
        content.addView(repository, LinearLayout.LayoutParams(-1, -2))
        content.addView(Ui.text(this, "固定更新清单 HTTPS 地址（可选）", 14f))
        val address = EditText(this).apply {
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            hint = "https://…/update-manifest.json"
            setText(settings.manifestUrl)
            setTextColor(Ui.ink); setHintTextColor(Ui.muted)
        }
        content.addView(address, LinearLayout.LayoutParams(-1, -2))
        content.addView(Ui.text(this, "填写至少一项。国内优先顺序：固定清单 → AtomGit → GitHub → GitLab。", 12f))
        val error = Ui.text(this, "", 13f)
        content.addView(error)
        val dialog = Ui.showDialog(AlertDialog.Builder(this).setTitle("国内更新源")
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton("保存并使用", null).setNegativeButton("取消", null))
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            try {
                val repoText = repository.text.toString().trim()
                val urlText = address.text.toString().trim()
                if (repoText.isEmpty() && urlText.isEmpty()) throw BackendException("请至少填写一个国内更新源")
                val normalizedRepo = if (repoText.isEmpty()) "" else AtomGitRepository.parse(repoText).path
                val normalizedUrl = if (urlText.isEmpty()) "" else DirectUpdateManifest.httpsAddress(urlText, "固定清单地址")
                store.save(settings.copy(sourceMode = UpdateSourceMode.DOMESTIC_FIRST,
                    atomGitRepository = normalizedRepo, manifestUrl = normalizedUrl))
                source.setSelection(UpdateSourceMode.DOMESTIC_FIRST.ordinal)
                clearSelectedUpdate()
                dialog.dismiss()
            } catch (failure: BackendException) {
                error.text = failure.message
            }
        }
    }

    private fun checkUpdates() {
        if (busy || installerRunning) return
        prepared?.close(); prepared = null; candidate = null; report = null
        val settings = preferences()
        savePreferences()
        begin("正在检查 Release…", { updater, _ -> updater.check(settings) }, { checked ->
            report = checked
            candidate = checked.candidate
            version.text = "当前 ${checked.installed.versionName} (${checked.installed.versionCode})"
            val found = checked.candidate
            status.text = when {
                found == null -> "没有取得可验证的译笔更新；请查看各来源日志。"
                found.manifest.versionCode > checked.installed.versionCode ->
                    "可更新到 ${found.manifest.versionName} (${found.manifest.versionCode})\n来源：${found.source.label}\n大小：${sizeLabel(found.manifest.bytes)}"
                found.manifest.versionCode == checked.installed.versionCode ->
                    "已验证发布与当前版本相同。\n可手动下载同版本 APK 并覆盖安装。\n来源：${found.source.label}"
                else -> "${found.source.label} 的发布版本 ${found.manifest.versionName} (${found.manifest.versionCode})" +
                    "低于当前 ${checked.installed.versionName} (${checked.installed.versionCode})，禁止降级。"
            }
            checked.sources.forEach { scan ->
                logs.add("${scan.source.label}：${scan.messages.joinToString("\n")}")
            }
            if (found != null) {
                logs.add("选中 ${found.source.label} / ${found.tag}\n${found.manifest.apkName}\n" +
                    "versionCode=${found.manifest.versionCode}，bytes=${found.manifest.bytes}\n" +
                    "SHA-256=${found.manifest.sha256}\n证书=${found.manifest.signingCertificateSha256.joinToString()}")
            }
            if (checked.sources.any { it.candidateCount == 0 }) {
                status.append("\n部分来源未取得有效发布，详见日志。")
            }
        })
    }

    private fun downloadUpdate() {
        val selected = candidate ?: return
        if (prepared != null) return
        begin("开始下载 ${selected.manifest.apkName}…", { updater, id ->
            var lastProgress = 0L
            updater.download(selected) { bytes, total ->
                val now = SystemClock.elapsedRealtime()
                if (now - lastProgress >= 250 || bytes == total) {
                    lastProgress = now
                    handler.post {
                        if (alive && generation == id) status.text = "下载 ${bytes * 100 / total}% · ${sizeLabel(bytes)} / ${sizeLabel(total)}"
                    }
                }
            }
        }, { downloaded ->
            prepared = downloaded
            status.text = "下载完成；字节数、SHA-256、包名、版本和签名均已校验。\n点击“安装”交给系统确认，应用数据会保留。"
            logs.add("${downloaded.candidate.source.label}：${downloaded.candidate.tag} APK 下载及校验通过")
        }, { discarded -> discarded.close() })
    }

    private fun installUpdate() {
        val update = prepared ?: return
        if (!packageManager.canRequestPackageInstalls()) {
            Ui.showDialog(AlertDialog.Builder(this).setTitle("系统安装来源权限")
                .setMessage("系统尚未允许译笔发起 APK 安装。可在系统设置中手动允许此来源，再返回点击安装。")
                .setNegativeButton("取消", null).setPositiveButton("打开系统设置") { _, _ ->
                    try {
                        startActivityForResult(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:$packageName")), REQUEST_INSTALL_SOURCE)
                    } catch (_: ActivityNotFoundException) {
                        showFailure("系统没有安装来源设置入口，请在系统设置中手动检查")
                    }
                })
            return
        }
        begin("正在复核安装文件…", { updater, _ -> updater.verifyForInstall(update) }, { launchInstaller(update) })
    }

    @Suppress("DEPRECATION")
    private fun launchInstaller(update: VerifiedUpdate) {
        val uri = FileProvider.getUriForFile(this, "$packageName.updatefiles", update.file)
        val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newRawUri("译笔更新 APK", uri)
            putExtra(Intent.EXTRA_RETURN_RESULT, true)
        }
        try {
            startActivityForResult(intent, REQUEST_INSTALL)
            installerRunning = true
            status.text = "已交给系统安装界面；请在系统界面确认。"
            logs.add("启动系统安装界面；未使用 root、静默安装或权限授予命令")
        } catch (_: ActivityNotFoundException) {
            update.clearInstallerHandoff()
            showFailure("系统没有可用的 APK 安装器")
        } catch (_: SecurityException) {
            update.clearInstallerHandoff()
            showFailure("系统拒绝发起安装，请检查安装来源权限")
        }
        updateButtons()
    }

    private fun openRelease() {
        val selected = candidate ?: return
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(selected.releaseUrl))) }
        catch (_: ActivityNotFoundException) { showFailure("系统没有浏览器，发布信息可在更新日志中查看") }
    }

    private fun showLog() {
        val text = Ui.text(this, logs.ifEmpty { listOf("尚未手动检查更新。") }.joinToString("\n\n"), 13f)
            .apply { setTextIsSelectable(true); setPadding(Ui.dp(this@UpdateActivity, 8), 0, Ui.dp(this@UpdateActivity, 8), 0) }
        Ui.showDialog(AlertDialog.Builder(this).setTitle("本次更新日志")
            .setView(ScrollView(this).apply { addView(text) }).setPositiveButton("关闭", null))
    }

    /** Generation owns UI delivery; stale downloads are explicitly deleted instead of leaked. */
    private fun <T> begin(message: String, work: (ReleaseUpdater, Int) -> T, accept: (T) -> Unit,
                          discard: (T) -> Unit = {}) {
        if (busy || installerRunning) return
        val id = ++generation
        val updater = ReleaseUpdater(applicationContext)
        activeUpdater = updater
        busy = true
        status.text = message
        logs.add(message)
        updateButtons()
        activeTask = worker.submit {
            try {
                val result = work(updater, id)
                handler.post {
                    if (alive && generation == id) accept(result) else discard(result)
                }
            } catch (_: RequestCancelledException) {
                handler.post { if (alive && generation == id) { status.text = "操作已取消"; logs.add("操作已取消") } }
            } catch (failure: BackendException) {
                handler.post { if (alive && generation == id) showFailure(failure.message ?: "更新操作失败") }
            } finally {
                updater.close()
                handler.post {
                    if (alive && generation == id) {
                        activeUpdater = null; activeTask = null; busy = false; updateButtons()
                    }
                }
            }
        }
    }

    private fun cancelOperation() {
        generation++
        activeUpdater?.close(); activeTask?.cancel(true)
        activeUpdater = null; activeTask = null; busy = false
        status.text = "操作已取消"; logs.add("用户取消当前操作")
        updateButtons()
    }

    private fun showFailure(message: String) { status.text = message; logs.add(message) }

    private fun updateButtons() {
        val idle = !busy && !installerRunning
        source.isEnabled = idle; prerelease.isEnabled = idle; checkButton.isEnabled = idle
        configureSourcesButton.isEnabled = idle
        cancelButton.isEnabled = busy
        val selected = candidate
        val installed = report?.installed
        downloadButton.isEnabled = idle && prepared == null && selected != null && installed != null &&
            selected.manifest.versionCode >= installed.versionCode
        downloadButton.text = if (selected != null && installed != null && selected.manifest.versionCode == installed.versionCode)
            "下载同版本 APK" else "下载并校验 APK"
        installButton.isEnabled = idle && prepared != null
        releaseButton.isEnabled = idle && selected != null
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Ui.immersive(this)
    }

    @Deprecated("Legacy installer result API remains supported by this Android 10 application")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_INSTALL_SOURCE -> status.text = "已返回安装来源设置；确认后可再次点击安装。"
            REQUEST_INSTALL -> {
                installerRunning = false
                prepared?.close(); prepared = null
                status.text = if (resultCode == RESULT_OK) "系统报告安装完成；可再次检查版本。" else "安装已取消或未完成，现有应用仍保留。"
                logs.add(status.text.toString())
                updateButtons()
            }
        }
    }

    override fun onDestroy() {
        alive = false; generation++
        activeUpdater?.close(); activeTask?.cancel(true)
        val ownedDownload = if (installerRunning) null else prepared
        // Cleanup runs after any current verification worker has stopped reading this file.
        worker.execute { ownedDownload?.close() }
        worker.shutdown()
        super.onDestroy()
    }

    private fun sizeLabel(bytes: Long): String = String.format(java.util.Locale.ROOT, "%.1f MiB", bytes / (1024.0 * 1024))

    companion object {
        private const val REQUEST_INSTALL = 740
        private const val REQUEST_INSTALL_SOURCE = 741
    }
}
