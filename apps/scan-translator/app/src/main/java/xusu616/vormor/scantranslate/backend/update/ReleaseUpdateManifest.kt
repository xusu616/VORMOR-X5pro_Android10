package xusu616.vormor.scantranslate.backend.update

import java.util.Locale
import xusu616.vormor.scantranslate.backend.BackendException

data class ReleaseUpdateManifest(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val apkName: String,
    val sha256: String,
    val bytes: Long,
    val signingCertificateSha256: Set<String>
) {
    companion object {
        const val FILE_NAME = "update-manifest.json"
        const val MAX_APK_BYTES = 256L * 1024 * 1024
        private val shaPattern = Regex("[0-9a-fA-F]{64}")
        private val apkPattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]*\\.apk")

        /** Pure validation boundary, independent of Android's JSON implementation. */
        fun parse(fields: Map<String, Any?>): ReleaseUpdateManifest {
            if (integer(fields, "schemaVersion") != 1L) throw BackendException("更新清单 schemaVersion 不受支持")
            val packageName = string(fields, "packageName")
            val versionCode = integer(fields, "versionCode")
            if (versionCode <= 0) throw BackendException("更新清单 versionCode 必须是正整数")
            val versionName = string(fields, "versionName")
            val apkName = string(fields, "apkName")
            if (!apkPattern.matches(apkName)) throw BackendException("更新清单 apkName 必须是单个 APK 文件名")
            val sha = digest(string(fields, "sha256"), "APK SHA-256")
            val bytes = integer(fields, "bytes")
            if (bytes <= 0 || bytes > MAX_APK_BYTES) throw BackendException("更新 APK 大小必须在 1 字节到 256 MiB 之间")
            val rawCertificates = fields["signingCertificateSha256"] as? List<*>
                ?: throw BackendException("更新清单缺少 signingCertificateSha256 数组")
            if (rawCertificates.isEmpty()) throw BackendException("更新清单未声明 APK 签名证书")
            val certificates = rawCertificates.map {
                digest(it as? String ?: throw BackendException("签名证书 SHA-256 必须是字符串"), "签名证书 SHA-256")
            }
            if (certificates.distinct().size != certificates.size) throw BackendException("更新清单包含重复的签名证书")
            return ReleaseUpdateManifest(packageName, versionCode, versionName, apkName, sha, bytes, certificates.toSet())
        }

        private fun integer(fields: Map<String, Any?>, name: String): Long = when (val value = fields[name]) {
            is Int -> value.toLong()
            is Long -> value
            else -> throw BackendException("更新清单 $name 必须是整数")
        }

        private fun string(fields: Map<String, Any?>, name: String): String {
            val value = fields[name] as? String ?: throw BackendException("更新清单缺少字符串 $name")
            if (value.isBlank() || value != value.trim()) throw BackendException("更新清单 $name 为空或含首尾空白")
            return value
        }

        private fun digest(value: String, name: String): String {
            if (!shaPattern.matches(value)) throw BackendException("更新清单 $name 必须是 64 位十六进制")
            return value.lowercase(Locale.ROOT)
        }
    }
}

data class UpdatePackageIdentity(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val signingCertificateSha256: Set<String>,
    val lastUpdateTime: Long = 0
)

data class UpdateCacheRecovery(val installed: UpdatePackageIdentity, val messages: List<String>)

enum class ReleaseSource(val label: String) {
    GITHUB("GitHub"), GITLAB("GitLab"), ATOMGIT("AtomGit"), MANIFEST("固定更新清单")
}

data class UpdateCandidate(
    val source: ReleaseSource,
    val tag: String,
    val manifest: ReleaseUpdateManifest,
    val apkUrl: String,
    val releaseUrl: String
)

data class UpdateSourceReport(val source: ReleaseSource, val messages: List<String>, val candidateCount: Int)

data class UpdateCheckReport(
    val installed: UpdatePackageIdentity,
    val candidate: UpdateCandidate?,
    val sources: List<UpdateSourceReport>
)
