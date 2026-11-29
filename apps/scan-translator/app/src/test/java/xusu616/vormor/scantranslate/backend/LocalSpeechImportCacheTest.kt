package xusu616.vormor.scantranslate.backend

import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSpeechImportCacheTest {
    @Test fun closingOldOwnerDoesNotRemoveAnotherOwnersStagingOrCurrentModel() {
        val root = Files.createTempDirectory("tts-import-test-").toFile()
        val oldOwner = LocalSpeechImportCache(root)
        val newOwner = LocalSpeechImportCache(root)
        val oldModel = File(oldOwner.directory, "current-vits/model.onnx")
        val newModel = File(newOwner.directory, "current-vits/model.onnx")
        val newStaging = File(newOwner.directory, ".import-${UUID.randomUUID()}/model.onnx")
        try {
            assertTrue(oldModel.parentFile!!.mkdirs())
            assertTrue(newModel.parentFile!!.mkdirs())
            assertTrue(newStaging.parentFile!!.mkdirs())
            oldModel.writeText("old model"); newModel.writeText("new model"); newStaging.writeText("new import still running")

            assertTrue(oldOwner.deleteOwnedDirectory())

            assertFalse(oldOwner.directory.exists())
            assertEquals("new model", newModel.readText())
            assertEquals("new import still running", newStaging.readText())
        } finally {
            oldOwner.deleteOwnedDirectory(); newOwner.deleteOwnedDirectory(); root.delete()
        }
    }

    @Test fun closingImportCacheKeepsTheInstalledSourceModel() {
        val root = Files.createTempDirectory("tts-import-test-").toFile()
        val owner = LocalSpeechImportCache(root)
        val installed = File(root, "default-vits/model.onnx")
        val imported = File(owner.directory, "current-vits/model.onnx")
        try {
            assertTrue(installed.parentFile!!.mkdirs())
            assertTrue(imported.parentFile!!.mkdirs())
            installed.writeText("original source"); imported.writeText("our copy")

            assertTrue(owner.deleteOwnedDirectory())

            assertEquals("original source", installed.readText())
            assertFalse(owner.directory.exists())
        } finally {
            owner.deleteOwnedDirectory(); installed.delete(); installed.parentFile!!.delete(); root.delete()
        }
    }
}
