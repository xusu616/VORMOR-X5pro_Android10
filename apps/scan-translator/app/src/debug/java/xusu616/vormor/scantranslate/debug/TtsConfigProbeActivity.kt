package xusu616.vormor.scantranslate.debug

import android.app.Activity
import android.os.Bundle
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import xusu616.vormor.scantranslate.backend.SpeechKeyPolicy
import xusu616.vormor.scantranslate.config.ApiSettings
import xusu616.vormor.scantranslate.config.SettingsStore
import xusu616.vormor.scantranslate.config.SecretStorageException
import xusu616.vormor.scantranslate.config.TtsKind
import xusu616.vormor.scantranslate.config.TtsPreferences
import xusu616.vormor.scantranslate.config.TtsSettingsStore

/** Synthetic credentials only, and only in the separate validation application's UID. */
class TtsConfigProbeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        check(packageName == "xusu616.vormor.scantranslate.validation")
        val executor = Executors.newSingleThreadExecutor()
        executor.execute {
            val report = JSONObject()
            try {
                val translation = SettingsStore(this)
                val settings = translation.load(false)
                translation.save(settings.copy(api = ApiSettings(apiKey = "synthetic-translation-one")))
                val speech = TtsSettingsStore(this, "tts_config_probe", "tts-config-probe.v1")
                val old = TtsPreferences(kind = TtsKind.DEEPSEEK_NATIVE, apiKey = "synthetic-independent")
                speech.save(old)
                val prefs = getSharedPreferences("tts_config_probe", MODE_PRIVATE)
                check(prefs.edit().remove("reuse_translation_api_key").commit())
                check(!speech.load(false).reuseTranslationApiKey)
                report.put("legacyIndependentSourcePreserved", true)
                val ciphertext = prefs.getString("api_key_encrypted", null)
                speech.save(speech.load(false).copy(reuseTranslationApiKey = true), writeSecrets = false)
                check(ciphertext == prefs.getString("api_key_encrypted", null))
                check(speech.load().apiKey == "synthetic-independent")
                check(SpeechKeyPolicy.resolve(speech.load(false), translation.loadApi()).apiKey == "synthetic-translation-one")
                translation.save(translation.load(false).copy(api = ApiSettings(apiKey = "synthetic-translation-two")))
                check(SpeechKeyPolicy.resolve(speech.load(false), translation.loadApi()).apiKey == "synthetic-translation-two")
                report.put("sharedKeyFollowsCurrentTranslation", true)
                speech.save(speech.load(false).copy(reuseTranslationApiKey = false), writeSecrets = false)
                check(ciphertext == prefs.getString("api_key_encrypted", null))
                check(speech.load().apiKey == "synthetic-independent")
                report.put("independentCiphertextRetainedAcrossToggle", true)
                val translationPrefs = getSharedPreferences("translator_settings", MODE_PRIVATE)
                check(translationPrefs.edit().putString("ocr_key", "synthetic-invalid-ciphertext").commit())
                check(translation.loadApi().apiKey == "synthetic-translation-two")
                var unrelatedSecretRejected = false
                try { translation.load() } catch (_: SecretStorageException) { unrelatedSecretRejected = true }
                check(unrelatedSecretRejected)
                report.put("translationReadDoesNotDecryptOcrKey", true)
                report.put("passed", true)
            } catch (failure: Exception) {
                report.put("passed", false).put("failureType", failure.javaClass.simpleName)
            } finally {
                File(filesDir, "tts-config-probe.json").writeText(report.toString(2))
                executor.shutdown()
                runOnUiThread { finish() }
            }
        }
    }
}
