package xusu616.vormor.scantranslate.backend

import java.net.URI
import java.util.UUID
import xusu616.vormor.scantranslate.config.TtsKind
import xusu616.vormor.scantranslate.config.TtsPreferences

internal data class SpeechRequest(
    val url: String,
    val headers: Map<String, String>,
    val body: Map<String, Any>,
    val wav: Boolean = false,
    val seedStream: Boolean = false
)

/** Provider protocols stay separate from the translation API and its credentials. */
internal object SpeechProtocol {
    fun request(settings: TtsPreferences, text: String): SpeechRequest {
        if (text.isBlank()) throw BackendException("没有可朗读的文字")
        if (settings.apiKey.any { it == '\r' || it == '\n' }) {
            throw BackendException("语音密钥含换行，请重新填写")
        }
        return when (settings.kind) {
            TtsKind.OPENAI_COMPAT -> {
                if (text.length > 4096) throw BackendException("语音接口每次最多接收 4096 个字符，请缩短文字")
                val url = endpoint(settings.baseUrl.ifBlank { "https://api.openai.com/v1" }, "openai")
                if (URI(url).host == "api.openai.com") requireKey(settings.apiKey)
                SpeechRequest(
                    url,
                    bearer(settings.apiKey),
                    mapOf("model" to settings.model.ifBlank { "gpt-4o-mini-tts" }, "input" to text,
                        "voice" to settings.voice.ifBlank { "alloy" }, "response_format" to "mp3")
                )
            }
            TtsKind.DEEPSEEK_NATIVE -> {
                requireKey(settings.apiKey)
                val billed = text.codePoints().map { if (Character.UnicodeScript.of(it) == Character.UnicodeScript.HAN) 2 else 1 }.sum()
                if (billed > 10_000) {
                    throw BackendException("DeepSeek 语音文字超过接口上限，请缩短文字")
                }
                val voice = settings.voice.ifBlank { "stella" }
                if (voice != "stella" && voice != "tide") throw BackendException("DeepSeek 音色请填写 stella 或 tide")
                SpeechRequest(
                    endpoint(settings.baseUrl.ifBlank { "https://api.deepseek.com" }, "deepseek"),
                    bearer(settings.apiKey),
                    mapOf("text" to text, "voice_id" to voice, "format" to "wav"), wav = true
                )
            }
            TtsKind.SEED_TTS -> {
                requireKey(settings.apiKey)
                if (settings.voice.isBlank()) throw BackendException("请填写火山语音控制台的音色 ID")
                val resource = settings.model.ifBlank { "seed-tts-2.0" }
                if (resource != "seed-tts-2.0" && resource != "seed-icl-2.0") {
                    throw BackendException("火山资源 ID 请填写 seed-tts-2.0 或 seed-icl-2.0")
                }
                SpeechRequest(
                    endpoint(settings.baseUrl.ifBlank { "https://openspeech.bytedance.com" }, "seed"),
                    mapOf("X-Api-Key" to settings.apiKey, "X-Api-Resource-Id" to resource,
                        "X-Api-Request-Id" to UUID.randomUUID().toString()),
                    mapOf("req_params" to mapOf("text" to text, "speaker" to settings.voice,
                        "audio_params" to mapOf("format" to "mp3", "sample_rate" to 24000))),
                    seedStream = true
                )
            }
            else -> error("This speech backend does not use HTTP")
        }
    }

    private fun requireKey(key: String) {
        if (key.isBlank()) throw BackendException("请先填写独立的语音 API 密钥")
    }

    private fun bearer(key: String): Map<String, String> =
        if (key.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer $key")

    internal fun endpoint(base: String, protocol: String): String {
        val uri = try { URI(base.trim().trimEnd('/')) } catch (_: java.net.URISyntaxException) {
            throw BackendException("语音接口地址格式不正确")
        }
        if (uri.scheme !in listOf("https", "http") || uri.host.isNullOrEmpty() ||
            uri.userInfo != null || uri.query != null || uri.fragment != null) {
            throw BackendException("语音地址须为 HTTP/HTTPS 地址，密钥请填在密钥栏")
        }
        val path = uri.path.orEmpty().trimEnd('/')
        val suffix = when (protocol) {
            "openai" -> when {
                path.endsWith("/audio/speech") -> ""
                path.isEmpty() -> "/v1/audio/speech"
                else -> "/audio/speech"
            }
            "deepseek" -> when (path) {
                "", "/" -> "/v1/tools/tts"
                "/v1" -> "/tools/tts"
                "/v1/tools/tts" -> ""
                else -> throw BackendException("DeepSeek 语音地址应为 https://api.deepseek.com/v1/tools/tts")
            }
            "seed" -> when (path) {
                "", "/" -> "/api/v3/tts/unidirectional"
                "/api/v3" -> "/tts/unidirectional"
                "/api/v3/tts/unidirectional" -> ""
                else -> throw BackendException("火山语音地址应使用 /api/v3/tts/unidirectional 接口")
            }
            else -> error("Unknown speech protocol")
        }
        return uri.toString() + suffix
    }
}

/** A successful final packet is mandatory; truncated streams must not be played. */
internal class SeedSpeechProgress {
    var finished: Boolean = false
        private set

    fun accept(code: Int) {
        if (finished) throw BackendException("火山语音结束后仍返回数据，响应格式不正确")
        when (code) {
            0 -> Unit
            20_000_000 -> finished = true
            else -> throw BackendException("火山语音合成失败（状态码 $code）")
        }
    }

    fun requireFinished() {
        if (!finished) throw BackendException("火山语音响应中断，没有收到合成结束标记")
    }
}
