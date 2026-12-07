package xusu616.vormor.scantranslate.config

import android.content.Context

class DiagnosticSettingsWriteException : Exception("无法保存日志等级，请检查存储空间")

class DiagnosticSettingsStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("diagnostic_logging", Context.MODE_PRIVATE)

    fun load(): DiagnosticLogLevel = DiagnosticLogLevel.valueOf(
        preferences.getString("level", DiagnosticLogLevel.SILENT.name)!!)

    fun save(level: DiagnosticLogLevel) {
        if (!preferences.edit().putString("level", level.name).commit()) {
            throw DiagnosticSettingsWriteException()
        }
    }
}
