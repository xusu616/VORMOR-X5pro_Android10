package xusu616.vormor.scantranslate.backend.update

import org.junit.Assert.*
import org.junit.Test
import xusu616.vormor.scantranslate.backend.BackendException
import xusu616.vormor.scantranslate.config.UpdatePreferences
import xusu616.vormor.scantranslate.config.UpdateSourceMode

class DomesticUpdateSourcesTest {
    @Test fun acceptsTheActualRepositoryAndCloneUrl() {
        val path = "gcw_C2VvVNw1/VORMOR-X5pro_Android10"
        val repository = AtomGitRepository.parse("https://atomgit.com/$path.git")
        assertEquals(path, repository.path)
        assertEquals(repository.path, AtomGitRepository.parse(path).path)
        assertEquals("https://api.atomgit.com/api/v5/repos/$path/releases?direction=desc&per_page=100&page=2",
            repository.releases(2, 100).toExternalForm())
    }

    @Test fun nestedNamespacesAreEncodedAsOneOwnerParameter() {
        val repository = AtomGitRepository.parse("group/subgroup/project")
        assertEquals("https://api.atomgit.com/api/v5/repos/group%2Fsubgroup/project/releases/scan-translator-v0.3.4/attach_files/update-manifest.json/download",
            repository.attachment("scan-translator-v0.3.4", "update-manifest.json"))
    }

    @Test fun repositoryConfigurationRejectsOtherHostsCredentialsAndPathInjection() {
        listOf("", "project", "owner/../project", "owner//project", "owner/project?token=x",
            "http://atomgit.com/owner/project", "https://evil.example/owner/project",
            "https://atomgit.com.evil.example/owner/project", "https://user@atomgit.com/owner/project",
            "https://atomgit.com/owner/project#fragment", "https://atomgit.com/owner/project?access_token=x",
            "https://atomgit.com:8443/owner/project").forEach { address ->
            assertThrows(address, BackendException::class.java) { AtomGitRepository.parse(address) }
        }
    }

    @Test fun legacyBothModeStillChecksExactlyTwoSources() {
        assertEquals(listOf(ReleaseSource.GITHUB, ReleaseSource.GITLAB),
            UpdateSourcePlan.sources(UpdatePreferences(sourceMode = UpdateSourceMode.BOTH)))
    }

    @Test fun domesticOrderUsesOnlyConfiguredSourcesBeforeInternationalBackups() {
        val settings = UpdatePreferences(manifestUrl = "https://updates.example/latest.json")
        assertEquals(listOf(ReleaseSource.MANIFEST, ReleaseSource.ATOMGIT, ReleaseSource.GITHUB, ReleaseSource.GITLAB),
            UpdateSourcePlan.sources(settings))
        assertEquals(listOf(ReleaseSource.ATOMGIT, ReleaseSource.GITHUB, ReleaseSource.GITLAB),
            UpdateSourcePlan.sources(UpdatePreferences()))
    }

    @Test fun emptyDomesticConfigurationCannotPretendToBeAnUpdateCheck() {
        assertThrows(BackendException::class.java) {
            UpdateSourcePlan.sources(UpdatePreferences(atomGitRepository = "", manifestUrl = ""))
        }
    }

    @Test fun singleSourceModesDoNotAddAnotherService() {
        assertEquals(listOf(ReleaseSource.ATOMGIT),
            UpdateSourcePlan.sources(UpdatePreferences(sourceMode = UpdateSourceMode.ATOMGIT_ONLY)))
        assertEquals(listOf(ReleaseSource.MANIFEST),
            UpdateSourcePlan.sources(UpdatePreferences(sourceMode = UpdateSourceMode.MANIFEST_ONLY)))
    }

    @Test fun atomGitDownloadAddressesCannotPointToAnotherWebsiteOrApiOperation() {
        val repository = AtomGitRepository.parse("owner/project")
        val valid = repository.attachment("scan-translator-v0.3.4", "app.apk")
        assertEquals(valid, UpdateReleaseJson.checkedAssetUrl(ReleaseSource.ATOMGIT, valid))
        listOf("https://evil.example/app.apk", "https://api.atomgit.com/api/v5/user",
            "$valid?access_token=x", valid.replace("https://", "http://")).forEach { address ->
            assertThrows(BackendException::class.java) { UpdateReleaseJson.checkedAssetUrl(ReleaseSource.ATOMGIT, address) }
        }
    }
}
