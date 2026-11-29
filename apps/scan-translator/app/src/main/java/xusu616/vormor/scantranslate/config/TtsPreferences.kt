package xusu616.vormor.scantranslate.config

enum class TtsKind { SYSTEM, OPENAI_COMPAT, DEEPSEEK_NATIVE, SEED_TTS, LOCAL_MODEL }

data class TtsPreferences(
    val kind: TtsKind = TtsKind.SYSTEM,
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
    val voice: String = "",
    val enginePackage: String = "",
    val localModelTreeUri: String = "",
    val reuseTranslationApiKey: Boolean = false
)
