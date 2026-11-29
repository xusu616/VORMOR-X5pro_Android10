package xusu616.vormor.scantranslate.debug

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.graphics.Bitmap
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import xusu616.vormor.scantranslate.camera.ScanVisionRuntime
import xusu616.vormor.scantranslate.camera.ScanBitmaps
import xusu616.vormor.scantranslate.camera.SimilarityScanStitcher

/** Replays only the locally supplied bounded diagnostic sample. No network/config access. */
class SimilarityReplayActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val view = TextView(this).apply { text = "回放真实滑扫样本…" }
        setContentView(view)
        Thread {
            val report = JSONObject()
            var stitcher: SimilarityScanStitcher? = null
            try {
                ScanVisionRuntime.initialize()
                // Never replay the live recorder's session directories: a previous process
                // may have reused its session number and left frames from a different scan.
                val frames = checkNotNull(File(cacheDir, "replay-similarity-input").listFiles { file -> file.extension == "pgm" })
                    .sortedBy { it.name }
                check(frames.size == 32) { "Expected the complete 32-frame replay fixture" }
                val samples = JSONArray()
                stitcher = SimilarityScanStitcher(480, 288)
                for (file in frames) {
                    val all = file.readBytes()
                    check(all.size == "P5\n480 288\n255\n".toByteArray().size + 480 * 288) { "Unexpected replay frame size" }
                    val gray = all.copyOfRange(all.size - 480 * 288, all.size)
                    val began = SystemClock.elapsedRealtime()
                    val result = stitcher.offer(gray)
                    val hash = MessageDigest.getInstance("SHA-256").digest(all).joinToString("") { "%02x".format(it) }
                    samples.put(JSONObject().put("frame", file.name).put("sha256", hash).put("accepted", result.accepted).put("frames", result.frames)
                        .put("width", result.width).put("message", result.message).put("ms", SystemClock.elapsedRealtime() - began))
                }
                val image = stitcher.finish()
                report.put("samples", samples)
                if (image != null) {
                    val bitmap = ScanBitmaps.fromGray(image.width, image.height, image.pixels)
                    try { File(cacheDir, "similarity-replay.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                    finally { bitmap.recycle() }
                    report.put("width", image.width).put("height", image.height)
                }
            } catch (failure: Exception) { report.put("failure", failure.toString()) }
            finally { stitcher?.close() }
            File(cacheDir, "similarity-replay.json").writeText(report.toString())
            runOnUiThread { view.text = report.toString() }
        }.start()
    }
}
