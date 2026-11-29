package xusu616.vormor.scantranslate.backend.update

import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.FileInputStream
import java.io.IOException
import java.util.Properties
import java.util.UUID
import xusu616.vormor.scantranslate.backend.BackendException

/** Owns its APK, partial file and installer handoff record in a unique cache directory. */
class VerifiedUpdate internal constructor(val file: File, val candidate: UpdateCandidate,
                                         private val storage: UpdateDownloadStorage) : Closeable {
    internal fun recordInstallerHandoff(previousLastUpdateTime: Long) =
        storage.recordHandoff(UpdateHandoffRecord(candidate.manifest, previousLastUpdateTime))
    internal fun clearInstallerHandoff() = storage.clearHandoff()
    override fun close() = storage.close()
}

internal class UpdateDownloadStorage(cacheDirectory: File) : Closeable {
    private val directory = File(cacheDirectory, "update-downloads/" + UUID.randomUUID())
    val partial = File(directory, "update.apk.part")
    val apk = File(directory, "update.apk")
    private val handoff = File(directory, HANDOFF_FILE)
    private val handoffPartial = File(directory, HANDOFF_FILE + ".part")

    init {
        if (!directory.mkdirs()) throw BackendException("无法创建更新缓存，请检查可用空间")
    }

    fun finish() {
        if (!partial.renameTo(apk)) throw BackendException("无法保存校验后的更新 APK")
    }

    fun recordHandoff(record: UpdateHandoffRecord) {
        val manifest = record.manifest
        val fields = Properties().apply {
            setProperty("schemaVersion", "1"); setProperty("packageName", manifest.packageName)
            setProperty("versionCode", manifest.versionCode.toString()); setProperty("versionName", manifest.versionName)
            setProperty("apkName", manifest.apkName); setProperty("sha256", manifest.sha256)
            setProperty("bytes", manifest.bytes.toString())
            setProperty("signingCertificateSha256", manifest.signingCertificateSha256.joinToString(","))
            setProperty("previousLastUpdateTime", record.previousLastUpdateTime.toString())
        }
        try {
            FileOutputStream(handoffPartial).use { output -> fields.store(output, "scan-translator-update-v1"); output.fd.sync() }
            if (!handoffPartial.renameTo(handoff)) throw BackendException("无法持久保存安装交接记录")
        } catch (failure: IOException) {
            if (failure is BackendException) throw failure
            throw BackendException("无法写入安装交接记录，请检查可用空间")
        }
    }

    fun clearHandoff() { handoffPartial.delete(); handoff.delete() }

    override fun close() {
        // No recursive deletion, shared download directory, or user file is touched.
        partial.delete()
        apk.delete()
        clearHandoff()
        directory.delete()
    }

    companion object {
        const val HANDOFF_FILE = "installer-handoff.properties"
        private val directoryName = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")

        fun ownedHandoffDirectories(cacheDirectory: File): List<File> {
            val root = File(cacheDirectory, "update-downloads")
            return root.listFiles().orEmpty().filter {
                directoryName.matches(it.name) && it.isDirectory &&
                    !java.nio.file.Files.isSymbolicLink(it.toPath()) && File(it, HANDOFF_FILE).isFile
            }
        }

        fun readHandoff(directory: File): UpdateHandoffRecord {
            val file = File(directory, HANDOFF_FILE)
            if (file.length() <= 0 || file.length() > 8192 || java.nio.file.Files.isSymbolicLink(file.toPath())) {
                throw BackendException("安装交接记录格式或大小无效，保留缓存")
            }
            val values = Properties()
            try { FileInputStream(file).use { values.load(it) } } catch (_: IllegalArgumentException) {
                throw BackendException("安装交接记录编码损坏，保留缓存")
            }
            val manifest = ReleaseUpdateManifest.parse(mapOf(
                "schemaVersion" to values.getProperty("schemaVersion")?.toLongOrNull(),
                "packageName" to values.getProperty("packageName"), "versionCode" to values.getProperty("versionCode")?.toLongOrNull(),
                "versionName" to values.getProperty("versionName"), "apkName" to values.getProperty("apkName"),
                "sha256" to values.getProperty("sha256"), "bytes" to values.getProperty("bytes")?.toLongOrNull(),
                "signingCertificateSha256" to values.getProperty("signingCertificateSha256")?.split(',')
            ))
            val previousTime = values.getProperty("previousLastUpdateTime")?.toLongOrNull()
                ?: throw BackendException("安装交接记录缺少安装时间，保留缓存")
            return UpdateHandoffRecord(manifest, previousTime)
        }

        fun deleteConfirmedHandoff(directory: File): Boolean {
            for (name in listOf("update.apk.part", "update.apk", HANDOFF_FILE + ".part")) {
                val file = File(directory, name)
                if (file.exists() && !file.delete()) return false
            }
            // Keep the record if a data file cannot be reclaimed, so another visit can retry cleanup.
            val marker = File(directory, HANDOFF_FILE)
            if (marker.exists() && !marker.delete()) return false
            directory.delete()
            return true
        }
    }
}
