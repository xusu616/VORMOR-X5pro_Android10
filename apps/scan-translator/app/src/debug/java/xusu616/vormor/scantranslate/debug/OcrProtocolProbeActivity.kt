package xusu616.vormor.scantranslate.debug

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import java.io.File
import org.json.JSONObject
import xusu616.vormor.scantranslate.backend.BackendException
import xusu616.vormor.scantranslate.backend.ResponseParsers

/** Fixed offline protocol cases. No camera, network, preferences or keys are accessed. */
class OcrProtocolProbeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val report = JSONObject()
        try {
            check(ResponseParsers.aiOcrText("""{"text":"使用微信扫一扫"}""") == "使用微信扫一扫")
            val rejected = listOf(
                """{"text":""}""",
                """{"text":"使用微信扫一扫\n<NO - TEXT>"}""",
                """{"text":3}""",
                "<NO_TEXT>"
            )
            for (raw in rejected) {
                var failed = false
                try { ResponseParsers.aiOcrText(raw) }
                catch (_: BackendException) { failed = true }
                check(failed) { "Malformed OCR result was accepted" }
            }
            val combined = ResponseParsers.aiOcrTranslation(
                """{"text":"你好 hello 123!","translation":"Hello 你好 123!"}""")
            check(combined.text == "你好 hello 123!" && combined.translation == "Hello 你好 123!")
            val rejectedCombined = listOf(
                """{"text":"","translation":"invented"}""",
                """{"text":"source","translation":""}""",
                """{"text":"source"}""",
                """{"text":3,"translation":"translation"}""",
                """{"text":"source","translation":null}""",
                """{"text":"source <NO - TEXT>","translation":"translation"}""",
                """{"text":"source","translation":"translation <NO_TEXT>"}""",
                "not json"
            )
            for (raw in rejectedCombined) {
                var failed = false
                try { ResponseParsers.aiOcrTranslation(raw) }
                catch (_: BackendException) { failed = true }
                check(failed) { "Malformed combined OCR result was accepted" }
            }
            report.put("passed", true).put("cases", rejected.size + rejectedCombined.size + 2)
        } catch (failure: RuntimeException) {
            report.put("passed", false).put("failure", failure.javaClass.simpleName)
        }
        File(cacheDir, "ocr-protocol-probe.json").writeText(report.toString())
        setContentView(TextView(this).apply { text = report.toString() })
        finish()
    }
}
