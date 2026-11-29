package xusu616.vormor.scantranslate.debug

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.SystemClock
import android.widget.TextView
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject
import xusu616.vormor.scantranslate.backend.OcrAiFallbackPolicy
import xusu616.vormor.scantranslate.backend.OcrEngine
import xusu616.vormor.scantranslate.backend.TranslationDirection
import xusu616.vormor.scantranslate.config.SettingsStore

/** Explicit, one-request cloud check of a frozen scan; no camera or setting changes. */
class FrozenAiOcrProbeActivity : Activity() {
    private lateinit var ocr: OcrEngine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Recreating the debug window must not issue a second paid request.
        if (savedInstanceState != null) { finish(); return }
        check(intent.getBooleanExtra("allow_network", false)) { "Cloud probe must be explicitly armed" }
        val fixture = when (intent.getStringExtra("fixture")) {
            null, "wechat" -> Fixture("c473808645052fc750323391731ad53bbccbd2d9bf6da9312aa058ad82cea66b",
                633, 2482, "使用微信扫一扫观看贴膜教程")
            "middle_loss" -> Fixture("0b17e546829dd0d06541a6f26c7900de9e9f4973e27ca4739f2e0a6d79b27582",
                534, 2444, null)
            else -> error("Unknown frozen OCR fixture")
        }
        setContentView(TextView(this).apply { text = "核对同一张扫描图的一次识别与翻译…" })
        // A test request must not change the user's persistent five-failure guard.
        val probeContext = object : ContextWrapper(this) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences(if (name == "ocr_ai_guard") "frozen_probe_ocr_guard" else name, mode)
        }
        ocr = OcrEngine(probeContext)
        Thread({
            val report = JSONObject()
            try {
                val input = File(cacheDir, "frozen-ai-ocr-input.png").readBytes()
                val digest = MessageDigest.getInstance("SHA-256").digest(input)
                    .joinToString("") { "%02x".format(it) }
                check(digest == fixture.sha256) { "Frozen OCR input differs from the reviewed scan" }
                val settings = SettingsStore(this).load()
                check(OcrAiFallbackPolicy.usesAi(settings.ocr, settings.ocrUseAiFallback)) {
                    "The selected OCR route must use AI for this cloud check"
                }
                val bitmap = checkNotNull(BitmapFactory.decodeByteArray(input, 0, input.size))
                try {
                    check(bitmap.width == fixture.width && bitmap.height == fixture.height)
                    val began = SystemClock.elapsedRealtime()
                    val result = ocr.recognizeWithTranslation(bitmap, settings.ocr, settings.api,
                        targetLanguage = TranslationDirection.AUTO_LABEL,
                        autoTranslate = true, combineAiOcrAndTranslation = true,
                        modelStorage = settings.modelStorage, layout = settings.ocrLayout,
                        reuseAiConfig = settings.ocrUseAiFallback, segments = 8)
                    check(result.translation != null) { "Combined OCR did not return a translation" }
                    report.put("request_completed", true)
                        .put("elapsed_ms", SystemClock.elapsedRealtime() - began)
                        .put("input_sha256", digest).put("segments", 8)
                        .put("text", result.text).put("translation", result.translation)
                        .put("contains_visible_cang", result.text.contains("仓"))
                    fixture.expectedText?.let { report.put("source_exact", result.text == it) }
                } finally { bitmap.recycle() }
            } catch (failure: Exception) {
                report.put("request_completed", false).put("failure_type", failure.javaClass.simpleName)
            } finally {
                File(cacheDir, "frozen-ai-ocr-result.json").writeText(report.toString())
                runOnUiThread { if (!isDestroyed) finish() }
            }
        }, "FrozenAiOcrProbe").start()
    }

    override fun onDestroy() {
        if (::ocr.isInitialized) ocr.cancel()
        super.onDestroy()
    }

    private data class Fixture(val sha256: String, val width: Int, val height: Int, val expectedText: String?)
}
