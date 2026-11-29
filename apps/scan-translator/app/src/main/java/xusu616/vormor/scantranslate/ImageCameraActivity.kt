package xusu616.vormor.scantranslate

import android.app.Activity
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.hardware.Camera
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Log
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import xusu616.vormor.scantranslate.camera.CameraOrientation
import xusu616.vormor.scantranslate.camera.ImageLoader
import xusu616.vormor.scantranslate.config.SettingsStore

/** Device-specific still camera. Camera1/JPEG/preview share one orientation profile. */
@Suppress("DEPRECATION")
class ImageCameraActivity : WorkspaceActivity(), TextureView.SurfaceTextureListener {
    private class Session(val revision: Int, val camera: Camera,
                          val direction: CameraOrientation, val width: Int, val height: Int,
                          val audit: JSONObject?) {
        var capturing = false
    }

    private val cameraThread = HandlerThread("ImageStillCamera")
    private lateinit var cameraHandler: Handler
    private val revision = AtomicInteger()
    private val publication = Any()
    private var resumed = false
    private var cameraId = 1
    private lateinit var output: Uri
    private lateinit var preview: TextureView
    private lateinit var previewPane: FrameLayout
    private lateinit var shutter: Button
    private lateinit var switchCamera: Button
    private lateinit var status: TextView
    // Camera and callbacks are owned only by cameraThread.
    private var session: Session? = null
    private var previewWidth = 0
    private var previewHeight = 0
    private var previewDirection: CameraOrientation? = null
    private val debugAuditEnabled get() = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyOrientation(this)
        val destination = intent.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT)
        // This non-exported Activity writes only the parent's private FileProvider output.
        if (destination == null || destination.scheme != "content" || destination.authority != "$packageName.imageinput") {
            setResult(RESULT_CANCELED); finish(); return
        }
        output = destination
        cameraId = savedInstanceState?.getInt("camera_id") ?: SettingsStore(this).load(false).cameraId
        cameraThread.start()
        cameraHandler = Handler(cameraThread.looper)
        buildUi()
    }

    private fun buildUi() {
        val d = { value: Int -> Ui.dp(this, value) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Ui.background)
            setPadding(d(8), d(8), d(8), d(8))
        }
        val rail = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val back = Ui.button(this, "返回").apply { setOnClickListener { finish() } }
        shutter = Ui.button(this, "拍照", true).apply {
            isEnabled = false
            setOnClickListener { capture() }
        }
        switchCamera = Ui.button(this, "镜头 $cameraId").apply {
            setOnClickListener {
                val count = Camera.getNumberOfCameras()
                if (count == 0) { status.text = "设备没有可用镜头。"; return@setOnClickListener }
                cameraId = if (cameraId in 0 until count) (cameraId + 1) % count else 0
                text = "镜头 $cameraId"
                restartPreview()
            }
        }
        for ((index, button) in listOf(back, shutter, switchCamera).withIndex()) {
            rail.addView(button, LinearLayout.LayoutParams(d(68), 0, 1f).apply {
                if (index < 2) bottomMargin = d(8)
            })
        }
        root.addView(rail, LinearLayout.LayoutParams(d(68), -1).apply { rightMargin = d(8) })
        val workspace = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        previewPane = FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitPreview() }
        }
        preview = TextureView(this).apply { surfaceTextureListener = this@ImageCameraActivity }
        previewPane.addView(preview, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        workspace.addView(previewPane, LinearLayout.LayoutParams(-1, 0, 1f))
        status = Ui.text(this, "正在连接镜头…", 12f).apply {
            setPadding(0, d(4), 0, 0); setTextColor(Ui.muted)
        }
        workspace.addView(status, LinearLayout.LayoutParams(-1, -2))
        root.addView(workspace, LinearLayout.LayoutParams(0, -1, 1f))
        setContentView(root)
    }

    private fun displayDegrees(): Int = when (windowManager.defaultDisplay.rotation) {
        Surface.ROTATION_0 -> 0
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> error("Invalid display rotation")
    }

    private fun restartPreview() {
        shutter.isEnabled = false
        previewDirection = null
        preview.scaleX = 1f
        val token = revision.incrementAndGet()
        val texture = if (preview.isAvailable) preview.surfaceTexture else null
        val requestedId = cameraId
        val degrees = displayDegrees()
        cameraHandler.post {
            releaseSession()
            if (texture == null || revision.get() != token) return@post
            var opened: Camera? = null
            try {
                if (requestedId !in 0 until Camera.getNumberOfCameras())
                    throw IOException("所选镜头不存在，请切换镜头")
                val info = Camera.CameraInfo().also { Camera.getCameraInfo(requestedId, it) }
                val direction = CameraOrientation.forM19X6(requestedId,
                    info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT, info.orientation, degrees)
                val owned = Camera.open(requestedId)
                opened = owned
                val parameters = owned.parameters
                val pictures = parameters.supportedPictureSizes.orEmpty()
                    .filter { it.width > 0 && it.height > 0 && it.width.toLong() * it.height <= 8L * 1024 * 1024 }
                val picture = pictures.maxByOrNull { it.width.toLong() * it.height }
                    ?: throw IOException("镜头没有适合设备内存预算的拍照尺寸")
                val previews = parameters.supportedPreviewSizes.orEmpty()
                    .filter { it.width > 0 && it.height > 0 && it.width.toLong() * it.height <= 640L * 480 }
                    .sortedByDescending { it.width * it.height }
                val size = previews.minByOrNull {
                    kotlin.math.abs(it.width.toDouble() / it.height - picture.width.toDouble() / picture.height)
                } ?: throw IOException("镜头没有适合此设备的预览尺寸")
                parameters.setPictureSize(picture.width, picture.height)
                parameters.setPreviewSize(size.width, size.height)
                parameters.pictureFormat = android.graphics.ImageFormat.JPEG
                parameters.jpegQuality = 95
                // Request raw sensor-order pixels; apply the shared profile exactly once
                // after decoding. EXIF from this request cannot rotate the image twice.
                parameters.setRotation(0)
                owned.parameters = parameters
                val accepted = owned.parameters
                if (accepted.pictureSize.width != picture.width || accepted.pictureSize.height != picture.height ||
                    accepted.previewSize.width != size.width || accepted.previewSize.height != size.height ||
                    accepted.getInt("rotation") != 0) throw IOException("镜头没有接受拍照配置")
                val audit = if (debugAuditEnabled) JSONObject()
                    .put("event", "preview_ready").put("session", token).put("camera_id", requestedId)
                    .put("sensor_degrees", info.orientation).put("facing", info.facing)
                    .put("display_degrees", degrees).put("preview_degrees", direction.previewDegrees)
                    .put("image_degrees", direction.imageDegrees).put("unmirror_preview", direction.unmirrorPreview)
                    .put("preview_width", size.width).put("preview_height", size.height)
                    .put("picture_width", picture.width).put("picture_height", picture.height)
                    .put("jpeg_requested_rotation", 0) else null
                val current = Session(token, owned, direction, size.width, size.height, audit)
                session = current
                opened = null // session is now the sole owner, including setup failure paths
                owned.setErrorCallback { error, source ->
                    if (session === current && current.camera === source) fail(current.revision, "镜头连接中断（$error）")
                }
                owned.setDisplayOrientation(direction.previewDegrees)
                texture.setDefaultBufferSize(size.width, size.height)
                owned.setPreviewTexture(texture)
                owned.startPreview()
                val lighting = owned.parameters
                if (Camera.Parameters.FLASH_MODE_TORCH in lighting.supportedFlashModes.orEmpty()) {
                    lighting.flashMode = Camera.Parameters.FLASH_MODE_TORCH
                    owned.parameters = lighting
                }
                if (revision.get() != token) { releaseSession(); return@post }
                audit?.put("torch", owned.parameters.flashMode == Camera.Parameters.FLASH_MODE_TORCH)
                if (audit != null) Log.d("ImageCameraAudit", audit.toString())
                runOnUiThread {
                    if (revision.get() != token || !resumed) return@runOnUiThread
                    previewWidth = size.width; previewHeight = size.height
                    previewDirection = direction
                    preview.scaleX = if (direction.unmirrorPreview) -1f else 1f
                    fitPreview()
                    shutter.isEnabled = true; switchCamera.isEnabled = true
                    status.text = "镜头 $requestedId · ${picture.width}×${picture.height}；拍照后进入裁切。"
                }
            } catch (failure: IOException) {
                opened?.release()
                fail(token, "无法连接拍照镜头：${failure.message}")
            } catch (failure: RuntimeException) {
                opened?.release()
                fail(token, "无法打开拍照镜头：${failure.message}；若照明磁贴占用镜头，请先关闭它。")
            }
        }
    }

    private fun fitPreview() {
        val direction = previewDirection ?: return
        if (previewPane.width <= 0 || previewPane.height <= 0) return
        val rotated = direction.previewDegrees % 180 != 0
        val width = if (rotated) previewHeight else previewWidth
        val height = if (rotated) previewWidth else previewHeight
        val scale = minOf(previewPane.width.toFloat() / width, previewPane.height.toFloat() / height)
        val targetWidth = (width * scale).toInt()
        val targetHeight = (height * scale).toInt()
        if (preview.width != targetWidth || preview.height != targetHeight)
            preview.layoutParams = FrameLayout.LayoutParams(targetWidth, targetHeight, Gravity.CENTER)
    }

    private fun capture() {
        shutter.isEnabled = false; switchCamera.isEnabled = false
        status.text = "正在拍照…"
        val token = revision.get()
        cameraHandler.post {
            val current = session
            if (current == null || current.revision != token || revision.get() != token) return@post
            check(!current.capturing) { "One camera session cannot take two pictures at once" }
            current.capturing = true
            try {
                current.camera.takePicture(null, null, Camera.PictureCallback { bytes, source ->
                    if (session !== current || current.camera !== source || revision.get() != token) return@PictureCallback
                    releaseSession()
                    savePhoto(current, bytes)
                })
            } catch (failure: RuntimeException) {
                fail(token, "拍照失败：${failure.message}")
            }
        }
    }

    private fun savePhoto(current: Session, jpeg: ByteArray?) {
        val token = current.revision
        var bitmap: Bitmap? = null
        try {
            if (jpeg == null || jpeg.isEmpty()) throw IOException("镜头没有返回照片")
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("镜头返回了无效 JPEG")
            var sample = 1
            while ((maxOf(bounds.outWidth, bounds.outHeight).toLong() + sample - 1) / sample > ImageLoader.MAX_EDGE)
                sample *= 2
            val decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size,
                BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 })
                ?: throw IOException("拍照图片无法解码")
            val aligned = ImageLoader.rotate(decoded, current.direction.imageDegrees)
            bitmap = aligned
            val encoded = ByteArrayOutputStream().use {
                if (!aligned.compress(Bitmap.CompressFormat.JPEG, 95, it)) throw IOException("照片编码失败")
                it.toByteArray()
            }
            // Only metadata leaves this worker. No URI, text, thumbnail or pixel
            // content is logged, and release builds do not calculate the hash.
            val photoAudit = current.audit?.let {
                val hash = MessageDigest.getInstance("SHA-256").digest(encoded).joinToString("") { byte ->
                    (byte.toInt() and 0xff).toString(16).padStart(2, '0')
                }
                JSONObject(it.toString()).put("event", "photo_saved")
                    .put("raw_jpeg_width", bounds.outWidth).put("raw_jpeg_height", bounds.outHeight)
                    .put("jpeg_width", aligned.width).put("jpeg_height", aligned.height)
                    .put("jpeg_bytes", encoded.size).put("jpeg_sha256", hash)
            }
            // Publication and lifecycle cancellation share this short file-write gate.
            // The parent cannot begin another capture while an old writer owns its URI.
            synchronized(publication) {
                if (revision.get() != token) return
                contentResolver.openOutputStream(output, "wt")?.use {
                    it.write(encoded)
                } ?: throw IOException("无法保存本次照片")
                // Emit only after the output has closed successfully, while this
                // session still owns publication of the parent's current photo.
                if (photoAudit != null) Log.d("ImageCameraAudit", photoAudit.toString())
            }
            runOnUiThread {
                if (revision.get() == token && resumed) {
                    setResult(RESULT_OK, Intent().setData(output)); finish()
                }
            }
        } catch (failure: IOException) {
            fail(token, "保存照片失败：${failure.message}")
        } catch (_: SecurityException) {
            fail(token, "本次照片的临时文件权限已失效，请返回后重新拍照。")
        } finally { bitmap?.recycle() }
    }

    private fun fail(token: Int, message: String) {
        releaseSession()
        runOnUiThread {
            if (revision.get() != token || !resumed) return@runOnUiThread
            shutter.isEnabled = false; switchCamera.isEnabled = true
            status.text = message
        }
    }

    private fun releaseSession() {
        val current = session ?: return
        session = null
        try { current.camera.release() }
        catch (failure: RuntimeException) { Log.w("ImageStillCamera", "Camera service failed during release", failure) }
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        if (resumed) restartPreview()
    }
    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) { fitPreview() }
    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        synchronized(publication) { revision.incrementAndGet() }
        if (!cameraHandler.post { releaseSession(); surface.release() }) surface.release()
        return false // Camera thread releases the surface only after releasing its camera.
    }

    override fun onResume() {
        super.onResume()
        if (!::cameraHandler.isInitialized) return
        resumed = true; Ui.applyOrientation(this); Ui.immersive(this)
        if (preview.isAvailable) restartPreview()
    }
    override fun onPause() {
        resumed = false
        if (::cameraHandler.isInitialized) {
            synchronized(publication) { revision.incrementAndGet() }
            shutter.isEnabled = false
            cameraHandler.post { releaseSession() }
        }
        super.onPause()
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus); if (hasFocus) Ui.immersive(this)
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("camera_id", cameraId); super.onSaveInstanceState(outState)
    }
    override fun onDestroy() {
        if (::cameraHandler.isInitialized) cameraHandler.post { releaseSession(); cameraThread.quitSafely() }
        super.onDestroy()
    }
}
