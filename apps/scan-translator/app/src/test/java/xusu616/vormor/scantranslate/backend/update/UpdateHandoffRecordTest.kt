package xusu616.vormor.scantranslate.backend.update

import org.junit.Assert.*
import org.junit.Test

class UpdateHandoffRecordTest {
    private val manifest = ReleaseUpdateManifest("xusu616.vormor.scantranslate", 3L, "0.3.0", "app.apk",
        "a".repeat(64), 100L, setOf("b".repeat(64)))
    private val record = UpdateHandoffRecord(manifest, 1000L)
    private val installed = UpdatePackageIdentity(manifest.packageName, 3L, "0.3.0", manifest.signingCertificateSha256, 2000L)

    @Test fun sameVersionReinstallationCanBeConfirmedByTimeAndExactInstalledArtifact() {
        assertTrue(record.confirmsInstalled(installed, 100L, manifest.sha256))
    }

    @Test fun unchangedTimeCannotReclaimAnApkStillWaitingForTheInstaller() {
        assertFalse(record.confirmsInstalled(installed.copy(lastUpdateTime = 1000L), 100L, manifest.sha256))
        assertFalse(record.copy(previousLastUpdateTime = 0).confirmsInstalled(installed, 100L, manifest.sha256))
    }

    @Test fun anotherUpdateOrArtifactCannotCertifyThisHandoff() {
        assertFalse(record.confirmsInstalled(installed.copy(versionCode = 4), 100L, manifest.sha256))
        assertFalse(record.confirmsInstalled(installed.copy(signingCertificateSha256 = setOf("c".repeat(64))), 100L, manifest.sha256))
        assertFalse(record.confirmsInstalled(installed, 100L, "c".repeat(64)))
        assertFalse(record.confirmsInstalled(installed, 101L, manifest.sha256))
    }
}
