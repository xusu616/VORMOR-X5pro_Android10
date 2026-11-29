package xusu616.vormor.scantranslate.config

import android.content.Context

enum class MenuIconStyle(val label: String) {
    SYSTEM("系统图标"),
    LINE("简洁线条")
}

/** Built-in menu presentation is independent of user shortcuts and API settings. */
class MenuIconStyleStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences("menu_appearance", Context.MODE_PRIVATE)

    fun loadStyle(): MenuIconStyle {
        val saved = preferences.getString("icon_style", null)
        return MenuIconStyle.entries.firstOrNull { it.name == saved } ?: MenuIconStyle.SYSTEM
    }

    fun saveStyle(style: MenuIconStyle) {
        preferences.edit().putString("icon_style", style.name).apply()
    }
}
