package xusu616.vormor.scantranslate.backend

import java.net.URL
import java.security.MessageDigest
import xusu616.vormor.scantranslate.config.ApiSettings
import xusu616.vormor.scantranslate.config.OcrMode
import xusu616.vormor.scantranslate.config.OcrSettings

/** Remote OCR may explicitly reuse the main AI provider; offline mode never changes. */
internal object OcrAiFallbackPolicy {
    fun usesAi(ocr: OcrSettings, reuseAiConfig: Boolean): Boolean = when (ocr.mode) {
        OcrMode.LOCAL -> false
        OcrMode.VISION_AI -> true
        OcrMode.RAPID_HTTP -> reuseAiConfig && (ocr.endpoint.isBlank() || ocr.apiKey.isBlank())
    }

    /** Validate before opening an attempt, so incomplete settings do not consume failures. */
    fun validate(api: ApiSettings): URL {
        val endpoint = EndpointRules.chatEndpoint(api.baseUrl)
        if (api.visionModel.ifBlank { api.model }.trim().isEmpty()) {
            throw BackendException("请先在设置中填写 AI 视觉模型名称")
        }
        val token = EndpointRules.bearerToken(api.apiKey)
        if (AiRequestPolicy.isOfficialDeepSeek(endpoint) && token.isEmpty()) {
            throw BackendException("请先在设置中填写 DeepSeek API 密钥")
        }
        return endpoint
    }

    /** Only the digest is persisted. Length prefixes avoid delimiter collisions. */
    fun fingerprint(api: ApiSettings, endpoint: URL): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val parts = listOf(endpoint.toExternalForm(), api.model.trim(), api.visionModel.trim(), api.apiKey.trim())
        for (part in parts) {
            val bytes = part.toByteArray(Charsets.UTF_8)
            digest.update(bytes.size.toString().toByteArray(Charsets.UTF_8))
            digest.update(':'.code.toByte())
            digest.update(bytes)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

internal data class AiOcrAttempt(val fingerprint: String, val epoch: Long)
internal enum class AiOcrOutcome { SUCCESS, FAILURE, CANCELLED }

/** Pure state transitions shared by the persistent guard and its JVM tests. */
internal data class AiOcrGuardState(
    val fingerprint: String = "",
    val failures: Int = 0,
    val epoch: Long = 0
) {
    val paused: Boolean get() = failures >= FAILURE_LIMIT

    fun withConfiguration(value: String): AiOcrGuardState =
        if (value == fingerprint) this else AiOcrGuardState(value, 0, epoch + 1)

    fun reset(): AiOcrGuardState = copy(failures = 0, epoch = epoch + 1)

    fun record(attempt: AiOcrAttempt, outcome: AiOcrOutcome): AiOcrGuardState {
        if (attempt.fingerprint != fingerprint || attempt.epoch != epoch || outcome == AiOcrOutcome.CANCELLED) return this
        return when (outcome) {
            AiOcrOutcome.SUCCESS -> copy(failures = 0)
            AiOcrOutcome.FAILURE -> copy(failures = minOf(FAILURE_LIMIT, failures + 1))
            AiOcrOutcome.CANCELLED -> this
        }
    }

    companion object { const val FAILURE_LIMIT = 5 }
}
