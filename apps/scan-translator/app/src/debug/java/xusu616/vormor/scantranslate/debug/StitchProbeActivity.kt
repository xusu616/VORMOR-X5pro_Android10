package xusu616.vormor.scantranslate.debug

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.SystemClock
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import xusu616.vormor.scantranslate.camera.ScanStitcher
import java.io.File

/** Synthetic only: no camera, settings, credentials or user files are touched. */
class StitchProbeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val output = TextView(this).apply { text = "滑扫合成性能测试…" }
        setContentView(output)
        Thread {
            val scene = Bitmap.createBitmap(1600, 288, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(scene)
            canvas.drawColor(Color.WHITE)
            val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 46f; color = Color.BLACK }
            canvas.drawText("The quick brown fox jumps over the lazy dog. Scanner test.", 0f, 165f, pen)
            val allPixels = IntArray(1600 * 288)
            scene.getPixels(allPixels, 0, 1600, 0, 0, 1600, 288)
            scene.recycle()
            val samples = JSONArray()
            val stitcher = ScanStitcher(480, 288)
            for (offset in listOf(0, 24, 50, 78, 109, 143, 180, 220, 263, 310, 360)) {
                val gray = ByteArray(480 * 288) { index -> allPixels[(index / 480) * 1600 + offset + index % 480].toByte() }
                val start = SystemClock.elapsedRealtime()
                val progress = stitcher.offer(gray)
                samples.put(JSONObject().put("x", offset).put("ms", SystemClock.elapsedRealtime() - start)
                    .put("accepted", progress.accepted).put("frames", progress.frames).put("width", progress.width))
            }
            val final = stitcher.finish()!!
            val report = JSONObject().put("samples", samples).put("width", final.width).put("height", final.height)
                .put("success", final.width == 840)
            File(cacheDir, "stitch-probe.json").writeText(report.toString())
            runOnUiThread { output.text = report.toString() }
        }.start()
    }
}
