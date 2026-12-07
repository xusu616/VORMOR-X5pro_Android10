package xusu616.vormor.scantranslate.vocab

import xusu616.vormor.scantranslate.AppLog
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class PreparedVocabularyExport(val file: File, val wordCount: Int)

/** Files contain only the selected words and meanings, never application preferences. */
class VocabularyExportFiles(context: Context) {
    private val application = context.applicationContext

    fun prepare(scope: VocabularyExportScope, writeWords: (Writer) -> Int): PreparedVocabularyExport? {
        val directory = File(application.cacheDir, "vocabulary-export")
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("无法创建导出目录")
        val timestamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
        val file = File(directory, "译笔-${scope.label}-$timestamp-${UUID.randomUUID().toString().take(8)}.txt")
        var prepared = false
        try {
            val count = file.outputStream().bufferedWriter(Charsets.UTF_8).use(writeWords)
            if (count == 0) return null
            prepared = true
            return PreparedVocabularyExport(file, count)
        } finally {
            if (!prepared) discard(file)
        }
    }

    fun saveToDownloads(export: PreparedVocabularyExport): Uri {
        val resolver = application.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, export.file.name)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        var pending: Uri? = null
        try {
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("下载目录无法创建文件")
            pending = uri
            val output = resolver.openOutputStream(uri, "w")
                ?: throw IOException("下载目录无法打开文件")
            output.use { destination -> export.file.inputStream().use { it.copyTo(destination) } }
            val published = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            if (resolver.update(uri, published, null, null) != 1) throw IOException("下载文件无法完成保存")
            return uri
        } catch (failure: IOException) {
            pending?.let { removePending(it, failure) }
            throw failure
        } catch (failure: SecurityException) {
            pending?.let { removePending(it, failure) }
            throw failure
        } catch (failure: SQLiteException) {
            val storageFailure = IOException("下载目录读写失败", failure)
            pending?.let { removePending(it, storageFailure) }
            throw storageFailure
        } finally {
            discard(export.file)
        }
    }

    fun shareIntent(export: PreparedVocabularyExport): Intent {
        val uri = FileProvider.getUriForFile(application, "${application.packageName}.vocabularyexport", export.file)
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(export.file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun removePending(uri: Uri, failure: Exception) {
        try {
            application.contentResolver.delete(uri, null, null)
        } catch (cleanupFailure: SecurityException) {
            failure.addSuppressed(cleanupFailure)
        } catch (cleanupFailure: SQLiteException) {
            failure.addSuppressed(cleanupFailure)
        }
    }

    private fun discard(file: File) {
        if (!file.delete() && file.exists()) AppLog.w("VocabularyExport") { "Unable to remove an owned export cache file" }
    }
}
