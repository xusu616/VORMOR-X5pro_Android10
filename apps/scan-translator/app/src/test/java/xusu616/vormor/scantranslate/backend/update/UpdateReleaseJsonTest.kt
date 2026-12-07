package xusu616.vormor.scantranslate.backend.update

import org.junit.Assert.*
import org.junit.Test
import xusu616.vormor.scantranslate.backend.BackendException

class UpdateReleaseJsonTest {
    private val repository = AtomGitRepository.parse("owner/project")

    @Test fun parsesDocumentedAtomGitSchemaAndUsesCanonicalAnonymousDownloads() {
        val parsed = UpdateReleaseJson.atomGitReleases("""[
            {"tag_name":"android10-boot-fixes-20261207"},
            {"tag_name":"scan-translator-v0.3.4","release_status":"published","prerelease":false,
             "assets":[{"name":"update-manifest.json","browser_download_url":"https://untrusted.example/temporary"},
                       {"name":"VORMOR-ScanTranslator-0.3.4.apk"}]}
        ]""", repository)
        assertEquals(2, parsed.totalCount)
        val release = parsed.releases.single()
        assertFalse(release.prerelease)
        assertEquals(repository.attachment(release.tag, "update-manifest.json"), release.assets[0].url)
        assertEquals(repository.attachment(release.tag, "VORMOR-ScanTranslator-0.3.4.apk"), release.assets[1].url)
    }

    @Test fun latestAndHistoricalAtomGitStatusMarkersAreNotMistakenForUnpublishedReleases() {
        val parsed = UpdateReleaseJson.atomGitReleases("""[
            {"tag_name":"scan-translator-v0.3.4","release_status":"lasted","prerelease":false,"assets":[]},
            {"tag_name":"scan-translator-v0.3.3","release_status":null,"prerelease":false,"assets":[]},
            {"tag_name":"scan-translator-v0.3.2","prerelease":false,"assets":[]}
        ]""", repository)
        assertEquals(3, parsed.releases.size)
        assertTrue(parsed.releases.none { it.prerelease })
    }

    @Test fun acceptsThePublishedBareAtomGitVersionAndPreservesItsDownloadTag() {
        val parsed = UpdateReleaseJson.atomGitReleases("""[
            {"tag_name":"0.3.4","release_status":"latest","prerelease":false,
             "assets":[{"name":"update-manifest.json"},{"name":"VORMOR-ScanTranslator-0.3.4.apk"}]},
            {"tag_name":"v0.3.5-rc1","prerelease":false,"assets":[]},
            {"tag_name":"android10-boot-fixes-20261207","assets":[]}
        ]""", repository)
        assertEquals(listOf("0.3.4", "v0.3.5-rc1"), parsed.releases.map { it.tag })
        assertEquals(repository.attachment("0.3.4", "update-manifest.json"), parsed.releases[0].assets[0].url)
        assertTrue(parsed.releases[1].prerelease)
    }

    @Test fun allDocumentedAtomGitPrereleaseSignalsAreRetained() {
        val parsed = UpdateReleaseJson.atomGitReleases("""[
            {"tag_name":"scan-translator-v0.3.4-rc1","prerelease":false,"assets":[]},
            {"tag_name":"scan-translator-v0.3.5","prerelease":true,"assets":[]},
            {"tag_name":"scan-translator-v0.3.6","release_status":"pre","prerelease":false,"assets":[]}
        ]""", repository)
        assertEquals(3, parsed.releases.size)
        assertTrue(parsed.releases.all { it.prerelease })
    }

    @Test fun malformedMetadataAndLoginHtmlAreExplicitFailures() {
        listOf("<html>login</html>", "{}", "[{\"tag_name\":\"scan-translator-v0.3.4\"}]").forEach { body ->
            assertThrows(BackendException::class.java) { UpdateReleaseJson.atomGitReleases(body, repository) }
        }
    }

    @Test fun fixedManifestJsonPreservesStrictScalarTypes() {
        val body = """{"schemaVersion":1,"packageName":"xusu616.vormor.scantranslate","versionCode":7,
            "versionName":"0.3.4","apkName":"app.apk","sha256":"${"a".repeat(64)}","bytes":1234,
            "signingCertificateSha256":["${"b".repeat(64)}"],"apkUrl":"https://downloads.example/app.apk"}"""
        assertEquals(7L, UpdateReleaseJson.directManifest(body).manifest.versionCode)
        assertThrows(BackendException::class.java) {
            UpdateReleaseJson.directManifest(body.replace("\"versionCode\":7", "\"versionCode\":\"7\""))
        }
        assertThrows(BackendException::class.java) { UpdateReleaseJson.directManifest("<html>download page</html>") }
    }

    @Test fun existingGithubAndGitlabAssetShapesRemainSupported() {
        val github = """[{"tag_name":"scan-translator-v0.3.3","draft":false,"prerelease":false,
            "assets":[{"name":"app.apk","browser_download_url":"https://github.com/xusu616/VORMOR-X5pro_Android10/releases/download/scan-translator-v0.3.3/app.apk"}]}]"""
        val gitlab = """[{"tag_name":"scan-translator-v0.3.3","assets":{"links":[{"name":"app.apk",
            "url":"https://gitlab.com/temporary","direct_asset_url":"https://gitlab.com/direct"}]}}]"""
        assertEquals("app.apk", UpdateReleaseJson.releases(ReleaseSource.GITHUB, github).releases.single().assets.single().name)
        assertEquals("https://gitlab.com/direct", UpdateReleaseJson.releases(ReleaseSource.GITLAB, gitlab).releases.single().assets.single().url)
    }
}
