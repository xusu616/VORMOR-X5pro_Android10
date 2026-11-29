package xusu616.vormor.scantranslate.config

import android.content.Context
import java.io.IOException
import xusu616.vormor.scantranslate.backend.SpeechKeyPolicy

class TtsSettingsWriteException : IOException("无法保存发音设置，请检查存储空间")

class TtsSettingsStore @JvmOverloads constructor(context: Context,
    namespace: String = "tts_settings",
    keyAlias: String = "xusu616.vormor.scantranslate.tts-secrets.v1"
) {
    private val preferences = context.getSharedPreferences(namespace, Context.MODE_PRIVATE)
    private val secrets = SettingsStore(
        context,
        namespace = namespace,
        keyAlias = keyAlias
    )
    private val translationSettings = SettingsStore(context)

    fun load(includeSecrets: Boolean = true): TtsPreferences {
        val settings = TtsPreferences(
            kind = TtsKind.valueOf(preferences.getString("kind", TtsKind.SYSTEM.name)!!),
            baseUrl = preferences.getString("base_url", "")!!,
            apiKey = if (includeSecrets) readKey() else "",
            model = preferences.getString("model", "")!!,
            voice = preferences.getString("voice", "")!!,
            enginePackage = preferences.getString("engine_package", "")!!,
            localModelTreeUri = preferences.getString("local_model_tree_uri", "")!!
        )
        val reuse = if (preferences.contains("reuse_translation_api_key")) {
            preferences.getBoolean("reuse_translation_api_key", false)
        } else {
            SpeechKeyPolicy.reuseByDefault(settings, translationSettings.loadApi(includeSecrets = false), hasExistingConfiguration())
        }
        return settings.copy(reuseTranslationApiKey = reuse)
    }

    fun hasApiKeyReusePreference(): Boolean = preferences.contains("reuse_translation_api_key")

    /** Presence is sufficient for migration; upgrading must not decrypt or replace old credentials. */
    fun hasExistingConfiguration(): Boolean = listOf("kind", "base_url", KEY_NAME, "model", "voice",
        "engine_package", "local_model_tree_uri").any(preferences::contains)

    fun save(settings: TtsPreferences, writeSecrets: Boolean = true) {
        // Prepare ciphertext first and commit the complete tuple once.
        val encryptedKey = if (writeSecrets) secrets.encryptForStorage(KEY_NAME, settings.apiKey) else null
        val editor = preferences.edit()
            .putString("kind", settings.kind.name)
            .putString("base_url", settings.baseUrl)
            .putString("model", settings.model)
            .putString("voice", settings.voice)
            .putString("engine_package", settings.enginePackage)
            .putString("local_model_tree_uri", settings.localModelTreeUri)
            .putBoolean("reuse_translation_api_key", settings.reuseTranslationApiKey)
        if (writeSecrets) editor.putString(KEY_NAME, encryptedKey)
        if (!editor.commit()) throw TtsSettingsWriteException()
    }

    private fun readKey(): String = if (preferences.contains(KEY_NAME)) {
        secrets.decryptFromStorage(KEY_NAME, preferences.getString(KEY_NAME, "")!!)
    } else {
        ""
    }

    companion object { private const val KEY_NAME = "api_key_encrypted" }
}
