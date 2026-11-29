package xusu616.vormor.scantranslate.camera

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LatestScanCacheTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun twoCompletedScansReplaceOnlyTheLatestImageAndItsMatchingStatistics() {
        val directory = temporary.newFolder()
        val cache = LatestScanCache(directory)
        val first = byteArrayOf(1, 2, 3)
        val second = byteArrayOf(4, 5, 6)
        val firstWrite = cache.write(metadata(accepted = 1)) { it.write(first); true }
        assertTrue(firstWrite.imageSaved && firstWrite.metadataSaved)
        val secondWrite = cache.write(metadata(accepted = 2)) { it.write(second); true }
        assertTrue(secondWrite.imageSaved && secondWrite.metadataSaved)
        assertTrue(secondWrite.failures.isEmpty())
        assertArrayEquals(second, File(directory, "last-scan.png").readBytes())
        val statistics = File(directory, "last-scan.json").readText()
        assertTrue(statistics.contains("\"accepted\": 2"))
        assertTrue(statistics.contains("\"capture_interval_ms\": 100"))
        assertTrue(statistics.contains("\"image_sha256\": \"${sha256(second)}\""))
        assertEquals(setOf("last-scan.png", "last-scan.json"), directory.list()!!.toSet())
    }

    @Test fun interruptedPngEncodingLeavesThePreviousCompletedImageAndStatisticsIntact() {
        val directory = temporary.newFolder()
        val cache = LatestScanCache(directory)
        val completedImage = byteArrayOf(1, 2, 3)
        cache.write(metadata(accepted = 1)) { it.write(completedImage); true }
        val completedStatistics = File(directory, "last-scan.json").readText()
        val failed = cache.write(metadata(accepted = 2)) {
            it.write(byteArrayOf(9))
            throw IOException("Test interrupted encoder")
        }
        assertFalse(failed.imageSaved)
        assertFalse(failed.metadataSaved)
        assertFalse(failed.failures.isEmpty())
        assertArrayEquals(completedImage, File(directory, "last-scan.png").readBytes())
        assertEquals(completedStatistics, File(directory, "last-scan.json").readText())
        assertEquals(setOf("last-scan.png", "last-scan.json"), directory.list()!!.toSet())
    }

    @Test fun jsonFailureCannotReuseOldStatisticsEvenWhenTheImageHashIsUnchanged() {
        val directory = temporary.newFolder()
        val cache = LatestScanCache(directory)
        val unchangedImage = byteArrayOf(1, 2, 3)
        cache.write(metadata(accepted = 1)) { it.write(unchangedImage); true }
        // An unusable staging path is a real I/O failure, independent of PNG encoding.
        assertTrue(File(directory, "last-scan.json.tmp").mkdir())
        val failedStatistics = cache.write(metadata(accepted = 2)) { it.write(unchangedImage); true }
        assertTrue(failedStatistics.imageSaved)
        assertFalse(failedStatistics.metadataSaved)
        assertFalse(failedStatistics.failures.isEmpty())
        assertArrayEquals(unchangedImage, File(directory, "last-scan.png").readBytes())
        assertFalse(File(directory, "last-scan.json").exists())
        assertEquals(setOf("last-scan.png"), directory.list()!!.toSet())
    }

    private fun metadata(accepted: Int) = ScanCaptureMetadata(3, 1, 1,
        received = 50, processed = 3, accepted = accepted, elapsedMillis = 1000,
        captureIntervalMillis = 100, admitted = 5, extractCount = 3, reusedRejectedCount = 1)

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
}
