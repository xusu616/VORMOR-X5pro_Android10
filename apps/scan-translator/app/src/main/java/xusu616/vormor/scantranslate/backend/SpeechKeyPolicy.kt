package xusu616.vormor.scantranslate.backend

import java.net.URL
import xusu616.vormor.scantranslate.config.ApiSettings
import xusu616.vormor.scantranslate.config.TtsKind
import xusu616.vormor.scantranslate.config.TtsPreferences

/** Credential sharing is explicit and restricted to the translation service's own origin. */
internal object SpeechKeyPolicy {
    fun supportsTranslationKeyReuse(kind: TtsKind): Boolean =
        kind == TtsKind.OPENAI_COMPAT || kind == TtsKind.DEEPSEEK_NATIVE

    fun reuseByDefault(settings: TtsPreferences, translation: ApiSettings, hasExistingConfiguration: Boolean = false): Boolean {
        if (hasExistingConfiguration) return false
        if (settings.kind != TtsKind.DEEPSEEK_NATIVE || !canReuse(settings, translation)) return false
        val endpoint = EndpointRules.chatEndpoint(translation.baseUrl)
        return endpoint.protocol == "https" && endpoint.host.equals("api.deepseek.com", true) &&
            effectivePort(endpoint) == 443
    }

    fun canReuse(settings: TtsPreferences, translation: ApiSettings): Boolean {
        if (!supportsTranslationKeyReuse(settings.kind)) return false
        return try {
            requireMatchingService(settings, translation)
            true
        } catch (_: BackendException) {
            // Public settings may be incomplete while the user edits them; no key is read here.
            false
        }
    }

    fun resolve(settings: TtsPreferences, translation: ApiSettings): TtsPreferences {
        if (!settings.reuseTranslationApiKey) return settings
        requireMatchingService(settings, translation)
        if (translation.apiKey.isBlank()) {
            throw BackendException("尚未填写翻译 API 密钥；请在翻译/API OCR 设置中填写，或取消复用并填写独立语音密钥")
        }
        return settings.copy(apiKey = EndpointRules.bearerToken(translation.apiKey))
    }

    private fun requireMatchingService(settings: TtsPreferences, translation: ApiSettings) {
        if (settings.kind == TtsKind.SEED_TTS) {
            throw BackendException("Seed TTS 使用独立语音凭据，不能复用翻译 API 密钥")
        }
        val translated = EndpointRules.chatEndpoint(translation.baseUrl)
        val speech = speechEndpoint(settings)
        if (!translated.protocol.equals(speech.protocol, true) || !translated.host.equals(speech.host, true) ||
            effectivePort(translated) != effectivePort(speech)) {
            throw BackendException("翻译与语音接口不是同一服务，不能复用密钥；请取消复用并填写独立语音密钥")
        }
    }

    private fun speechEndpoint(settings: TtsPreferences): URL {
        val (base, protocol) = when (settings.kind) {
            TtsKind.OPENAI_COMPAT -> settings.baseUrl.ifBlank { "https://api.openai.com/v1" } to "openai"
            TtsKind.DEEPSEEK_NATIVE -> settings.baseUrl.ifBlank { "https://api.deepseek.com" } to "deepseek"
            else -> throw BackendException("系统 TTS 和本地模型不使用 API 密钥")
        }
        return EndpointRules.httpEndpoint(SpeechProtocol.endpoint(base, protocol), "语音 API")
    }

    private fun effectivePort(endpoint: URL): Int = if (endpoint.port == -1) endpoint.defaultPort else endpoint.port
}
