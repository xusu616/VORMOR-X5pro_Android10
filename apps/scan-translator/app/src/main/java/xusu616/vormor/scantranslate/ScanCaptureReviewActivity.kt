package xusu616.vormor.scantranslate

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import org.json.JSONException
import org.json.JSONObject

/** Read-only view of the most recent image actually delivered to OCR. */
class ScanCaptureReviewActivity : Activity() {
    private lateinit var imageView: ImageView
    private lateinit var imageScroll: HorizontalScrollView
    private lateinit var information: TextView
    private lateinit var smaller: Button
    private lateinit var larger: Button
    private lateinit var fitWidth: Button
    private var captureBitmap: Bitmap? = null
    private var loader: Thread? = null
    private val zoomLevels = doubleArrayOf(.5, .75, 1.0, 1.5, 2.0, 3.0)
    private var zoomIndex = FIT_WIDTH_INDEX

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyOrientation(this)
        val d = { value: Int -> Ui.dp(this, value) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.background)
            setPadding(d(8), d(6), d(8), d(6))
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(Ui.button(this, "返回").apply { setOnClickListener { finish() } },
            LinearLayout.LayoutParams(d(58), d(36)))
        header.addView(Ui.text(this, "  上次采集", 17f), LinearLayout.LayoutParams(0, d(36), 1f))
        smaller = Ui.button(this, "缩小").apply {
            setOnClickListener { zoomIndex--; updateImageSize() }
        }
        fitWidth = Ui.button(this, "适宽").apply {
            setOnClickListener { zoomIndex = FIT_WIDTH_INDEX; updateImageSize() }
        }
        larger = Ui.button(this, "放大").apply {
            setOnClickListener { zoomIndex++; updateImageSize() }
        }
        for (button in listOf(smaller, fitWidth, larger)) {
            button.isEnabled = false
            header.addView(button, LinearLayout.LayoutParams(d(58), d(36)).apply { leftMargin = d(6) })
        }
        root.addView(header)
        information = Ui.text(this, "正在读取上次送入 OCR 的图片…", 12f).apply {
            setPadding(d(4), d(5), d(4), d(5))
            setTextColor(Ui.muted)
        }
        root.addView(information, LinearLayout.LayoutParams(-1, -2))
        imageView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.WHITE)
            contentDescription = "上次实际送入 OCR 的采集图片"
        }
        imageScroll = HorizontalScrollView(this).apply {
            isFillViewport = true
            addView(imageView, FrameLayout.LayoutParams(1, 1))
        }
        val verticalScroll = ScrollView(this).apply {
            background = Ui.card()
            clipToOutline = true
            addView(imageScroll, FrameLayout.LayoutParams(-1, -2))
            addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
                if (right - left != oldRight - oldLeft && captureBitmap != null) updateImageSize()
            }
        }
        root.addView(verticalScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        loader = Thread(::loadCapture, "ScanCaptureReview").also { it.start() }
    }

    private fun loadCapture() {
        val imageFile = File(cacheDir, "sliding/last-scan.png")
        if (!imageFile.isFile) {
            showInformation("尚无上次采集。请先按住扫描头滑扫，再松开完成一次扫描。")
            return
        }
        try {
            val capture = readCapture(imageFile)
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    capture.bitmap.recycle()
                } else {
                    captureBitmap = capture.bitmap
                    imageView.setImageBitmap(capture.bitmap)
                    information.text = capture.information
                    imageScroll.post { if (!isDestroyed) updateImageSize() }
                }
            }
        } catch (failure: IOException) {
            showInformation("上次采集图片无法读取：${failure.message}")
        } catch (_: SecurityException) {
            showInformation("应用无法访问上次采集图片，请检查当前存储挂载。")
        }
    }

    private data class Capture(val bitmap: Bitmap, val information: String)

    private fun readCapture(imageFile: File): Capture {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        var imageHash: String
        // Retain one file descriptor: an atomic replacement cannot mix two scans here.
        val bitmap = FileInputStream(imageFile).use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 ||
                bounds.outWidth.toLong() * bounds.outHeight > MAX_CAPTURE_PIXELS) {
                throw IOException("缓存图片尺寸无效或超过扫描图片内存预算")
            }
            stream.channel.position(0)
            imageHash = sha256(stream)
            stream.channel.position(0)
            BitmapFactory.decodeStream(stream, null, BitmapFactory.Options().apply {
                inScaled = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }) ?: throw IOException("缓存文件不是完整图片")
        }
        val statistics = readStatistics(File(imageFile.parentFile, "last-scan.json"),
            imageHash, bounds.outWidth, bounds.outHeight)
        return Capture(bitmap, "${bounds.outWidth}×${bounds.outHeight} · 实际送入 OCR 的图片\n$statistics")
    }

    private fun readStatistics(file: File, imageHash: String, width: Int, height: Int): String {
        return try {
            if (!file.isFile) return "旧版本采集未保存统计；上下拖动，放大后可左右拖动。"
            val data = JSONObject(file.readText())
            val received = nonNegativeInteger(data, "received")
            val processed = nonNegativeInteger(data, "processed")
            val accepted = nonNegativeInteger(data, "accepted")
            val segments = nonNegativeInteger(data, "segments")
            val elapsed = nonNegativeInteger(data, "elapsed_ms")
            val interval = nonNegativeInteger(data, "capture_interval_ms")
            if (data.getString("image_sha256") != imageHash ||
                nonNegativeInteger(data, "width") != width.toLong() ||
                nonNegativeInteger(data, "height") != height.toLong() ||
                accepted > processed || processed > received || segments == 0L ||
                segments > accepted || elapsed == 0L) {
                return "图片与统计不一致，本页仅显示图片；上下或左右拖动查看。"
            }
            val duration = String.format(Locale.ROOT, "%.1f", elapsed / 1000.0)
            val actualRate = String.format(Locale.ROOT, "%.1f", processed * 1000.0 / elapsed)
            val limit = if (interval == 0L) "自动" else
                String.format(Locale.ROOT, "%.1f 帧/秒", 1000.0 / interval)
            "收到 $received · 处理 $processed · 保留 $accepted 帧 · $segments 段\n" +
                "$duration 秒 · 实际处理 $actualRate 帧/秒 · 采集上限 $limit"
        } catch (_: IOException) {
            "统计文件无法读取，本页仅显示图片；上下或左右拖动查看。"
        } catch (_: JSONException) {
            "统计文件格式不完整，本页仅显示图片；上下或左右拖动查看。"
        } catch (_: SecurityException) {
            "统计文件无法访问，本页仅显示图片；上下或左右拖动查看。"
        }
    }

    private fun nonNegativeInteger(data: JSONObject, key: String): Long {
        val value = data.get(key)
        if (value !is Number) throw JSONException("Capture $key must be an integer")
        val number = value.toLong()
        if (number < 0 || value.toDouble() != number.toDouble())
            throw JSONException("Capture $key must be a non-negative integer")
        return number
    }

    private fun sha256(stream: FileInputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            if (Thread.currentThread().isInterrupted) throw IOException("查看已结束")
            val count = stream.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun showInformation(message: String) {
        runOnUiThread { if (!isFinishing && !isDestroyed) information.text = message }
    }

    private fun updateImageSize() {
        val bitmap = captureBitmap ?: return
        // The viewport can still have zero width while the first layout is pending.
        if (imageScroll.width == 0) return
        val size = ScanReviewScale.layoutSize(bitmap.width, bitmap.height,
            imageScroll.width, zoomLevels[zoomIndex])
        imageView.layoutParams = FrameLayout.LayoutParams(size.width, size.height)
        smaller.isEnabled = zoomIndex > 0
        larger.isEnabled = zoomIndex < zoomLevels.lastIndex
        fitWidth.isEnabled = true
        fitWidth.text = if (zoomIndex == FIT_WIDTH_INDEX) "适宽" else
            "${(zoomLevels[zoomIndex] * 100).toInt()}%"
    }

    override fun onResume() {
        super.onResume()
        Ui.applyOrientation(this)
        Ui.immersive(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Ui.immersive(this)
    }

    override fun onDestroy() {
        loader?.interrupt()
        imageView.setImageDrawable(null)
        captureBitmap?.recycle()
        captureBitmap = null
        super.onDestroy()
    }

    companion object {
        private const val FIT_WIDTH_INDEX = 2
        private const val MAX_CAPTURE_PIXELS = 8192L * 1024
    }
}
