package xusu616.vormor.scantranslate.debug

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.widget.TextView
import org.json.JSONObject
import java.io.File
import xusu616.vormor.scantranslate.Ui
import xusu616.vormor.scantranslate.backend.AiClient
import xusu616.vormor.scantranslate.backend.OcrEngine
import xusu616.vormor.scantranslate.config.*

/** Debug-only, fixed synthetic inputs; never reads or changes the user's settings. */
class BackendProbeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyOrientation(this)
        val output = TextView(this).apply { text = "正在验证本地 OCR 与测试接口…"; textSize = 20f }
        setContentView(output); Ui.immersive(this)
        Thread({
            val results = JSONObject()
            val bitmap = Bitmap.createBitmap(1000, 210, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            canvas.drawText("Hello scanner", 30f, 140f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK; textSize = 112f; typeface = Typeface.create("sans-serif", Typeface.BOLD)
            })
            val api = ApiSettings("http://127.0.0.1:8720/v1", "probe-only-key", "probe-model", "probe-vision")
            try {
                val started = System.nanoTime()
                val recognized = OcrEngine(this).recognize(bitmap, OcrSettings(OcrMode.LOCAL, "", ""), api, ModelStorage.INTERNAL)
                results.put("ocr_text", recognized).put("ocr_ms", (System.nanoTime() - started) / 1_000_000)
                check(recognized.contains("Hello", true) && recognized.contains("scanner", true)) { "Unexpected OCR text" }
                canvas.drawColor(Color.WHITE)
                canvas.drawText("扫描翻译", 50f, 140f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 112f })
                val chinese = OcrEngine(this).recognize(bitmap, OcrSettings(OcrMode.LOCAL, "", ""), api, ModelStorage.INTERNAL)
                results.put("chinese_ocr", chinese)
                results.put("chinese_exact", chinese.filterNot(Char::isWhitespace) == "扫描翻译")
                AiClient(api).use { client ->
                    val translated = client.translate("Hello scanner", "中文")
                    results.put("translation", translated)
                    check(translated == "你好，扫描笔。") { "Unexpected translation response" }
                    val bytes = java.io.ByteArrayOutputStream().apply { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, this) }.toByteArray()
                    results.put("vision_text", client.recognizeImage(bytes))
                }
                results.put("rapid_text", OcrEngine(this).recognize(bitmap,
                    OcrSettings(OcrMode.RAPID_HTTP, "http://127.0.0.1:8720/ocr", "probe-only-key"), api))
                val testStore = SettingsStore(this, "backend_probe_settings", "xusu616.vormor.scantranslate.probe-key")
                testStore.save(AppSettings(api, OcrSettings(OcrMode.LOCAL, "", "")))
                check(testStore.load().api.apiKey == "probe-only-key") { "Secret storage roundtrip failed" }
                testStore.save(AppSettings(api.copy(apiKey = ""), OcrSettings(OcrMode.LOCAL, "", "")), writeSecrets = false)
                check(testStore.load().api.apiKey == "probe-only-key") { "Metadata save erased an existing secret" }
                results.put("metadata_preserves_secret", true)
                results.put("keystore_roundtrip", true).put("integration_pass", true)
                    .put("success", results.getBoolean("chinese_exact"))
            } catch (failure: Exception) {
                results.put("success", false).put("failure", failure.javaClass.simpleName + ": " + failure.message)
            } finally {
                bitmap.recycle()
                File(cacheDir, "backend-probe-results.json").writeText(results.toString(2))
                runOnUiThread { if (!isDestroyed) output.text = results.toString(2) }
            }
        }, "BackendProbe").start()
    }
}
