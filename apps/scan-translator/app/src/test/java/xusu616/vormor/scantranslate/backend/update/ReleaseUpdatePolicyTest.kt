package xusu616.vormor.scantranslate.backend.update

import org.junit.Assert.*
import org.junit.Test
import xusu616.vormor.scantranslate.backend.BackendException

class ReleaseUpdatePolicyTest {
    private val certificate = setOf("b".repeat(64))
    private val installed = UpdatePackageIdentity("xusu616.vormor.scantranslate", 3L, "0.3.0", certificate)

    @Test fun onlyDedicatedTranslatorTagsAreAccepted() {
        assertTrue(ReleaseUpdatePolicy.isTranslatorTag("scan-translator-v0.3.0"))
        assertTrue(ReleaseUpdatePolicy.isTranslatorTag("scan-translator-v0.4.0-rc1"))
        listOf("android10-v8", "v0.3.0", "dictionary-apps-2024", "scan-translator-v0.3.0/ROM", "scan-translator-vlatest").forEach {
            assertFalse(ReleaseUpdatePolicy.isTranslatorTag(it))
        }
        assertTrue(ReleaseUpdatePolicy.isPrereleaseTag("scan-translator-v0.4.0-rc1"))
        assertFalse(ReleaseUpdatePolicy.isPrereleaseTag("scan-translator-v0.3.0"))
    }

    @Test fun highestVersionCodeWinsInsteadOfReleaseOrderOrVersionName() {
        val byName = candidate(manifest().copy(versionCode = 4, versionName = "9.9.9"))
        val byCode = candidate(manifest().copy(versionCode = 10, versionName = "0.3.1"))
        assertEquals(byCode, ReleaseUpdatePolicy.highest(listOf(byName, byCode)))
        assertEquals(byCode, ReleaseUpdatePolicy.highest(listOf(byCode, byName)))
        assertNull(ReleaseUpdatePolicy.highest(emptyList()))
    }

    @Test fun bareVersionTagsAreRestrictedToAtomGitAndMustMatchTheManifest() {
        listOf("0.3.0", "v0.3.0", "scan-translator-v0.3.0").forEach { tag ->
            assertTrue(ReleaseUpdatePolicy.isAtomGitTranslatorTag(tag))
            ReleaseUpdatePolicy.validateManifest(manifest(), tag, installed, ReleaseSource.ATOMGIT)
        }
        listOf("ROM-v0.3.0", "0.3.0/ROM", "latest").forEach {
            assertFalse(ReleaseUpdatePolicy.isAtomGitTranslatorTag(it))
        }
        listOf(ReleaseSource.GITHUB, ReleaseSource.GITLAB).forEach { source ->
            assertThrows(BackendException::class.java) {
                ReleaseUpdatePolicy.validateManifest(manifest(), "0.3.0", installed, source)
            }
        }
        assertThrows(BackendException::class.java) {
            ReleaseUpdatePolicy.validateManifest(manifest(), "0.3.1", installed, ReleaseSource.ATOMGIT)
        }
    }

    @Test fun identicalMirrorsAreAcceptedButDifferentHighestArtifactsAreRejected() {
        val github = candidate(manifest())
        val gitlab = github.copy(source = ReleaseSource.GITLAB)
        assertEquals(github, ReleaseUpdatePolicy.highest(listOf(github, gitlab)))
        assertThrows(BackendException::class.java) {
            ReleaseUpdatePolicy.highest(listOf(github, gitlab.copy(manifest = gitlab.manifest.copy(sha256 = "c".repeat(64)))))
        }
    }

    @Test fun manifestCannotTargetAnotherPackageCertificateOrTag() {
        assertThrows(BackendException::class.java) { ReleaseUpdatePolicy.validateManifest(manifest().copy(packageName = "other.app"), "scan-translator-v0.3.0", installed) }
        assertThrows(BackendException::class.java) { ReleaseUpdatePolicy.validateManifest(manifest().copy(signingCertificateSha256 = setOf("c".repeat(64))), "scan-translator-v0.3.0", installed) }
        assertThrows(BackendException::class.java) { ReleaseUpdatePolicy.validateManifest(manifest(), "ROM-v0.3.0", installed) }
        assertThrows(BackendException::class.java) { ReleaseUpdatePolicy.validateManifest(manifest(), "scan-translator-v0.3.1", installed) }
    }

    @Test fun sameCodeWithDifferentNameCannotPretendToBeTheInstalledVersion() {
        val changed = manifest().copy(versionName = "0.3.1")
        assertThrows(BackendException::class.java) { ReleaseUpdatePolicy.validateManifest(changed, "scan-translator-v0.3.1", installed) }
    }

    @Test fun exactCurrentVersionCanBeExplicitlyDownloadedForReinstallation() {
        ReleaseUpdatePolicy.validateManifest(manifest(), "scan-translator-v0.3.0", installed)
        ReleaseUpdatePolicy.validateApk(manifest(), installed, installed)
        ReleaseUpdatePolicy.validateFile(manifest(), 100L, "a".repeat(64))
    }

    @Test fun downloadedApkMustMatchPackageVersionAndCurrentSigningCertificate() {
        listOf(installed.copy(packageName = "other.app"), installed.copy(versionCode = 4),
            installed.copy(versionName = "0.3.1"), installed.copy(signingCertificateSha256 = setOf("c".repeat(64))),
            installed.copy(signingCertificateSha256 = emptySet())).forEach { apk ->
            assertThrows(BackendException::class.java) { ReleaseUpdatePolicy.validateApk(manifest(), apk, installed) }
        }
    }

    @Test fun downgradeIsRejectedEvenWhenCertificateMatches() {
        val older = manifest().copy(versionCode = 2, versionName = "0.2.0")
        val oldApk = installed.copy(versionCode = 2, versionName = "0.2.0")
        assertThrows(BackendException::class.java) { ReleaseUpdatePolicy.validateApk(older, oldApk, installed) }
    }

    @Test fun byteAndHashMismatchFailBeforeAnyInstallerStep() {
        assertThrows(BackendException::class.java) { ReleaseUpdatePolicy.validateFile(manifest(), 99L, "a".repeat(64)) }
        assertThrows(BackendException::class.java) { ReleaseUpdatePolicy.validateFile(manifest(), 100L, "c".repeat(64)) }
    }

    private fun manifest() = ReleaseUpdateManifest("xusu616.vormor.scantranslate", 3L, "0.3.0",
        "VORMOR-ScanTranslator-0.3.0.apk", "a".repeat(64), 100L, certificate)

    private fun candidate(manifest: ReleaseUpdateManifest) = UpdateCandidate(ReleaseSource.GITHUB,
        "scan-translator-v${manifest.versionName}", manifest,
        "https://github.com/xusu616/VORMOR-X5pro_Android10/releases/download/scan-translator-v${manifest.versionName}/${manifest.apkName}",
        "https://github.com/xusu616/VORMOR-X5pro_Android10/releases/tag/scan-translator-v${manifest.versionName}")
}
