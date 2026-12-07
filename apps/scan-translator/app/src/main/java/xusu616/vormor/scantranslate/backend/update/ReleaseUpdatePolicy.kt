package xusu616.vormor.scantranslate.backend.update

import xusu616.vormor.scantranslate.backend.BackendException

object ReleaseUpdatePolicy {
    const val TAG_PREFIX = "scan-translator-v"
    private val tagPattern = Regex("scan-translator-v[0-9]+\\.[0-9]+\\.[0-9]+(?:-[A-Za-z0-9][A-Za-z0-9.-]*)?")

    fun isTranslatorTag(tag: String): Boolean = tagPattern.matches(tag)
    fun isAtomGitTranslatorTag(tag: String): Boolean = isTranslatorTag(tag) ||
        isTranslatorTag(TAG_PREFIX + tag.removePrefix("v"))
    fun isPrereleaseTag(tag: String): Boolean = tag.removePrefix(TAG_PREFIX).contains('-')

    fun validateManifest(manifest: ReleaseUpdateManifest, tag: String, installed: UpdatePackageIdentity,
                         source: ReleaseSource = ReleaseSource.GITHUB) {
        val matchesTag = tag == TAG_PREFIX + manifest.versionName || source == ReleaseSource.ATOMGIT &&
            (tag == manifest.versionName || tag == "v" + manifest.versionName)
        if (!matchesTag || !(isTranslatorTag(tag) || source == ReleaseSource.ATOMGIT && isAtomGitTranslatorTag(tag))) {
            throw BackendException("译笔标签与清单 versionName 不一致")
        }
        if (manifest.packageName != installed.packageName) throw BackendException("更新清单包名与当前译笔不一致")
        if (manifest.signingCertificateSha256 != installed.signingCertificateSha256) {
            throw BackendException("更新清单签名与当前安装版本不同，不能覆盖安装")
        }
        if (manifest.versionCode == installed.versionCode && manifest.versionName != installed.versionName) {
            throw BackendException("同一 versionCode 的 versionName 与当前安装版本不一致")
        }
    }

    fun highest(candidates: List<UpdateCandidate>): UpdateCandidate? {
        val code = candidates.maxOfOrNull { it.manifest.versionCode } ?: return null
        val highest = candidates.filter { it.manifest.versionCode == code }
        if (highest.map { it.manifest }.distinct().size != 1) {
            throw BackendException("同一最高 versionCode 的发布附件不一致，请改选单一来源并核对 Release")
        }
        return highest.first()
    }

    fun validateApk(manifest: ReleaseUpdateManifest, apk: UpdatePackageIdentity, installed: UpdatePackageIdentity) {
        if (apk.packageName != manifest.packageName || apk.packageName != installed.packageName) {
            throw BackendException("下载的 APK 包名与清单或当前译笔不一致")
        }
        if (apk.versionCode != manifest.versionCode || apk.versionName != manifest.versionName) {
            throw BackendException("下载的 APK 版本与更新清单不一致")
        }
        if (apk.versionCode < installed.versionCode) throw BackendException("当前已安装更高版本，禁止降级")
        if (apk.signingCertificateSha256.isEmpty() ||
            apk.signingCertificateSha256 != manifest.signingCertificateSha256 ||
            apk.signingCertificateSha256 != installed.signingCertificateSha256) {
            throw BackendException("下载的 APK 签名与清单或当前安装版本不一致")
        }
    }

    fun validateFile(manifest: ReleaseUpdateManifest, bytes: Long, sha256: String) {
        if (bytes != manifest.bytes) throw BackendException("下载的 APK 字节数与更新清单不一致")
        if (sha256 != manifest.sha256) throw BackendException("下载的 APK SHA-256 与更新清单不一致")
    }
}
