package xusu616.vormor.scantranslate.config

/** The official provider preset; credentials are always supplied by the user. */
internal object DeepSeekDefaults {
    const val BASE_URL = "https://api.deepseek.com"
    const val MODEL = "deepseek-flash"

    fun shouldInitialize(
        initialized: Boolean,
        baseUrl: String,
        model: String,
        visionModel: String,
        hasApiKey: Boolean
    ): Boolean = !initialized && baseUrl.isBlank() && model.isBlank() &&
        visionModel.isBlank() && !hasApiKey
}
