package xusu616.vormor.scantranslate.backend

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

/** SAF copies belong to one model owner; they never share staging/current directories. */
internal class LocalSpeechImportCache(private val root: File) {
    val directory = File(root, "session-${UUID.randomUUID()}")

    /** Delete only this generated tree, without following links or touching the source model. */
    fun deleteOwnedDirectory(): Boolean {
        val path = directory.toPath().toAbsolutePath().normalize()
        check(path.parent == root.toPath().toAbsolutePath().normalize())
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return true
        return try {
            Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    Files.delete(file)
                    return FileVisitResult.CONTINUE
                }
                override fun postVisitDirectory(dir: Path, failure: IOException?): FileVisitResult {
                    if (failure != null) throw failure
                    Files.delete(dir)
                    return FileVisitResult.CONTINUE
                }
            })
            true
        } catch (_: IOException) {
            // Storage may have been removed during cancellation; retain inaccessible cache files.
            false
        } catch (_: SecurityException) {
            // Lost mount permissions also leave this cache for later filesystem cleanup.
            false
        }
    }
}
