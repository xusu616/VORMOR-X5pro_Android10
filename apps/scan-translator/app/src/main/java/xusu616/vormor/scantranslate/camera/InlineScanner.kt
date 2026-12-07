package xusu616.vormor.scantranslate.camera

import xusu616.vormor.scantranslate.AppLog
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.Camera
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Bounded latest-frame processing. Camera and matching stay off the UI thread. */
@Suppress("DEPRECATION")
internal class InlineScanner(
    private val cacheDirectory: File,
    private val onReady: (width: Int, height: Int, orientation: CameraOrientation, light: Boolean) -> Unit,
    private val onProgress: (message: String, width: Int, acceptedFrames: Int) -> Unit,
    private val onPartial: (GrayImage) -> Unit,
    private val onComplete: (GrayImage) -> Unit,
    private val onFailure: (String) -> Unit,
    private val onFrameRetained: () -> Unit = {}
) {
    private val cameraThread = HandlerThread("scan-camera").apply { start() }
    private val cameraHandler = Handler(cameraThread.looper)
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val revision = AtomicInteger()
    private val destroyed = AtomicBoolean()
    private var current: Session? = null // camera-thread owned

    private class Session(val id: Int, val admission: ScanFrameAdmission) {
        // Only cameraHandler reads/writes camera state.
        var camera: Camera? = null
        var active = false
        var stopRequested = false
        var finishing = false
        var terminal = false
        val failed = AtomicBoolean()
        var lastFrameAt = 0L
        var openedAt = 0L
        @Volatile var captureEndedAt = 0L
        val frames = LatestScanFrames()
        var rawWidth = 0
        var rawHeight = 0
        var imageDegrees = 0
        var liveText = false
        // Only worker reads/writes matching state. Session-local ownership prevents
        // cancelled work from clearing or overwriting a new scan.
        var stitcher: SegmentedScanStitcher? = null
        var lastPartialAt = 0L
        var lastPartialWidth = 0
        var lastPartialSegments = 0
        var processedFrames = 0
        var matchingMillis = 0L
        var maximumMatchMillis = 0L
        @Volatile var receivedFrames = 0
        @Volatile var admittedFrames = 0
        var acceptedFrames = 0
        var lastMatchMessage = ""
    }

    fun start(texture: SurfaceTexture, cameraId: Int, displayDegrees: Int, liveText: Boolean,
              captureIntervalMillis: Long = 0L) {
        check(!destroyed.get()) { "Cannot start a destroyed scanner" }
        val admission = ScanFrameAdmission(captureIntervalMillis)
        val session = Session(revision.incrementAndGet(), admission)
        cameraHandler.post {
            if (!isCurrent(session)) return@post
            current?.let { previous ->
                previous.terminal = true
                previous.frames.stop(); previous.frames.discardPending()
                releaseCamera(previous)
                worker.execute { previous.stitcher?.close(); previous.stitcher = null }
            }
            current = session
            try {
                val info = Camera.CameraInfo().also { Camera.getCameraInfo(cameraId, it) }
                val direction = CameraOrientation.forM19X6(cameraId,
                    info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT, info.orientation, displayDegrees)
                val opened = Camera.open(cameraId)
                session.camera = opened
                opened.setErrorCallback { error, source ->
                    if (session.camera === source) fail(session, "扫描镜头连接中断（$error）")
                }
                val parameters = opened.parameters
                val sizes = parameters.supportedPreviewSizes ?: throw IllegalStateException("镜头未提供预览尺寸")
                val size = sizes.firstOrNull { it.width == 640 && it.height == 480 }
                    ?: sizes.filter { it.width > 0 && it.height > 0 && it.width % 2 == 0 && it.height % 2 == 0 &&
                        it.width.toLong() * it.height <= 640L * 480L }.maxByOrNull { it.width * it.height }
                    ?: throw IllegalStateException("镜头没有适合连续扫描的预览尺寸")
                if (ImageFormat.NV21 !in parameters.supportedPreviewFormats.orEmpty())
                    throw IllegalStateException("镜头不支持 NV21 连续取帧")
                parameters.setPreviewSize(size.width, size.height)
                parameters.previewFormat = ImageFormat.NV21
                opened.parameters = parameters
                val actual = opened.parameters
                if (actual.previewSize.width != size.width || actual.previewSize.height != size.height ||
                    actual.previewFormat != ImageFormat.NV21)
                    throw IllegalStateException("镜头没有接受指定的 NV21 预览配置")
                opened.setDisplayOrientation(direction.previewDegrees)
                texture.setDefaultBufferSize(size.width, size.height)
                opened.setPreviewTexture(texture)
                opened.startPreview()
                val lights = opened.parameters
                if (Camera.Parameters.FLASH_MODE_TORCH in lights.supportedFlashModes.orEmpty()) {
                    lights.flashMode = Camera.Parameters.FLASH_MODE_TORCH
                    opened.parameters = lights
                }
                val torch = opened.parameters.flashMode == Camera.Parameters.FLASH_MODE_TORCH
                session.active = true
                session.rawWidth = size.width; session.rawHeight = size.height
                session.imageDegrees = direction.imageDegrees; session.liveText = liveText
                session.openedAt = SystemClock.uptimeMillis()
                val expectedBytes = size.width * size.height * 3 / 2
                opened.setPreviewCallbackWithBuffer { bytes, source ->
                    if (!isCurrent(session) || !session.active || session.camera !== source) return@setPreviewCallbackWithBuffer
                    if (bytes == null || bytes.size < expectedBytes) {
                        fail(session, "扫描镜头返回了不完整的 NV21 图像，请重新开始")
                        return@setPreviewCallbackWithBuffer
                    }
                    session.receivedFrames++
                    if (session.stopRequested) {
                        // The final callback bypasses the configured limit without replacing
                        // an already selected tail. All three camera buffers remain bounded.
                        finishOnCameraThread(session, bytes)
                        return@setPreviewCallbackWithBuffer
                    }
                    if (!session.admission.select(SystemClock.uptimeMillis())) {
                        returnBuffer(session, bytes)
                        return@setPreviewCallbackWithBuffer
                    }
                    session.admittedFrames++
                    session.frames.offer(bytes)?.let { returnBuffer(session, it) }
                    pumpFrames(session)
                }
                repeat(3) { opened.addCallbackBuffer(ByteArray(expectedBytes)) }
                post(session) { onReady(size.width, size.height, direction, torch) }
                cameraHandler.postDelayed({
                    if (isCurrent(session) && session.active && session.lastFrameAt == 0L)
                        fail(session, "扫描镜头没有返回预览帧，请退出后重新开始")
                }, 3000)
                AppLog.i(TAG) { "Inline camera $cameraId ready ${size.width}x${size.height}, torch=$torch, captureInterval=${session.admission.intervalMillis}ms" }
            } catch (failure: RuntimeException) {
                AppLog.e(TAG, failure) { "Camera setup failed" }
                fail(session, "无法打开扫描镜头：${failure.message}")
            } catch (failure: IOException) {
                fail(session, "无法连接扫描预览：${failure.message}")
            }
        }
    }

    fun finish() {
        val requestedSession = revision.get()
        cameraHandler.post {
            val session = current ?: return@post
            if (session.id != requestedSession || !isCurrent(session) || session.terminal) return@post
            if (session.stopRequested) return@post
            session.stopRequested = true
            // Wait for one valid final callback. A stalled camera is an explicit failure,
            // rather than quietly claiming an older, rate-limited frame is the complete tail.
            cameraHandler.postDelayed({
                if (isCurrent(session) && session.active && session.stopRequested && !session.finishing)
                    fail(session, "扫描镜头结束取帧超时，请重新开始")
            }, FINAL_FRAME_TIMEOUT_MILLIS)
        }
    }

    private fun finishOnCameraThread(session: Session, finalBytes: ByteArray) {
        if (!isCurrent(session) || session.terminal || !session.active || session.finishing) return
        check(session.stopRequested) { "A final callback requires a stop request" }
        session.finishing = true
        session.admittedFrames++
        session.frames.stopWithFinalFrame(finalBytes)
        session.captureEndedAt = SystemClock.uptimeMillis()
        releaseCamera(session)
        pumpFrames(session)
    }

    /** Called only by the camera handler; finalization cannot overtake the pending tail. */
    private fun pumpFrames(session: Session) {
        if (!isCurrent(session) || session.terminal || session.frames.isProcessing) return
        val bytes = session.frames.takeNext()
        if (bytes == null) {
            if (session.frames.readyToFinish) {
                session.frames.beginFinalization()
                finishOnWorker(session)
            }
            return
        }
        session.lastFrameAt = SystemClock.uptimeMillis()
        worker.execute {
            try {
                if (isCurrent(session)) processFrame(session, bytes)
            } catch (failure: RuntimeException) {
                processingFailure(session, failure)
            } finally {
                cameraHandler.post {
                    session.frames.complete(bytes)
                    returnBuffer(session, bytes)
                    pumpFrames(session)
                }
            }
        }
    }

    private fun processFrame(session: Session, bytes: ByteArray) {
        val (width, height, gray) = ScanBitmaps.scannerGray(bytes, session.rawWidth,
            session.rawHeight, session.imageDegrees)
        xusu616.vormor.scantranslate.ScanTestHooks.recordProcessedFrame(
            cacheDirectory, session, session.processedFrames, session.rawWidth, session.rawHeight,
            bytes, session.imageDegrees, width, height, gray)
        val assembler = session.stitcher ?: run {
            ScanVisionRuntime.initialize()
            SegmentedScanStitcher(width, height).also { session.stitcher = it }
        }
        val matchStarted = SystemClock.uptimeMillis()
        val progress = assembler.offer(gray)
        val matchMillis = SystemClock.uptimeMillis() - matchStarted
        session.acceptedFrames = progress.frames
        session.lastMatchMessage = progress.message
        session.processedFrames++; session.matchingMillis += matchMillis
        session.maximumMatchMillis = maxOf(session.maximumMatchMillis, matchMillis)
        val limit = if (session.admission.intervalMillis == 0L) "自动" else
            "上限 ${String.format(Locale.ROOT, "%.1f", 1000.0 / session.admission.intervalMillis)}fps"
        val label = "收到 ${session.receivedFrames} · 保留 ${progress.frames} 帧 · ${assembler.segmentCount} 段 · $limit · ${matchMillis}ms\n${progress.message}"
        post(session) {
            onProgress(label, progress.width, progress.frames)
            if (progress.accepted) onFrameRetained()
        }
        val now = SystemClock.uptimeMillis()
        val hasNewArea = progress.width >= session.lastPartialWidth + width / 3 ||
            assembler.segmentCount > session.lastPartialSegments
        if (session.liveText && progress.accepted && hasNewArea && now - session.lastPartialAt >= 3000) {
            assembler.snapshot()?.let { image ->
                session.lastPartialAt = now; session.lastPartialWidth = progress.width
                session.lastPartialSegments = image.segments
                post(session) { onPartial(image) }
            }
        }
    }

    private fun finishOnWorker(session: Session) {
        worker.execute {
            try {
                if (!isCurrent(session)) return@execute
                val assembler = session.stitcher
                val image = assembler?.finish()
                val extractCount = assembler?.extractCount ?: 0
                val reusedRejectedCount = assembler?.reusedRejectedCount ?: 0
                assembler?.close()
                session.stitcher = null
                if (image == null) {
                    cameraHandler.post { fail(session, "没有取得清晰画面，请贴纸后按住缓慢滑动") }
                    return@execute
                }
                val directory = File(cacheDirectory, "sliding")
                check(session.captureEndedAt >= session.openedAt) { "Scan finalization preceded capture end" }
                val elapsedMillis = session.captureEndedAt - session.openedAt
                val metadata = ScanCaptureMetadata(image.width, image.height, image.segments,
                    session.receivedFrames, session.processedFrames, session.acceptedFrames,
                    elapsedMillis, session.admission.intervalMillis, session.admittedFrames,
                    extractCount, reusedRejectedCount)
                val bitmap = ScanBitmaps.fromGray(image.width, image.height, image.pixels)
                try {
                    val saved = LatestScanCache(directory).write(metadata) {
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                    saved.failures.forEach { AppLog.w(TAG, it) { "Latest scan cache I/O failed" } }
                    if (!saved.imageSaved || !saved.metadataSaved) {
                        // Cache failure still delivers this valid in-memory scan for OCR.
                        post(session) { onProgress("缓存未完整保存，正在识别本次扫描", image.width, session.acceptedFrames) }
                    }
                } finally { bitmap.recycle() }
                AppLog.i(TAG) {
                    val retainedFps = if (elapsedMillis > 0) String.format(Locale.ROOT, "%.2f",
                        session.acceptedFrames * 1000.0 / elapsedMillis) else "unmeasured"
                    "Scan finished ${image.width}x${image.height}, segments=${image.segments}, elapsed=${elapsedMillis}ms, totalElapsed=${SystemClock.uptimeMillis() - session.openedAt}ms, captureInterval=${session.admission.intervalMillis}ms, retainedFps=$retainedFps, received=${session.receivedFrames}, admitted=${session.admittedFrames}, processed=${session.processedFrames}, accepted=${session.acceptedFrames}, extractCount=$extractCount, reusedRejectedCount=$reusedRejectedCount, matchTotal=${session.matchingMillis}ms, matchMax=${session.maximumMatchMillis}ms, lastMatch=${session.lastMatchMessage}"
                }
                cameraHandler.post {
                    if (isCurrent(session) && !session.terminal) {
                        session.terminal = true
                        post(session) { onComplete(image) }
                    }
                }
            } catch (failure: RuntimeException) {
                processingFailure(session, failure)
            }
        }
    }

    fun cancel() {
        if (destroyed.get()) return
        val cancellation = revision.incrementAndGet()
        cameraHandler.post {
            // A later start is a different owner; do not release its camera.
            if (cancellation != revision.get()) return@post
            current?.let { session ->
                session.terminal = true
                session.frames.stop(); session.frames.discardPending()
                releaseCamera(session)
                worker.execute { session.stitcher?.close(); session.stitcher = null }
            }
            current = null
        }
    }

    fun destroy() {
        if (!destroyed.compareAndSet(false, true)) return
        revision.incrementAndGet()
        cameraHandler.post {
            current?.let { session ->
                session.terminal = true
                session.frames.stop(); session.frames.discardPending()
                releaseCamera(session)
                worker.execute { session.stitcher?.close(); session.stitcher = null }
            }
            current = null
            // The sole frame producer is stopped before rejecting further worker tasks.
            worker.shutdown()
            cameraThread.quitSafely()
        }
    }

    private fun returnBuffer(session: Session, bytes: ByteArray) {
        if (!isCurrent(session) || !session.active) return
        val source = session.camera ?: return
        try { source.addCallbackBuffer(bytes) }
        catch (failure: RuntimeException) {
            AppLog.e(TAG, failure) { "Camera rejected its callback buffer" }
            fail(session, "扫描镜头无法继续返回图像，请重新开始")
        }
    }

    private fun processingFailure(session: Session, failure: RuntimeException) {
        // Internal errors are recorded and terminate this session, never replaced by
        // guessed pixels or an automatic retry that could corrupt the text strip.
        AppLog.e(TAG, failure) { "Scan frame processing failed" }
        val message = if (failure is ScanCapacityException)
            "本次扫描图像过大，请缩短扫描行后重试"
        else "扫描图像处理失败，请重新开始（${failure.javaClass.simpleName}）"
        cameraHandler.post { fail(session, message) }
    }

    private fun fail(session: Session, message: String) {
        if (destroyed.get() || session.id != revision.get() || session.terminal || !session.failed.compareAndSet(false, true)) return
        session.terminal = true
        session.frames.stop(); session.frames.discardPending()
        releaseCamera(session)
        worker.execute { session.stitcher?.close(); session.stitcher = null }
        // Failure invalidates ordinary frame/partial/complete callbacks immediately.
        // Its own callback uses session identity so it is still delivered once.
        main.post { if (!destroyed.get() && session.id == revision.get()) onFailure(message) }
    }

    private fun isCurrent(session: Session) = !destroyed.get() && !session.failed.get() && session.id == revision.get()
    private fun post(session: Session, action: () -> Unit) { main.post { if (isCurrent(session)) action() } }
    private fun releaseCamera(session: Session) {
        session.active = false
        val opened = session.camera ?: return
        session.camera = null
        try { opened.setPreviewCallbackWithBuffer(null); opened.stopPreview() }
        catch (failure: RuntimeException) { AppLog.w(TAG, failure) { "镜头已断开，继续释放" } }
        finally {
            try { opened.release() }
            catch (failure: RuntimeException) {
                // A dead camera server may reject native release too. The session
                // relinquished its handle above; failure delivery/teardown must finish.
                AppLog.w(TAG, failure) { "相机服务已断开，释放本地镜头引用" }
            }
        }
    }

    companion object {
        private const val TAG = "InlineScanner"
        private const val FINAL_FRAME_TIMEOUT_MILLIS = 3000L
    }
}
