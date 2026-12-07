package xusu616.vormor.scantranslate.backend.update

import org.junit.Assert.*
import org.junit.Test
import xusu616.vormor.scantranslate.backend.BackendException

class DirectUpdateManifestTest {
    private fun fields(): Map<String, Any?> = mapOf(
        "schemaVersion" to 1, "packageName" to "xusu616.vormor.scantranslate",
        "versionCode" to 7, "versionName" to "0.3.4", "apkName" to "VORMOR-ScanTranslator-0.3.4.apk",
        "sha256" to "a".repeat(64), "bytes" to 1234,
        "signingCertificateSha256" to listOf("b".repeat(64)),
        "apkUrl" to "https://downloads.example/app.apk?v=7"
    )

    @Test fun directTransportUsesTheExistingArtifactIdentity() {
        val parsed = DirectUpdateManifest.parse(fields())
        assertEquals(ReleaseUpdateManifest.parse(fields()), parsed.manifest)
        assertEquals("https://downloads.example/app.apk?v=7", parsed.apkUrl)
        assertNull(parsed.releaseUrl)
        assertFalse(parsed.prerelease)
    }

    @Test fun directManifestStillRequiresAnExactHashAndCertificate() {
        for (key in listOf("sha256", "bytes", "packageName", "signingCertificateSha256")) {
            assertThrows(key, BackendException::class.java) { DirectUpdateManifest.parse(fields() - key) }
        }
        assertThrows(BackendException::class.java) { DirectUpdateManifest.parse(fields() + ("versionCode" to "7")) }
    }

    @Test fun downloadAddressIsRequiredAndMustBeCredentialFreeHttps() {
        assertThrows(BackendException::class.java) { DirectUpdateManifest.parse(fields() - "apkUrl") }
        listOf("", " https://downloads.example/app.apk", "http://downloads.example/app.apk",
            "https://user:password@downloads.example/app.apk", "https://downloads.example/app.apk#part",
            "https://downloads.example:8443/app.apk").forEach { value ->
            assertThrows(value, BackendException::class.java) { DirectUpdateManifest.parse(fields() + ("apkUrl" to value)) }
        }
    }

    @Test fun prereleaseCannotBeHiddenByAFalseFlag() {
        assertTrue(DirectUpdateManifest.parse(fields() + ("versionName" to "0.3.4-rc1") + ("prerelease" to false)).prerelease)
        assertTrue(DirectUpdateManifest.parse(fields() + ("prerelease" to true)).prerelease)
        assertThrows(BackendException::class.java) { DirectUpdateManifest.parse(fields() + ("prerelease" to "false")) }
    }

    @Test fun optionalReleasePageStillUsesHttps() {
        val page = "https://atomgit.com/owner/project/releases/scan-translator-v0.3.4"
        assertEquals(page, DirectUpdateManifest.parse(fields() + ("releaseUrl" to page)).releaseUrl)
        assertThrows(BackendException::class.java) { DirectUpdateManifest.parse(fields() + ("releaseUrl" to "http://example/page")) }
    }

    @Test fun anAlternateDownloadHostDoesNotChangeMirrorArtifactIdentity() {
        val first = DirectUpdateManifest.parse(fields())
        val second = DirectUpdateManifest.parse(fields() + ("apkUrl" to "https://other.example/app.apk"))
        val candidate = UpdateCandidate(ReleaseSource.MANIFEST, "scan-translator-v0.3.4", first.manifest, first.apkUrl, first.apkUrl)
        assertEquals(candidate, ReleaseUpdatePolicy.highest(listOf(candidate,
            candidate.copy(source = ReleaseSource.ATOMGIT, manifest = second.manifest, apkUrl = second.apkUrl))))
    }
}
