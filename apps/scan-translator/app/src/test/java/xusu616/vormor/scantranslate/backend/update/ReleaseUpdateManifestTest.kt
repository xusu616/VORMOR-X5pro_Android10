package xusu616.vormor.scantranslate.backend.update

import org.junit.Assert.*
import org.junit.Test
import xusu616.vormor.scantranslate.backend.BackendException

class ReleaseUpdateManifestTest {
    @Test fun completeManifestNormalizesDigestCaseAndPreservesVersionCode() {
        val manifest = ReleaseUpdateManifest.parse(fields("sha256" to "A".repeat(64),
            "signingCertificateSha256" to listOf("B".repeat(64)), "versionCode" to 3L))
        assertEquals(3L, manifest.versionCode)
        assertEquals("a".repeat(64), manifest.sha256)
        assertEquals(setOf("b".repeat(64)), manifest.signingCertificateSha256)
    }

    @Test fun checksumIsMandatoryAndCannotComeFromApkOrReleaseDescription() {
        val missing = fields().apply { remove("sha256") }
        assertThrows(BackendException::class.java) { ReleaseUpdateManifest.parse(missing) }
        assertThrows(BackendException::class.java) { ReleaseUpdateManifest.parse(fields("sha256" to "sha256:not-a-digest")) }
    }

    @Test fun versionCodeMustBeAnIntegerWithoutStringOrFloatingPointCoercion() {
        listOf<Any?>("3", 3.0, true, null, -1, 0).forEach { value ->
            assertThrows(BackendException::class.java) { ReleaseUpdateManifest.parse(fields("versionCode" to value)) }
        }
    }

    @Test fun byteBudgetRejectsEmptyNegativeOrOversizedArtifacts() {
        listOf(0L, -1L, ReleaseUpdateManifest.MAX_APK_BYTES + 1).forEach { bytes ->
            assertThrows(BackendException::class.java) { ReleaseUpdateManifest.parse(fields("bytes" to bytes)) }
        }
    }

    @Test fun apkNameCannotBeAPathOrAnArchiveOfRoms() {
        listOf("../app.apk", "folder/app.apk", "C:\\app.apk", "system.img", "ROM.zip").forEach { name ->
            assertThrows(BackendException::class.java) { ReleaseUpdateManifest.parse(fields("apkName" to name)) }
        }
    }

    @Test fun certificatesMustBePresentDistinctAndWellFormed() {
        listOf<Any?>(emptyList<String>(), listOf("not-a-hash"), listOf("b".repeat(64), "B".repeat(64)), "b".repeat(64)).forEach { value ->
            assertThrows(BackendException::class.java) { ReleaseUpdateManifest.parse(fields("signingCertificateSha256" to value)) }
        }
    }

    @Test fun unsupportedSchemaOrBlankNamesAreRejected() {
        assertThrows(BackendException::class.java) { ReleaseUpdateManifest.parse(fields("schemaVersion" to 2)) }
        assertThrows(BackendException::class.java) { ReleaseUpdateManifest.parse(fields("versionName" to " 0.3.0")) }
        assertThrows(BackendException::class.java) { ReleaseUpdateManifest.parse(fields("packageName" to "")) }
    }

    private fun fields(vararg changes: Pair<String, Any?>): MutableMap<String, Any?> = mutableMapOf<String, Any?>(
        "schemaVersion" to 1, "packageName" to "xusu616.vormor.scantranslate", "versionCode" to 3,
        "versionName" to "0.3.0", "apkName" to "VORMOR-ScanTranslator-0.3.0.apk",
        "sha256" to "a".repeat(64), "bytes" to 100L, "signingCertificateSha256" to listOf("b".repeat(64))
    ).apply { putAll(changes) }
}
