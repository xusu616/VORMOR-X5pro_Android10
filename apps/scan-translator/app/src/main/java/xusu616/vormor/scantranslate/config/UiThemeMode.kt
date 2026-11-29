package xusu616.vormor.scantranslate.config

import android.content.Context
import java.io.IOException

enum class UiThemeMode(val label: String) {
    SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色");

    fun usesDarkPalette(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }
}

class UiThemeWriteException : IOException("无法保存界面主题，请检查存储空间")

/** Theme is presentation state; it does not change API configuration or user vocabulary. */
class UiThemeModeStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("ui_appearance", Context.MODE_PRIVATE)

    fun loadMode(): UiThemeMode {
        val saved = preferences.getString("theme_mode", null)
        return UiThemeMode.entries.firstOrNull { it.name == saved } ?: UiThemeMode.SYSTEM
    }

    fun saveMode(mode: UiThemeMode) {
        if (!preferences.edit().putString("theme_mode", mode.name).commit()) throw UiThemeWriteException()
    }
}
