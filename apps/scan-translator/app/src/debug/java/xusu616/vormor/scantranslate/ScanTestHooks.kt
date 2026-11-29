package xusu616.vormor.scantranslate

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.UUID
import org.json.JSONObject

/** Debug-only, explicitly armed capture. Release hooks never record image data. */
object ScanTestHooks {
    private const val FRAME_LIMIT = 32
    private const val TAG = "ScanDiagnostic"
    private val lock = Any()
    private var requested = false
    private var capture: Capture? = null

    @Volatile var suppressCamera = false

    private class Capture(val owner: Any, val directory: File) {
        var lastIndex = -1
        var failed = false
    }

    /** Arms the next scan, not the scan already in progress. It does not open a camera. */
    fun requestOnce() {
        synchronized(lock) { requested = true }
    }

    /** Call on the scan worker while its NV21 callback buffer is still owned. */
    fun recordProcessedFrame(
        cacheDirectory: File,
        owner: Any,
        index: Int,
        rawWidth: Int,
        rawHeight: Int,
        nv21: ByteArray,
        rotationDegrees: Int,
        width: Int,
        height: Int,
        pixels: ByteArray
    ) {
        val current = synchronized(lock) {
            if (index == 0 && requested) {
                requested = false
                capture = Capture(owner, File(cacheDirectory, "scan-diagnostic-${UUID.randomUUID()}"))
            }
            capture?.takeIf { it.owner === owner && !it.failed && index < FRAME_LIMIT }
        } ?: return

        require(index >= 0 && index > current.lastIndex) { "Diagnostic frame indexes must increase" }
        require(rawWidth > 0 && rawHeight > 0 && width > 0 && height > 0)
        val rawLength = rawWidth.toLong() * rawHeight
        require(rawLength <= nv21.size && rawLength <= Int.MAX_VALUE)
        require(pixels.size.toLong() == width.toLong() * height)
        require(rotationDegrees in setOf(0, 90, 180, 270))

        try {
            if (index == 0 && !current.directory.mkdir()) {
                throw IOException("Cannot create unique scan diagnostic directory")
            }
            val suffix = index.toString().padStart(3, '0')
            // Preserve the actual Y plane before rotation/crop. The recorded rotation
            // is applied offline, avoiding a second image transform in the live worker.
            writePgm(File(current.directory, "raw-$suffix.pgm"), rawWidth, rawHeight, nv21, rawLength.toInt())
            writePgm(File(current.directory, "frame-$suffix.pgm"), width, height, pixels, pixels.size)
            File(current.directory, "frame-$suffix.json").writeText(JSONObject()
                .put("processed_index", index)
                .put("owner_identity", System.identityHashCode(owner))
                .put("raw_width", rawWidth).put("raw_height", rawHeight)
                .put("raw_format", "NV21_Y_UNROTATED")
                .put("rotation_degrees", rotationDegrees)
                .put("width", width).put("height", height)
                .put("elapsed_realtime_ms", SystemClock.elapsedRealtime())
                .toString())
            current.lastIndex = index
            File(cacheDirectory, "tail-diagnostic-latest.json").writeText(JSONObject()
                .put("directory", current.directory.name)
                .put("frame_count", index + 1)
                .put("frame_limit", FRAME_LIMIT)
                .toString())
        } catch (failure: IOException) {
            // Diagnostics must not discard a usable camera frame when cache storage
            // fills or becomes unavailable. Stop only this diagnostic capture.
            synchronized(lock) { current.failed = true }
            Log.w(TAG, "Disabled this scan diagnostic capture after cache I/O failure", failure)
        }
    }

    private fun writePgm(file: File, width: Int, height: Int, pixels: ByteArray, count: Int) {
        file.outputStream().use { output ->
            output.write("P5\n$width $height\n255\n".toByteArray(Charsets.US_ASCII))
            output.write(pixels, 0, count)
        }
    }

    fun interceptCapture(context: Context): Boolean {
        if (!suppressCamera) return false
        val fromRootAction = (context as? MainActivity)?.intent?.action == MainActivity.SCAN_ACTION
        File(context.cacheDir, "root-bridge-probe.json").writeText(JSONObject()
            .put("scan_received", true).put("background_action", fromRootAction)
            .put("camera_opened", false).toString())
        return true
    }
}
