package xusu616.vormor.scantranslate

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** A portrait permission page keeps Magisk's confirmation buttons on this narrow screen. */
class RootAccessActivity : WorkspaceActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var process: Process? = null
    private lateinit var status: TextView
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyTheme(this)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(Ui.dp(this@RootAccessActivity, 20), 20, Ui.dp(this@RootAccessActivity, 20), 20)
            setBackgroundColor(Ui.background)
        }
        root.addView(Ui.text(this, "允许译笔使用 Root", 21f))
        status = Ui.text(this, "授权时临时竖屏，避免按钮被截住。允许后会返回横屏。", 17f)
        root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 24; bottomMargin = 24 })
        root.addView(Ui.button(this, "重新请求 Root", true).apply { setOnClickListener { requestRoot() } }, LinearLayout.LayoutParams(-1, Ui.dp(this, 48)))
        root.addView(Ui.button(this, "打开 Magisk").apply { setOnClickListener {
            val launcher = packageManager.getLaunchIntentForPackage("com.topjohnwu.magisk")
            if (launcher != null) startActivity(launcher)
            else Toast.makeText(this@RootAccessActivity, "请手动打开 Magisk → 超级用户，允许译笔", Toast.LENGTH_LONG).show()
        } }, LinearLayout.LayoutParams(-1, Ui.dp(this, 48)).apply { topMargin = 12 })
        root.addView(Ui.button(this, "返回").apply { setOnClickListener { setResult(RESULT_CANCELED); finish() } }, LinearLayout.LayoutParams(-1, Ui.dp(this, 48)).apply { topMargin = 12 })
        setContentView(root)
        root.post { requestRoot() }
    }
    private fun requestRoot() {
        if (process != null) return
        status.text = "请在 Magisk 中允许“译笔”。如果之前已拒绝，请到超级用户页面开启后重试。"
        worker.execute {
            var allowed = false
            try {
                val created = ProcessBuilder("su", "-c", "/system/bin/id -u").redirectErrorStream(true).start()
                process = created
                if (created.waitFor(30, TimeUnit.SECONDS)) {
                    allowed = created.exitValue() == 0 && created.inputStream.bufferedReader().use { it.readText().trim() } == "0"
                }
            } catch (_: java.io.IOException) {
                allowed = false
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } finally {
                process?.destroy(); process = null
            }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    if (allowed) { ScanSignal.reportRootGranted(); setResult(RESULT_OK); finish() }
                    else status.text = "未获得 Root。请在 Magisk → 超级用户中允许译笔，再重新请求。"
                }
            }
        }
    }
    override fun onResume() { super.onResume(); Ui.applyTheme(this) }
    override fun onDestroy() { process?.destroy(); worker.shutdownNow(); super.onDestroy() }
}
