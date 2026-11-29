package xusu616.vormor.scantranslate.backend

/** Only one managed identifier is supported; callers cannot supply a filesystem path. */
internal object LocalSpeechModelReference {
    const val DEFAULT_URI = "app-model://default-vits"

    fun isManagedDefault(value: String): Boolean {
        if (!value.startsWith("app-model:", ignoreCase = true)) return false
        if (value != DEFAULT_URI) throw BackendException("不支持此应用内语音模型标识，请选择 default-vits 或手动选择 SAF 目录")
        return true
    }
}
