package xusu616.vormor.scantranslate.config

enum class UpdateSourceMode {
    BOTH, GITHUB_ONLY, GITLAB_ONLY, GITHUB_FIRST, GITLAB_FIRST,
    DOMESTIC_FIRST, ATOMGIT_ONLY, MANIFEST_ONLY
}

data class UpdatePreferences(
    val sourceMode: UpdateSourceMode = UpdateSourceMode.DOMESTIC_FIRST,
    val allowPrerelease: Boolean = false,
    val atomGitRepository: String = DEFAULT_ATOMGIT_REPOSITORY,
    val manifestUrl: String = ""
) {
    companion object {
        const val DEFAULT_ATOMGIT_REPOSITORY = "gcw_C2VvVNw1/VORMOR-X5pro_Android10"
    }
}
