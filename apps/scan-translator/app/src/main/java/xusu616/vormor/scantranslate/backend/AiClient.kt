package xusu616.vormor.scantranslate.backend

import xusu616.vormor.scantranslate.AppLog
import java.io.Closeable
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import xusu616.vormor.scantranslate.config.ApiSettings

/** OpenAI-compatible Chat Completions client. No keys or request bodies are logged. */
class AiClient(private val config: ApiSettings) : Closeable {
    private val transport = HttpTransport()
    private val translationCancellation = TranslationCancellation()

    fun translate(text: String, targetLanguage: String): String {
        if (text.isBlank()) throw BackendException("请先输入或扫描需要翻译的文字")
        if (targetLanguage.isBlank()) throw BackendException("请先选择目标语言")
        val source = text.trim()
        val direction = TranslationDirection.resolve(source, targetLanguage)
        if (direction.preservesSource) {
            translationCancellation.check()
            return source
        }
        val model = configuredModel(config.model)
        val endpoint = EndpointRules.chatEndpoint(config.baseUrl)
        val token = EndpointRules.bearerToken(config.apiKey)
        val key = TranslationMemo.requestKey(source, direction.memoIdentity, endpoint.toExternalForm(), model, token)
        return translations.getOrCompute(key, translationCancellation) {
            val messages = JSONArray()
                .put(JSONObject().put("role", "system").put("content", direction.systemPrompt))
                .put(JSONObject().put("role", "user").put("content", source))
            OcrTextContent.requireTranslation(complete(model, messages))
        }
    }

    fun recognizeImage(jpeg: ByteArray, segments: Int = 1): String {
        val text = recognizeImageResponse(jpeg, OcrImagePrompt.build(segments), "ocr")
        return ResponseParsers.aiOcrText(text)
    }

    fun recognizeImageWithTranslation(jpeg: ByteArray, targetLanguage: String,
                                      segments: Int = 1): RecognitionResult {
        if (targetLanguage.isBlank()) throw BackendException("请先选择目标语言")
        val text = recognizeImageResponse(jpeg,
            OcrImagePrompt.buildWithTranslation(segments, targetLanguage), "ocr_translate")
        return ResponseParsers.aiOcrTranslation(text)
    }

    private fun recognizeImageResponse(jpeg: ByteArray, prompt: String, stage: String): String {
        if (jpeg.isEmpty()) throw BackendException("OCR 图片为空")
        // An empty optional vision model deliberately means: use the configured main model.
        val model = configuredModel(config.visionModel.ifBlank { config.model })
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(JSONObject().put("type", "image_url").put("image_url",
                JSONObject().put("url", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg))))
        val messages = JSONArray().put(JSONObject().put("role", "user").put("content", content))
        return complete(model, messages, stage)
    }

    private fun configuredModel(value: String): String {
        val model = value.trim()
        if (model.isEmpty()) throw BackendException("请先在设置中填写 AI 模型名称")
        return model
    }

    private fun complete(model: String, messages: JSONArray, stage: String = "translate"): String {
        val endpoint = EndpointRules.chatEndpoint(config.baseUrl)
        val request = JSONObject().put("model", model).put("messages", messages)
        if (AiRequestPolicy.isOfficialDeepSeek(endpoint)) {
            if (config.apiKey.isBlank()) throw BackendException("请先在设置中填写 DeepSeek API 密钥")
            request.put("thinking", JSONObject().put("type", "disabled"))
        }
        val requestId = requestIds.incrementAndGet()
        val started = SystemClock.elapsedRealtime()
        // Record actual network calls only; never log keys, URLs, images or text.
        AppLog.i("ScanTiming") { "AI request start id=$requestId stage=$stage" }
        var completed = false
        try {
            val response = transport.post(endpoint, config.apiKey,
                request.toString().toByteArray(Charsets.UTF_8), "application/json; charset=utf-8")
            val text = ResponseParsers.chatText(response)
            completed = true
            return text
        } finally {
            AppLog.i("ScanTiming") { "AI request end id=$requestId stage=$stage elapsed=${SystemClock.elapsedRealtime() - started}ms completed=$completed" }
        }
    }

    fun cancel() { translationCancellation.cancel(); transport.cancel() }
    override fun close() = cancel()

    companion object {
        private val translations = TranslationMemo(16)
        private val requestIds = AtomicInteger()
    }
}
