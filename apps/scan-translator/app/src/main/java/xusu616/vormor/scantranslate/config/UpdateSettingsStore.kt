package xusu616.vormor.scantranslate.config

import android.content.Context

/** Update preferences have their own namespace; no translation or speech settings are changed. */
class UpdateSettingsStore(context: Context, namespace: String = "release_update_settings") {
    private val preferences = context.getSharedPreferences(namespace, Context.MODE_PRIVATE)

    fun load(): UpdatePreferences = UpdatePreferences(
        sourceMode = UpdateSourceMode.valueOf(preferences.getString("source_mode", UpdateSourceMode.BOTH.name)!!),
        allowPrerelease = preferences.getBoolean("allow_prerelease", false)
    )

    fun save(settings: UpdatePreferences) {
        preferences.edit().putString("source_mode", settings.sourceMode.name)
            .putBoolean("allow_prerelease", settings.allowPrerelease).apply()
    }
}
