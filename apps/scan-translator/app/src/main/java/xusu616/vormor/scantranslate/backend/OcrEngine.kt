package xusu616.vormor.scantranslate.backend

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import xusu616.vormor.scantranslate.config.ApiSettings
import xusu616.vormor.scantranslate.config.OcrMode
import xusu616.vormor.scantranslate.config.OcrSettings
import xusu616.vormor.scantranslate.config.ModelStorage
import xusu616.vormor.scantranslate.config.OcrLayout

/** Call on a worker thread. Each local recognition releases its native model memory. */
class OcrEngine(context: Context) {
    private val context = context.applicationContext
    private val modelDirectories = ModelDirectories(this.context)
    private val working = AtomicBoolean(false)
    private val nativeLock = Any()
    @Volatile private var cancellationRequested = false
    private var activeTess: TessBaseAPI? = null
    @Volatile private var activeAi: AiClient? = null
    @Volatile private var activeHttp: HttpTransport? = null

    fun recognize(bitmap: Bitmap, ocr: OcrSettings, api: ApiSettings,
                  modelStorage: ModelStorage = ModelStorage.APPS2SD,
                  layout: OcrLayout = OcrLayout.SCAN_LINE,
                  reuseAiConfig: Boolean = true,
                  segments: Int = 1): String {
        return recognizeResult(bitmap, ocr, api, modelStorage, layout, reuseAiConfig, segments, null).text
    }

    /** Returns a translation only when automatic translation can share the AI OCR request. */
    fun recognizeWithTranslation(bitmap: Bitmap, ocr: OcrSettings, api: ApiSettings,
                                 targetLanguage: String,
                                 autoTranslate: Boolean = true,
                                 combineAiOcrAndTranslation: Boolean = true,
                                 modelStorage: ModelStorage = ModelStorage.APPS2SD,
                                 layout: OcrLayout = OcrLayout.SCAN_LINE,
                                 reuseAiConfig: Boolean = true,
                                 segments: Int = 1): RecognitionResult {
        val translationTarget = if (OcrTranslationPolicy.shouldCombine(ocr, reuseAiConfig,
                autoTranslate, combineAiOcrAndTranslation)) {
            if (targetLanguage.isBlank()) throw BackendException("请先选择目标语言")
            targetLanguage.trim()
        } else null
        return recognizeResult(bitmap, ocr, api, modelStorage, layout, reuseAiConfig, segments, translationTarget)
    }

    private fun recognizeResult(bitmap: Bitmap, ocr: OcrSettings, api: ApiSettings,
                                modelStorage: ModelStorage, layout: OcrLayout,
                                reuseAiConfig: Boolean, segments: Int,
                                translationTarget: String?): RecognitionResult {
        check(!bitmap.isRecycled) { "The caller supplied a recycled OCR bitmap" }
        require(segments > 0) { "An OCR image must contain at least one segment" }
        synchronized(nativeLock) {
            check(working.compareAndSet(false, true)) { "OcrEngine cannot recognize concurrently" }
            cancellationRequested = false
        }
        try {
            checkCancelled()
            if (OcrAiFallbackPolicy.usesAi(ocr, reuseAiConfig)) {
                return recognizeAi(bitmap, api, layout, segments, translationTarget)
            }
            val text = when (ocr.mode) {
                OcrMode.LOCAL -> recognizeLocal(bitmap, modelStorage, layout, segments)
                OcrMode.VISION_AI -> error("AI OCR must be routed through its request guard")
                OcrMode.RAPID_HTTP -> recognizeRemote(bitmap, ocr)
            }
            checkCancelled()
            return RecognitionResult(prepareText(text, layout, segments))
        } catch (failure: BackendException) {
            throw failure
        } catch (_: IOException) {
            checkCancelled()
            throw BackendException("无法准备离线 OCR 模型，请检查所选模型位置的空间和读写权限")
        } finally {
            synchronized(nativeLock) { working.set(false) }
        }
    }

    private fun recognizeAi(bitmap: Bitmap, api: ApiSettings, layout: OcrLayout, segments: Int,
                            translationTarget: String?): RecognitionResult {
        val endpoint = OcrAiFallbackPolicy.validate(api)
        val fingerprint = OcrAiFallbackPolicy.fingerprint(api, endpoint)
        val attempt = beginAiOcrAttempt(context, fingerprint)
        // A paused request must stop before allocating/encoding the image payload.
        val image = jpeg(bitmap)
        checkCancelled()
        val client = AiClient(api)
        activeAi = client
        val result = try {
            checkCancelled()
            val recognized = if (translationTarget == null) {
                RecognitionResult(client.recognizeImage(image, segments))
            } else {
                client.recognizeImageWithTranslation(image, translationTarget, segments)
            }
            checkCancelled()
            recognized.copy(text = prepareText(recognized.text, layout, segments))
        } catch (failure: RequestCancelledException) {
            throw failure
        } catch (failure: BackendException) {
            // A cancellation racing with an HTTP failure is still a cancellation.
            checkCancelled()
            val state = completeAiOcrAttempt(context, attempt, AiOcrOutcome.FAILURE)
            if (state.paused) {
                throw BackendException("AI OCR 已连续失败 5 次，已暂停；请检查配置后在设置中重置。最近错误：${failure.message}")
            }
            throw failure
        } finally {
            activeAi = null
            client.close()
        }
        // A preferences I/O failure is not an unsuccessful HTTP/OCR operation.
        completeAiOcrAttempt(context, attempt, AiOcrOutcome.SUCCESS)
        return result
    }

    private fun prepareText(text: String, layout: OcrLayout, segments: Int): String {
        // Reject protocol placeholders before line formatting can hide any content.
        val source = OcrTextContent.requireReadable(text)
        return OcrTextContent.requireReadable(ScanLineText.format(source, layout, segments))
    }

    private fun recognizeLocal(bitmap: Bitmap, storage: ModelStorage, layout: OcrLayout, segments: Int): String {
        val modelRoot = modelDirectories.resolve(storage, ::checkCancelled)
        ensureModels(modelRoot)
        checkCancelled()
        val tess = TessBaseAPI()
        try {
            if (!tess.init(modelRoot.absolutePath, "chi_sim+eng", TessBaseAPI.OEM_LSTM_ONLY)) {
                throw BackendException("离线 OCR 模型初始化失败，请检查应用安装和存储空间")
            }
            checkCancelled()
            synchronized(nativeLock) { activeTess = tess }
            checkCancelled()
            // Independently retained scan strips are stacked as rows, not one line.
            // Select a mode for this image only; the user's saved layout stays unchanged.
            tess.setPageSegMode(if (layout == OcrLayout.SCAN_LINE && segments == 1)
                TessBaseAPI.PageSegMode.PSM_SINGLE_LINE else TessBaseAPI.PageSegMode.PSM_AUTO)
            tess.setImage(bitmap)
            val text = tess.getUTF8Text()
            checkCancelled()
            if (text.isNullOrBlank()) throw BackendException("未识别到文字，请调整距离或光线后再扫描")
            return text.trim()
        } finally {
            synchronized(nativeLock) {
                if (activeTess === tess) activeTess = null
                tess.recycle()
            }
        }
    }

    private fun ensureModels(modelRoot: File): File {
        val directory = File(modelRoot, "tessdata")
        if (Files.isSymbolicLink(modelRoot.toPath()) || Files.isSymbolicLink(directory.toPath())) {
            throw BackendException("模型目录含符号链接，已停止，请检查所选模型位置")
        }
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("Cannot create the private OCR model directory")
        }
        for (model in MODELS) {
            checkCancelled()
            val target = File(directory, model.name)
            val staged = File(directory, model.name + ".tmp")
            if (Files.isSymbolicLink(target.toPath()) || Files.isSymbolicLink(staged.toPath())) {
                throw BackendException("模型缓存含符号链接，已停止，请检查所选模型位置")
            }
            if (target.isFile && target.canRead() && target.length() == model.bytes && sha256(target) == model.sha256) continue
            // A interrupted copy or a model-version change invalidates only this app-owned cache.
            context.assets.open("tessdata/" + model.name).use { input ->
                staged.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        checkCancelled()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            if (staged.length() != model.bytes || sha256(staged) != model.sha256) {
                throw BackendException("应用内的离线 OCR 模型校验失败，请重新安装应用")
            }
            Files.move(staged.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }
        return directory
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                checkCancelled()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun jpeg(bitmap: Bitmap): ByteArray {
        val output = ByteArrayOutputStream()
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output)) {
            throw BackendException("无法编码 OCR 图片")
        }
        return output.toByteArray()
    }

    private fun recognizeRemote(bitmap: Bitmap, settings: OcrSettings): String {
        if (settings.endpoint.isBlank()) throw BackendException("请先在设置中填写自建 OCR 接口地址")
        val endpoint = EndpointRules.httpEndpoint(settings.endpoint, "OCR")
        val boundary = "ScanTranslate" + UUID.randomUUID().toString().replace("-", "")
        val body = ByteArrayOutputStream()
        body.write(("--$boundary\r\nContent-Disposition: form-data; name=\"image_file\"; " +
            "filename=\"scan.jpg\"\r\nContent-Type: image/jpeg\r\n\r\n").toByteArray(Charsets.UTF_8))
        body.write(jpeg(bitmap))
        body.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
        val transport = HttpTransport()
        activeHttp = transport
        try {
            checkCancelled()
            val response = transport.post(endpoint, settings.apiKey, body.toByteArray(),
                "multipart/form-data; boundary=$boundary")
            return ResponseParsers.ocrText(response)
        } finally {
            activeHttp = null
            transport.close()
        }
    }

    fun cancel() {
        val ai: AiClient?
        val http: HttpTransport?
        synchronized(nativeLock) {
            if (!working.get()) return
            cancellationRequested = true
            activeTess?.stop()
            ai = activeAi
            http = activeHttp
        }
        ai?.cancel()
        http?.cancel()
        modelDirectories.cancel()
    }

    private fun checkCancelled() {
        if (cancellationRequested || Thread.currentThread().isInterrupted) throw RequestCancelledException()
    }

    private data class Model(val name: String, val bytes: Long, val sha256: String)

    companion object {
        private const val AI_GUARD_PREFERENCES = "ocr_ai_guard"
        private val aiGuardLock = Any()

        /** Does not clear provider settings, API keys, models, or application data. */
        fun resetAiOcrFailures(context: Context) {
            synchronized(aiGuardLock) {
                val preferences = context.getSharedPreferences(AI_GUARD_PREFERENCES, Context.MODE_PRIVATE)
                saveAiGuard(preferences, readAiGuard(preferences).reset())
            }
        }

        fun aiOcrFailureCount(context: Context): Int = synchronized(aiGuardLock) {
            readAiGuard(context.getSharedPreferences(AI_GUARD_PREFERENCES, Context.MODE_PRIVATE)).failures
        }

        private fun beginAiOcrAttempt(context: Context, fingerprint: String): AiOcrAttempt = synchronized(aiGuardLock) {
            val preferences = context.getSharedPreferences(AI_GUARD_PREFERENCES, Context.MODE_PRIVATE)
            val previous = readAiGuard(preferences)
            val state = previous.withConfiguration(fingerprint)
            if (state != previous) saveAiGuard(preferences, state)
            if (state.paused) throw BackendException("AI OCR 已连续失败 5 次，已暂停；请检查配置后在设置中重置")
            AiOcrAttempt(state.fingerprint, state.epoch)
        }

        private fun completeAiOcrAttempt(context: Context, attempt: AiOcrAttempt, outcome: AiOcrOutcome): AiOcrGuardState = synchronized(aiGuardLock) {
            val preferences = context.getSharedPreferences(AI_GUARD_PREFERENCES, Context.MODE_PRIVATE)
            val previous = readAiGuard(preferences)
            val state = previous.record(attempt, outcome)
            if (state != previous) saveAiGuard(preferences, state)
            state
        }

        private fun readAiGuard(preferences: SharedPreferences) = AiOcrGuardState(
            preferences.getString("fingerprint", "")!!,
            preferences.getInt("failures", 0),
            preferences.getLong("epoch", 0)
        )

        private fun saveAiGuard(preferences: SharedPreferences, state: AiOcrGuardState) {
            if (!preferences.edit().putString("fingerprint", state.fingerprint)
                    .putInt("failures", state.failures).putLong("epoch", state.epoch).commit()) {
                throw BackendException("无法保存 AI OCR 暂停状态，请检查设备存储空间后重试")
            }
        }

        private val MODELS = listOf(
            Model("chi_sim.traineddata", 2469156,
                "a5fcb6f0db1e1d6d8522f39db4e848f05984669172e584e8d76b6b3141e1f730"),
            Model("eng.traineddata", 4113088,
                "7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2")
        )
    }
}

