package xusu616.vormor.scantranslate.config

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecretStorageException(message: String, cause: Throwable) : Exception(message, cause)

class SettingsStore(
    context: Context,
    private val namespace: String = "translator_settings",
    private val keyAlias: String = KEY_ALIAS
) {
    private val preferences = context.getSharedPreferences(namespace, Context.MODE_PRIVATE)

    fun load(includeSecrets: Boolean = true): AppSettings {
        val api = loadApi(includeSecrets)
        val remember = preferences.getBoolean("remember_secrets", true)
        return AppSettings(
            api = api,
            ocr = OcrSettings(
                OcrMode.valueOf(preferences.getString("ocr_mode", OcrMode.LOCAL.name)!!),
                preferences.getString("ocr_url", "")!!,
                if (includeSecrets) readSecret("ocr_key", remember) else ""
            ),
            targetLanguage = preferences.getString("language", "中文")!!,
            standbyEnabled = preferences.getBoolean("standby", false),
            scanKeyCodes = preferences.getStringSet("key_codes", emptySet())!!.map(String::toInt).toSet(),
            scanScanCodes = preferences.getStringSet("scan_codes", setOf("231"))!!.map(String::toInt).toSet(),
            cameraId = preferences.getInt("camera_id", 1),
            autoTranslate = preferences.getBoolean("auto_translate", true),
            rememberSecrets = remember,
            listenerMode = ListenerMode.valueOf(preferences.getString("listener_mode", ListenerMode.ROOT.name)!!),
            modelStorage = ModelStorage.valueOf(preferences.getString("model_storage", ModelStorage.APPS2SD.name)!!),
            reverseLandscape = preferences.getBoolean("reverse_landscape", true),
            ocrLayout = OcrLayout.valueOf(preferences.getString("ocr_layout", OcrLayout.SCAN_LINE.name)!!),
            liveScanText = preferences.getBoolean("live_scan_text", true),
            scanPane = ScanPane.valueOf(preferences.getString("scan_pane", ScanPane.SOURCE.name)!!),
            scanPreviewPercent = preferences.getInt("scan_preview_percent", 55),
            scanSourceEndPercent = preferences.getInt("scan_source_end_percent", 78),
            cropScanPreview = preferences.getBoolean("crop_scan_preview", true),
            ocrUseAiFallback = preferences.getBoolean("ocr_use_ai_fallback", true),
            combineAiOcrAndTranslation = preferences.getBoolean("combine_ai_ocr_translation", true),
            scanCaptureRate = ScanCaptureRate.valueOf(preferences.getString("scan_capture_rate", ScanCaptureRate.AUTO.name)!!),
            showCaptureIndicator = preferences.getBoolean("show_capture_indicator", true)
        )
    }

    /** Speech reuses only the translation credential; unrelated OCR secrets are not decrypted. */
    fun loadApi(includeSecrets: Boolean = true): ApiSettings {
        initializeProviderDefaults()
        return ApiSettings(
            preferences.getString("ai_url", "")!!,
            if (includeSecrets) readSecret("ai_key", preferences.getBoolean("remember_secrets", true)) else "",
            preferences.getString("ai_model", "")!!,
            preferences.getString("vision_model", "")!!
        )
    }

    private fun initializeProviderDefaults() {
        if (preferences.getBoolean("ai_defaults_initialized", false)) return
        // Inspect presence only: loading camera metadata must never require decrypting a key.
        val hasApiKey = !preferences.getString("ai_key", "").isNullOrEmpty() ||
            !sessionSecrets[namespace]?.first.isNullOrEmpty()
        val initialize = DeepSeekDefaults.shouldInitialize(
            initialized = false,
            baseUrl = preferences.getString("ai_url", "")!!,
            model = preferences.getString("ai_model", "")!!,
            visionModel = preferences.getString("vision_model", "")!!,
            hasApiKey = hasApiKey
        )
        val editor = preferences.edit().putBoolean("ai_defaults_initialized", true)
        if (initialize) {
            editor.putString("ai_url", DeepSeekDefaults.BASE_URL)
                .putString("ai_model", DeepSeekDefaults.MODEL)
                .putString("vision_model", DeepSeekDefaults.MODEL)
                .putInt("configuration_version", configurationVersion() + 1)
        }
        check(editor.commit()) { "无法保存默认接口配置，请检查存储空间" }
    }

    fun save(settings: AppSettings, writeSecrets: Boolean = true) {
        val aiEncrypted = if (writeSecrets && settings.rememberSecrets) encrypt("ai_key", settings.api.apiKey) else ""
        val ocrEncrypted = if (writeSecrets && settings.rememberSecrets) encrypt("ocr_key", settings.ocr.apiKey) else ""
        val editor = preferences.edit()
            .putString("ai_url", settings.api.baseUrl).putString("ai_model", settings.api.model)
            .putString("vision_model", settings.api.visionModel).putString("ocr_mode", settings.ocr.mode.name)
            .putString("ocr_url", settings.ocr.endpoint).putString("language", settings.targetLanguage)
            .putBoolean("standby", settings.standbyEnabled).putBoolean("auto_translate", settings.autoTranslate)
            .putInt("camera_id", settings.cameraId)
            .putStringSet("key_codes", settings.scanKeyCodes.map(Int::toString).toSet())
            .putStringSet("scan_codes", settings.scanScanCodes.map(Int::toString).toSet())
            .putString("listener_mode", settings.listenerMode.name)
            .putString("model_storage", settings.modelStorage.name).putBoolean("reverse_landscape", settings.reverseLandscape)
            .putString("ocr_layout", settings.ocrLayout.name)
            .putBoolean("live_scan_text", settings.liveScanText)
            .putString("scan_pane", settings.scanPane.name)
            .putInt("scan_preview_percent", settings.scanPreviewPercent)
            .putInt("scan_source_end_percent", settings.scanSourceEndPercent)
            .putBoolean("crop_scan_preview", settings.cropScanPreview)
            .putBoolean("ocr_use_ai_fallback", settings.ocrUseAiFallback)
            .putBoolean("combine_ai_ocr_translation", settings.combineAiOcrAndTranslation)
            .putString("scan_capture_rate", settings.scanCaptureRate.name)
            .putBoolean("show_capture_indicator", settings.showCaptureIndicator)
            .putInt("configuration_version", configurationVersion() + 1)
        if (writeSecrets) editor.putBoolean("remember_secrets", settings.rememberSecrets)
            .putString("ai_key", aiEncrypted).putString("ocr_key", ocrEncrypted)
        check(editor.commit()) { "无法保存设置，请检查存储空间" }
        if (writeSecrets) {
            if (settings.rememberSecrets) sessionSecrets.remove(namespace)
            else sessionSecrets[namespace] = settings.api.apiKey to settings.ocr.apiKey
        }
    }

    fun setStandby(enabled: Boolean) {
        check(preferences.edit().putBoolean("standby", enabled).commit()) { "无法保存后台设置" }
    }

    fun isStandbyEnabled(): Boolean = preferences.getBoolean("standby", false)

    fun setLanguage(language: String) { check(preferences.edit().putString("language", language).putInt("configuration_version", configurationVersion() + 1).commit()) }
    fun configurationVersion(): Int = preferences.getInt("configuration_version", 0)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(keyAlias, null)
        if (existing != null) return existing as SecretKey
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }

    private fun encrypt(name: String, value: String): String {
        if (value.isEmpty()) return ""
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD(name.toByteArray(Charsets.UTF_8))
            return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
                Base64.encodeToString(cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        } catch (failure: GeneralSecurityException) {
            throw SecretStorageException("设备密钥服务无法保存密钥，可取消“保存密钥”仅在本次运行使用", failure)
        } catch (failure: java.security.ProviderException) {
            throw SecretStorageException("设备密钥服务不可用，可取消“保存密钥”仅在本次运行使用", failure)
        } catch (failure: java.io.IOException) {
            throw SecretStorageException("设备密钥服务无法访问，请稍后重试或仅在本次运行使用", failure)
        }
    }

    internal fun encryptForStorage(name: String, value: String): String = encrypt(name, value)

    internal fun decryptFromStorage(name: String, value: String): String {
        if (value.isEmpty()) return ""
        try {
            val pieces = value.split(':')
            if (pieces.size != 2) throw GeneralSecurityException("密钥存储格式损坏")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(pieces[0], Base64.NO_WRAP)))
            cipher.updateAAD(name.toByteArray(Charsets.UTF_8))
            return String(cipher.doFinal(Base64.decode(pieces[1], Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (failure: GeneralSecurityException) {
            throw SecretStorageException("保存的密钥无法读取，请在设置中重新输入", failure)
        } catch (failure: java.security.ProviderException) {
            throw SecretStorageException("设备密钥服务无法读取密钥，请在设置中重新输入", failure)
        } catch (failure: IllegalArgumentException) {
            throw SecretStorageException("保存的密钥格式损坏，请在设置中重新输入", failure)
        } catch (failure: java.io.IOException) {
            throw SecretStorageException("设备密钥服务无法访问，请检查设备状态", failure)
        }
    }

    private fun readSecret(name: String, remember: Boolean): String {
        if (!remember) {
            val session = sessionSecrets[namespace] ?: return ""
            return if (name == "ai_key") session.first else session.second
        }
        return decryptFromStorage(name, preferences.getString(name, "")!!)
    }

    companion object {
        private const val KEY_ALIAS = "xusu616.vormor.scantranslate.api-secrets.v1"
        private val sessionSecrets = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()
    }
}
