package xusu616.vormor.scantranslate.debug

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.widget.TextView
import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import org.opencv.core.Core
import xusu616.vormor.scantranslate.camera.*

/** Frozen, SHA-checked seven-frame fixture. No camera, API or settings access. */
class RejectedFrameReplayActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { text = "比较同一批画面的特征复用…" })
        Thread {
            val report = JSONObject()
            try {
                ScanVisionRuntime.initialize()
                val input = File(cacheDir, "rejected-replay-input")
                val manifest = JSONObject(File(input, "manifest.json").readText())
                val samples = manifest.getJSONArray("samples")
                check(samples.length() == 7)
                val prefix = "P5\n480 288\n255\n".toByteArray()
                val frames = (0 until samples.length()).map { index ->
                    val item = samples.getJSONObject(index)
                    val name = item.getString("file")
                    check(name == "frame-%03d.pgm".format(index))
                    val payload = File(input, name).readBytes()
                    check(hash(payload) == item.getString("sha256"))
                    check(payload.size == prefix.size + 480 * 288)
                    check(payload.copyOfRange(0, prefix.size).contentEquals(prefix))
                    payload.copyOfRange(prefix.size, payload.size)
                }
                // Initialize the native detector before the timed comparison.
                SimilarityScanStitcher(480, 288).use { it.offer(frames.first()) }
                val runs = JSONArray()
                var expectedHash: String? = null
                repeat(3) { round ->
                    for (reuse in if (round % 2 == 0) listOf(false, true) else listOf(true, false)) {
                        Core.setRNGSeed(0)
                        val nativeTrackers = mutableListOf<SimilarityScanStitcher>()
                        val scanner = SegmentedScanStitcher(480, 288, createTracker = {
                            val native = SimilarityScanStitcher(480, 288)
                            nativeTrackers.add(native)
                            if (reuse) native else object : FrameTracker {
                                override val canvasWidth get() = native.canvasWidth
                                override val canvasHeight get() = native.canvasHeight
                                override fun offer(gray: ByteArray) = native.offer(gray)
                                override fun snapshot() = native.snapshot()
                                override fun finish() = native.finish()
                                override fun close() = native.close()
                            }
                        })
                        try {
                            val began = SystemClock.elapsedRealtime()
                            frames.forEach(scanner::offer)
                            val image = checkNotNull(scanner.finish())
                            val elapsed = SystemClock.elapsedRealtime() - began
                            val imageHash = hash("${image.width}x${image.height}/${image.segments}:".toByteArray() + image.pixels)
                            if (expectedHash == null) expectedHash = imageHash
                            check(expectedHash == imageHash) { "Optimization changed the observed image" }
                            runs.put(JSONObject().put("reuse", reuse).put("elapsed_ms", elapsed)
                                .put("extract_count", nativeTrackers.sumOf { it.extractCount })
                                .put("reused_count", nativeTrackers.sumOf { it.reusedRejectedCount })
                                .put("tracker_creates", nativeTrackers.size).put("segments", image.segments)
                                .put("image_sha256", imageHash))
                        } finally { scanner.close() }
                    }
                }
                report.put("passed", true).put("frames", frames.size).put("runs", runs)
            } catch (failure: Exception) {
                report.put("passed", false).put("failure", failure.javaClass.simpleName + ": " + failure.message)
            }
            File(cacheDir, "rejected-replay-results.json").writeText(report.toString())
            runOnUiThread { finish() }
        }.start()
    }

    private fun hash(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }
}
