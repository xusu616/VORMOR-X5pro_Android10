package xusu616.vormor.scantranslate.backend.update

import xusu616.vormor.scantranslate.backend.BackendException
import xusu616.vormor.scantranslate.config.UpdatePreferences
import xusu616.vormor.scantranslate.config.UpdateSourceMode

internal object UpdateSourcePlan {
    fun sources(settings: UpdatePreferences): List<ReleaseSource> = when (settings.sourceMode) {
        UpdateSourceMode.BOTH -> listOf(ReleaseSource.GITHUB, ReleaseSource.GITLAB)
        UpdateSourceMode.GITHUB_ONLY -> listOf(ReleaseSource.GITHUB)
        UpdateSourceMode.GITLAB_ONLY -> listOf(ReleaseSource.GITLAB)
        UpdateSourceMode.GITHUB_FIRST -> listOf(ReleaseSource.GITHUB, ReleaseSource.GITLAB)
        UpdateSourceMode.GITLAB_FIRST -> listOf(ReleaseSource.GITLAB, ReleaseSource.GITHUB)
        UpdateSourceMode.ATOMGIT_ONLY -> listOf(ReleaseSource.ATOMGIT)
        UpdateSourceMode.MANIFEST_ONLY -> listOf(ReleaseSource.MANIFEST)
        UpdateSourceMode.DOMESTIC_FIRST -> {
            val domestic = mutableListOf<ReleaseSource>()
            if (settings.manifestUrl.isNotBlank()) domestic.add(ReleaseSource.MANIFEST)
            if (settings.atomGitRepository.isNotBlank()) domestic.add(ReleaseSource.ATOMGIT)
            if (domestic.isEmpty()) throw BackendException("请先在“配置国内更新源”填写 AtomGit 仓库或固定清单地址")
            domestic + listOf(ReleaseSource.GITHUB, ReleaseSource.GITLAB)
        }
    }
}
