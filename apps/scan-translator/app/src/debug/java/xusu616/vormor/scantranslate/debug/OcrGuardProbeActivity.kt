package xusu616.vormor.scantranslate.debug

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.os.Bundle
import android.widget.TextView
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import xusu616.vormor.scantranslate.backend.BackendException
import xusu616.vormor.scantranslate.backend.OcrEngine
import xusu616.vormor.scantranslate.config.ApiSettings
import xusu616.vormor.scantranslate.config.OcrMode
import xusu616.vormor.scantranslate.config.OcrSettings

/** Uses an isolated guard namespace and loopback mock; never loads user credentials. */
class OcrGuardProbeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val output = TextView(this).apply { text = "OCR 暂停策略本机验证…" }
        setContentView(output)
        val isolated = object : ContextWrapper(applicationContext) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences("probe_" + name, mode)
        }
        Thread {
            val report = JSONObject()
            val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            try {
                OcrEngine.resetAiOcrFailures(isolated)
                val api = ApiSettings("http://127.0.0.1:8722/v1", "probe-key", "probe-model", "probe-vision")
                val remote = OcrSettings(OcrMode.RAPID_HTTP, "", "")
                val errors = JSONArray()
                repeat(6) {
                    try { OcrEngine(isolated).recognize(bitmap, remote, api, reuseAiConfig = true) }
                    catch (failure: BackendException) { errors.put(failure.message) }
                }
                report.put("errors", errors).put("paused_count", OcrEngine.aiOcrFailureCount(isolated))
                OcrEngine.resetAiOcrFailures(isolated)
                val text = OcrEngine(isolated).recognize(bitmap, remote, api, reuseAiConfig = true)
                report.put("after_reset_text", text).put("after_success_count", OcrEngine.aiOcrFailureCount(isolated))
                report.put("success", errors.length() == 6 && errors.getString(5).contains("暂停") && text == "测试识别" && OcrEngine.aiOcrFailureCount(isolated) == 0)
            } catch (failure: Exception) { report.put("failure_type", failure.javaClass.simpleName) }
            finally { bitmap.recycle() }
            File(cacheDir, "ocr-guard-probe.json").writeText(report.toString())
            runOnUiThread { output.text = report.toString() }
        }.start()
    }
}
