package xusu616.vormor.scantranslate.debug

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.widget.TextView
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject
import xusu616.vormor.scantranslate.Ui
import xusu616.vormor.scantranslate.backend.OcrEngine
import xusu616.vormor.scantranslate.config.*

class SdModelProbeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); Ui.applyOrientation(this)
        val label = TextView(this).apply { text = "正在验证 SD 模型与本地 OCR…"; textSize = 20f }
        setContentView(label); Ui.immersive(this)
        Thread({
            val result = JSONObject()
            val bitmap = Bitmap.createBitmap(1000, 210, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).apply {
                drawColor(Color.WHITE)
                drawText("Hello scanner", 30f, 140f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.BLACK; textSize = 112f; typeface = Typeface.create("sans-serif", Typeface.BOLD)
                })
            }
            try {
                val text = OcrEngine(this).recognize(bitmap, OcrSettings(OcrMode.LOCAL, "", ""),
                    ApiSettings("", "", "", ""), ModelStorage.APPS2SD, OcrLayout.SCAN_LINE)
                val root = File("/data/sdext2/scan-translator/ocr-models/tessdata")
                result.put("ocr_text", text).put("model_directory", root.absolutePath)
                for (name in arrayOf("eng.traineddata", "chi_sim.traineddata")) {
                    val file = File(root, name)
                    val digest = MessageDigest.getInstance("SHA-256")
                    file.inputStream().use { input -> val buffer = ByteArray(65536); var count = input.read(buffer)
                        while (count >= 0) { if (count > 0) digest.update(buffer, 0, count); count = input.read(buffer) }
                    }
                    result.put(name, JSONObject().put("bytes", file.length()).put("sha256", digest.digest().joinToString("") { "%02x".format(it) }))
                }
                result.put("success", text.contains("Hello", true) && text.contains("scanner", true))
            } catch (failure: Exception) {
                result.put("success", false).put("failure", failure.javaClass.simpleName + ": " + failure.message)
            } finally {
                bitmap.recycle(); File(cacheDir, "sd-model-probe.json").writeText(result.toString(2))
                runOnUiThread { if (!isDestroyed) label.text = result.toString(2) }
            }
        }, "SdModelProbe").start()
    }
}
