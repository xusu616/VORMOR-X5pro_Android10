package xusu616.vormor.scantranslate.config

enum class UpdateSourceMode { BOTH, GITHUB_ONLY, GITLAB_ONLY, GITHUB_FIRST, GITLAB_FIRST }

data class UpdatePreferences(
    val sourceMode: UpdateSourceMode = UpdateSourceMode.BOTH,
    val allowPrerelease: Boolean = false
)
