package xusu616.vormor.scantranslate.backend.update

import java.net.URL
import xusu616.vormor.scantranslate.backend.BackendException

/** Transport addresses stay separate from artifact identity, so mirrors can share one APK. */
internal data class DirectUpdateManifest(
    val manifest: ReleaseUpdateManifest,
    val apkUrl: String,
    val releaseUrl: String?,
    val prerelease: Boolean
) {
    companion object {
        fun parse(fields: Map<String, Any?>): DirectUpdateManifest {
            val manifest = ReleaseUpdateManifest.parse(fields)
            val apkUrl = httpsAddress(fields["apkUrl"], "apkUrl")
            val releaseUrl = if (fields.containsKey("releaseUrl")) httpsAddress(fields["releaseUrl"], "releaseUrl") else null
            val prerelease = if (fields.containsKey("prerelease")) {
                fields["prerelease"] as? Boolean ?: throw BackendException("更新清单 prerelease 必须是布尔值")
            } else false
            return DirectUpdateManifest(manifest, apkUrl, releaseUrl,
                prerelease || ReleaseUpdatePolicy.isPrereleaseTag(ReleaseUpdatePolicy.TAG_PREFIX + manifest.versionName))
        }

        fun httpsAddress(value: Any?, name: String): String {
            val text = value as? String ?: throw BackendException("更新清单缺少字符串 $name")
            if (text.isBlank() || text != text.trim()) throw BackendException("更新地址 $name 为空或含首尾空白")
            val url = try { URL(text) } catch (_: java.net.MalformedURLException) {
                throw BackendException("更新地址 $name 无效")
            }
            return UpdateHttpClient.requireHttps(url).toExternalForm()
        }
    }
}
