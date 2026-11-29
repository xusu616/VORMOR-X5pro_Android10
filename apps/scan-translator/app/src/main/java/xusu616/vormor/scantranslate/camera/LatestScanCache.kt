package xusu616.vormor.scantranslate.camera

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestOutputStream
import java.security.MessageDigest

internal data class ScanCaptureMetadata(
    val width: Int,
    val height: Int,
    val segments: Int,
    val received: Int,
    val processed: Int,
    val accepted: Int,
    val elapsedMillis: Long,
    val captureIntervalMillis: Long,
    val admitted: Int,
    val extractCount: Int,
    val reusedRejectedCount: Int
) {
    fun toJson(imageSha256: String): String = """
        {
          "width": $width,
          "height": $height,
          "segments": $segments,
          "received": $received,
          "processed": $processed,
          "accepted": $accepted,
          "elapsed_ms": $elapsedMillis,
          "capture_interval_ms": $captureIntervalMillis,
          "admitted": $admitted,
          "extract_count": $extractCount,
          "reused_rejected_count": $reusedRejectedCount,
          "image_sha256": "$imageSha256"
        }
    """.trimIndent()
}

internal data class ScanCacheWriteResult(
    val imageSaved: Boolean,
    val metadataSaved: Boolean,
    val failures: List<IOException>
)

/** Worker-owned, fixed temporary names: retain only the most recent successfully saved scan. */
internal class LatestScanCache(private val directory: File) {
    fun write(metadata: ScanCaptureMetadata, encodePng: (OutputStream) -> Boolean): ScanCacheWriteResult {
        val failures = mutableListOf<IOException>()
        val image = File(directory, "last-scan.png")
        val statistics = File(directory, "last-scan.json")
        val temporaryImage = File(directory, "last-scan.png.tmp")
        val temporaryStatistics = File(directory, "last-scan.json.tmp")
        var imageSaved = false
        var metadataSaved = false
        try {
            if (!directory.isDirectory && !directory.mkdirs()) throw IOException("无法建立扫描缓存目录")
            val digest = MessageDigest.getInstance("SHA-256")
            FileOutputStream(temporaryImage).use { fileOutput ->
                val output = DigestOutputStream(fileOutput, digest)
                if (!encodePng(output)) throw IOException("扫描缓存编码失败")
                output.flush()
                fileOutput.fd.sync()
            }
            val imageSha256 = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            var metadataReady = false
            try {
                FileOutputStream(temporaryStatistics).use { output ->
                    output.write(metadata.toJson(imageSha256).toByteArray(Charsets.UTF_8))
                    output.flush()
                    output.fd.sync()
                }
                metadataReady = true
            } catch (failure: IOException) {
                failures.add(failure)
            }
            // Hash validation alone is insufficient if two scans encode the same image.
            // Remove the old statistics before publishing a new PNG, even when JSON staging failed.
            Files.deleteIfExists(statistics.toPath())
            replaceAtomically(temporaryImage, image)
            imageSaved = true
            if (metadataReady) {
                replaceAtomically(temporaryStatistics, statistics)
                metadataSaved = true
            }
        } catch (failure: IOException) {
            failures.add(failure)
        } finally {
            for (temporary in listOf(temporaryImage, temporaryStatistics)) {
                try { Files.deleteIfExists(temporary.toPath()) }
                catch (failure: IOException) { failures.add(failure) }
            }
        }
        return ScanCacheWriteResult(imageSaved, metadataSaved, failures)
    }

    private fun replaceAtomically(source: File, destination: File) {
        Files.move(source.toPath(), destination.toPath(),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
}
