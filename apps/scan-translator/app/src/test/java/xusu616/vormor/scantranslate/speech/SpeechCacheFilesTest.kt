package xusu616.vormor.scantranslate.speech

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechCacheFilesTest {
    @Test fun cancellingAnOldPlayerCannotDeleteTheNewPlayersOutput() {
        val root = Files.createTempDirectory("speech-cache-test-").toFile()
        val oldPlayer = SpeechCacheFiles(root)
        val newPlayer = SpeechCacheFiles(root)
        try {
            assertTrue(oldPlayer.directory.mkdir())
            assertTrue(newPlayer.directory.mkdir())
            oldPlayer.partial.writeText("old, cancelled speech")
            newPlayer.partial.writeText("new speech still being generated")
            newPlayer.audio.writeText("new completed speech")

            assertTrue(oldPlayer.deleteOwnedFiles())

            assertEquals("new speech still being generated", newPlayer.partial.readText())
            assertEquals("new completed speech", newPlayer.audio.readText())
        } finally {
            oldPlayer.deleteOwnedFiles(); newPlayer.deleteOwnedFiles(); root.delete()
        }
    }

    @Test fun closingAPlayerRemovesOnlyItsGeneratedFiles() {
        val root = Files.createTempDirectory("speech-cache-test-").toFile()
        val player = SpeechCacheFiles(root)
        val unrelated = java.io.File(root, "keep.txt")
        try {
            assertTrue(player.directory.mkdir())
            player.audio.writeText("audio"); player.partial.writeText("partial")
            unrelated.writeText("unrelated data")

            assertTrue(player.deleteOwnedFiles())

            assertFalse(player.directory.exists())
            assertEquals("unrelated data", unrelated.readText())
        } finally {
            player.deleteOwnedFiles(); unrelated.delete(); root.delete()
        }
    }
}
