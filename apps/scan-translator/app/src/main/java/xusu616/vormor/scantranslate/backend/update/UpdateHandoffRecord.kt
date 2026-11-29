package xusu616.vormor.scantranslate.backend.update

/** A later package update alone is insufficient: the installed artifact must match this handoff. */
internal data class UpdateHandoffRecord(val manifest: ReleaseUpdateManifest, val previousLastUpdateTime: Long) {
    fun confirmsInstalled(installed: UpdatePackageIdentity, actualBytes: Long, actualSha256: String): Boolean =
        previousLastUpdateTime > 0 && installed.lastUpdateTime > previousLastUpdateTime &&
            installed.packageName == manifest.packageName && installed.versionCode == manifest.versionCode &&
            installed.versionName == manifest.versionName && installed.signingCertificateSha256 == manifest.signingCertificateSha256 &&
            actualBytes == manifest.bytes && actualSha256 == manifest.sha256
}
