package xusu616.vormor.scantranslate.config

import android.content.Context

enum class ImageTextDisplayMode { SIDE_BY_SIDE, SEPARATE_TABS }

/** Image presentation is separate from OCR settings and recognition cache keys. */
class ImageWorkspaceSettingsStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("image_workspace", Context.MODE_PRIVATE)

    fun loadDisplayMode(): ImageTextDisplayMode {
        val saved = preferences.getString("text_display_mode", null)
        return ImageTextDisplayMode.entries.firstOrNull { it.name == saved }
            ?: ImageTextDisplayMode.SIDE_BY_SIDE
    }

    fun saveDisplayMode(mode: ImageTextDisplayMode) {
        preferences.edit().putString("text_display_mode", mode.name).apply()
    }
}
