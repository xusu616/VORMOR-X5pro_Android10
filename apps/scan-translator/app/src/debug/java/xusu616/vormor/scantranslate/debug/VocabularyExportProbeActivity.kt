package xusu616.vormor.scantranslate.debug

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.database.Cursor
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.widget.TextView
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.StringWriter
import java.io.Writer
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Executors
import xusu616.vormor.scantranslate.vocab.ImportedQuestion
import xusu616.vormor.scantranslate.vocab.ImportedWord
import xusu616.vormor.scantranslate.vocab.ReviewRating
import xusu616.vormor.scantranslate.vocab.ReviewSaveStatus
import xusu616.vormor.scantranslate.vocab.VocabStore
import xusu616.vormor.scantranslate.vocab.VocabularyExportFiles
import xusu616.vormor.scantranslate.vocab.VocabularyExportScope
import xusu616.vormor.scantranslate.vocab.VocabularyImportParser

/** Every database, cache directory and public MediaStore row belongs exclusively to this run. */
class VocabularyExportProbeActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private var phase = "start"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        check(packageName == "xusu616.vormor.scantranslate.validation") {
            "Vocabulary export probe only runs in the isolated validation package"
        }
        val output = TextView(this).apply { text = "独立词典导出回归…"; textSize = 15f }
        setContentView(output)
        worker.execute {
            val report = try {
                runProbe()
            } catch (failure: Exception) {
                JSONObject().put("ok", false).put("failedPhase", phase)
                    .put("error", failure.javaClass.simpleName)
            }
            Log.d("VocabularyExportProbe", report.toString())
            runOnUiThread { if (!isDestroyed) output.text = report.toString(2) }
        }
    }

    private fun runProbe(): JSONObject {
        val runId = UUID.randomUUID().toString()
        val databaseName = "export-probe-$runId.db"
        val base = applicationContext
        val databaseFile = base.getDatabasePath(databaseName)
        val cacheParent = File(base.cacheDir, "vocabulary-export")
        val ownedCache = File(cacheParent, "probe-$runId")
        var store: VocabStore? = null
        var publicUri: Uri? = null
        var databaseOwned = false
        var cacheOwned = false
        var probeFailure: Exception? = null
        val report = JSONObject().put("scope", "exclusive_validation_database_and_owned_files")
        try {
            phase = "create_exclusive_resources"
            val databaseParent = checkNotNull(databaseFile.parentFile)
            check(databaseParent.isDirectory || databaseParent.mkdirs())
            check(databaseFile.createNewFile())
            databaseOwned = true
            check(!ownedCache.exists() && ownedCache.mkdirs())
            cacheOwned = true
            val isolated = ProbeContext(base, databaseName, ownedCache)
            report.put("file_providers", verifyProviderIsolation(base, runId))
            phase = "empty_prepare"
            val dictionary = VocabStore(isolated).also { store = it }
            val files = VocabularyExportFiles(isolated)
            val emptyBefore = dictionarySnapshot(dictionary.readableDatabase)
            val empty = files.prepare(VocabularyExportScope.REVIEWED) {
                dictionary.exportTo(it, VocabularyExportScope.REVIEWED)
            }
            check(empty == null)
            check(ownedCache.walkTopDown().none { it.isFile })
            check(emptyBefore == dictionarySnapshot(dictionary.readableDatabase))
            report.put("zero_words_returns_null_without_shared_file", true)

            phase = "seed_exclusive_database"
            dictionary.add("Fresh", "尚未复习", 1000)
            dictionary.add("Blank", "", 1000)
            val reviewed = dictionary.add("Reviewed", "第一行\n第二行\t\"中文😀\"", 1000).entry
            val forgotten = dictionary.add("Forgotten", "忘记过", 1000).entry
            check(dictionary.saveStudyReview(reviewed.id, ReviewRating.GOOD, 0, 2000).status == ReviewSaveStatus.APPLIED)
            check(dictionary.saveStudyReview(forgotten.id, ReviewRating.AGAIN, 0, 2000).status == ReviewSaveStatus.APPLIED)
            val source = dictionary.importWords(listOf(ImportedWord("Disabled", "已禁用词库中的复习词",
                listOf(ImportedQuestion("synthetic question", listOf("a", "b"), 0, "synthetic explanation")))),
                "exclusive-export-probe-source", 1000, enableLibrary = true)
            val disabled = dictionary.all().single { it.word == "Disabled" }
            check(dictionary.saveStudyReview(disabled.id, ReviewRating.GOOD, 0, 2000).status == ReviewSaveStatus.APPLIED)
            dictionary.setLibraryEnabled(source.libraryId, false)
            check(dictionary.libraries().single { it.id == source.libraryId }.enabled.not())
            val baseline = dictionarySnapshot(dictionary.readableDatabase)
            val counts = JSONObject()

            phase = "reviewed_forgotten_all_filters"
            val expected = mapOf(
                VocabularyExportScope.REVIEWED to listOf("Disabled", "Forgotten", "Reviewed"),
                VocabularyExportScope.FORGOTTEN to listOf("Forgotten"),
                VocabularyExportScope.ALL to listOf("Blank", "Disabled", "Forgotten", "Fresh", "Reviewed")
            )
            for ((scope, expectedWords) in expected) {
                val writer = StringWriter()
                val count = dictionary.exportTo(writer, scope)
                val parsed = VocabularyImportParser.parse(
                    ByteArrayInputStream(writer.toString().toByteArray(Charsets.UTF_8)), "probe-${scope.name}.txt"
                )
                check(count == expectedWords.size && parsed.words.map { it.word } == expectedWords)
                if (scope != VocabularyExportScope.FORGOTTEN) {
                    check(parsed.words.single { it.word == "Reviewed" }.meaning == "第一行 第二行 \"中文😀\"")
                }
                if (scope == VocabularyExportScope.ALL) {
                    check(parsed.words.single { it.word == "Blank" }.meaning.isEmpty())
                }
                check(baseline == dictionarySnapshot(dictionary.readableDatabase))
                counts.put(scope.name, count)
            }
            report.put("filters", counts).put("disabled_sources_and_future_due_words_are_exportable", true)
                .put("utf8_txt_roundtrip", true).put("multiline_meaning_flattens_without_database_change", true)
                .put("empty_meaning_included", true)

            phase = "failing_writer"
            val failureWriter = FailingWriter()
            var propagated = false
            try {
                dictionary.exportTo(failureWriter, VocabularyExportScope.ALL)
            } catch (_: IOException) {
                propagated = true
            }
            check(propagated && failureWriter.writeCalls == 2 && !failureWriter.closed)
            check(baseline == dictionarySnapshot(dictionary.readableDatabase))
            val filesBeforeFailure = ownedCache.walkTopDown().filter { it.isFile }.map { it.name }.toSet()
            var partialFailurePropagated = false
            try {
                files.prepare(VocabularyExportScope.ALL) { writer ->
                    writer.write("owned partial test")
                    throw IOException("synthetic file write failure")
                }
            } catch (_: IOException) {
                partialFailurePropagated = true
            }
            check(partialFailurePropagated)
            check(ownedCache.walkTopDown().filter { it.isFile }.map { it.name }.toSet() == filesBeforeFailure)
            check(baseline == dictionarySnapshot(dictionary.readableDatabase))
            report.put("writer_failure_propagates_without_database_change", true)
                .put("partial_prepare_removes_only_its_file", true)

            phase = "content_uri_and_read_grant"
            val prepared = checkNotNull(files.prepare(VocabularyExportScope.ALL) {
                dictionary.exportTo(it, VocabularyExportScope.ALL)
            })
            check(prepared.wordCount == 5 && prepared.file.canonicalPath.startsWith(ownedCache.canonicalPath + File.separator))
            val bytes = prepared.file.readBytes()
            val decoded = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
            check(decoded.contains("中文😀") && decoded.startsWith("word\tmeaning\n"))
            val send = files.shareIntent(prepared)
            @Suppress("DEPRECATION") // The validation device runs Android 10.
            val shareUri = checkNotNull(send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            check(send.action == Intent.ACTION_SEND && send.type == "text/plain")
            check(shareUri.scheme == "content" && shareUri.authority == "$packageName.vocabularyexport")
            check(send.clipData?.itemCount == 1 && send.clipData!!.getItemAt(0).uri == shareUri)
            check(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
            check(send.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION == 0)
            check(base.contentResolver.openInputStream(shareUri)!!.use { it.readBytes() }.contentEquals(bytes))
            report.put("share_content_uri", true).put("share_clipdata_and_read_grant", true)

            phase = "downloads_roundtrip"
            val createdUri = files.saveToDownloads(prepared)
            publicUri = createdUri
            check(createdUri.scheme == "content" && createdUri.authority == "media")
            check(base.contentResolver.openInputStream(createdUri)!!.use { it.readBytes() }.contentEquals(bytes))
            base.contentResolver.query(createdUri, arrayOf(MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.IS_PENDING),
                null, null, null)!!.use { cursor ->
                check(cursor.moveToFirst())
                check(cursor.getString(0) == prepared.file.name && cursor.getInt(1) == 0)
            }
            check(!prepared.file.exists())
            check(baseline == dictionarySnapshot(dictionary.readableDatabase))
            check(base.contentResolver.delete(createdUri, null, null) == 1)
            publicUri = null
            base.contentResolver.query(createdUri, arrayOf(MediaStore.Downloads._ID), null, null, null)?.use {
                check(!it.moveToFirst())
            }
            report.put("downloads_utf8_bytes_verified", true).put("owned_public_row_deleted", true)
                .put("all_database_fields_unchanged", true)
                .put("database_snapshot_sha256", sha256(baseline.toByteArray(Charsets.UTF_8)))
        } catch (failure: Exception) {
            probeFailure = failure
            throw failure
        } finally {
            if (probeFailure == null) phase = "cleanup"
            try {
                try {
                    publicUri?.let { check(base.contentResolver.delete(it, null, null) == 1) }
                } finally {
                    try {
                        store?.close()
                    } finally {
                        try {
                            if (databaseOwned) check(base.deleteDatabase(databaseName))
                        } finally {
                            if (cacheOwned) {
                                check(ownedCache.canonicalFile.parentFile == cacheParent.canonicalFile)
                                check(ownedCache.deleteRecursively())
                            }
                        }
                    }
                }
            } catch (cleanupFailure: Exception) {
                val originalFailure = probeFailure
                if (originalFailure == null) throw cleanupFailure
                originalFailure.addSuppressed(cleanupFailure)
            }
        }
        report.put("owned_cache_and_database_deleted", true)
        return report.put("ok", true)
    }

    private fun verifyProviderIsolation(base: Context, runId: String): JSONObject {
        val fixtures = listOf(
            ProviderFixture("imageinput", File(base.cacheDir, "image-input"), "probe.png", "image/png"),
            ProviderFixture("updatefiles", File(base.cacheDir, "update-downloads"), "probe.apk", "application/vnd.android.package-archive"),
            ProviderFixture("vocabularyexport", File(base.cacheDir, "vocabulary-export"), "probe.txt", "text/plain")
        )
        val owned = ArrayList<Pair<ProviderFixture, File>>()
        var probeFailure: Exception? = null
        try {
            phase = "create_provider_fixtures"
            for (fixture in fixtures) {
                val directory = File(fixture.root, "provider-probe-$runId")
                check(!directory.exists() && directory.mkdirs())
                owned.add(fixture to directory)
                val file = File(directory, fixture.fileName)
                check(file.createNewFile())
                file.writeBytes(providerBytes(fixture))
            }
            val result = JSONObject()
            for ((fixture, directory) in owned) {
                phase = "provider_${fixture.authoritySuffix}"
                val authority = "${base.packageName}.${fixture.authoritySuffix}"
                val uri = FileProvider.getUriForFile(base, authority, File(directory, fixture.fileName))
                check(uri.scheme == "content" && uri.authority == authority)
                check(base.contentResolver.getType(uri) == fixture.mimeType)
                check(checkNotNull(base.contentResolver.openInputStream(uri)).use { it.readBytes() }
                    .contentEquals(providerBytes(fixture)))
                var rejectedRoots = 0
                for ((other, otherDirectory) in owned) {
                    if (other == fixture) continue
                    var rejected = false
                    try {
                        FileProvider.getUriForFile(base, authority, File(otherDirectory, other.fileName))
                    } catch (_: IllegalArgumentException) {
                        rejected = true
                    }
                    check(rejected)
                    rejectedRoots++
                }
                check(rejectedRoots == 2)
                result.put(fixture.authoritySuffix, JSONObject().put("mime_type", fixture.mimeType)
                    .put("bytes_match", true).put("other_roots_rejected", rejectedRoots))
            }
            return result.put("owned_fixture_cleanup", true)
        } catch (failure: Exception) {
            probeFailure = failure
            throw failure
        } finally {
            var cleanupFailure: Exception? = null
            for ((fixture, directory) in owned.asReversed()) {
                try {
                    check(directory.name == "provider-probe-$runId")
                    check(directory.canonicalFile.parentFile == fixture.root.canonicalFile)
                    check(directory.deleteRecursively())
                } catch (failure: Exception) {
                    val previous = cleanupFailure
                    if (previous == null) cleanupFailure = failure else previous.addSuppressed(failure)
                }
            }
            cleanupFailure?.let { failure ->
                val original = probeFailure
                if (original == null) throw failure else original.addSuppressed(failure)
            }
        }
    }

    private fun providerBytes(fixture: ProviderFixture): ByteArray =
        "exclusive-${fixture.authoritySuffix}-fixture\n字节校验😀\n".toByteArray(Charsets.UTF_8)

    private data class ProviderFixture(val authoritySuffix: String, val root: File, val fileName: String, val mimeType: String)

    private fun dictionarySnapshot(db: SQLiteDatabase): String {
        val tables = db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' ORDER BY name", null).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }
        val rows = JSONObject().put("schemaVersion", db.version)
        for (table in tables) {
            check(table.matches(Regex("[a-zA-Z0-9_]+")))
            val contents = JSONArray()
            db.rawQuery("SELECT * FROM \"$table\" ORDER BY rowid", null).use { cursor ->
                val columns = JSONArray()
                cursor.columnNames.forEach { columns.put(it) }
                contents.put(columns)
                while (cursor.moveToNext()) {
                    val row = JSONArray()
                    for (index in 0 until cursor.columnCount) {
                        row.put(when (cursor.getType(index)) {
                            Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
                            Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index)
                            Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(index)
                            Cursor.FIELD_TYPE_STRING -> cursor.getString(index)
                            Cursor.FIELD_TYPE_BLOB -> Base64.getEncoder().encodeToString(cursor.getBlob(index))
                            else -> error("Unexpected SQLite value type")
                        })
                    }
                    contents.put(row)
                }
            }
            rows.put(table, contents)
        }
        return rows.toString()
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }

    override fun onDestroy() { worker.shutdown(); super.onDestroy() }

    private class FailingWriter : Writer() {
        var writeCalls = 0
        var closed = false
        override fun write(buffer: CharArray, offset: Int, length: Int) {
            writeCalls++
            if (writeCalls == 2) throw IOException("synthetic writer failure after header")
        }
        override fun flush() = Unit
        override fun close() { closed = true }
    }

    private class ProbeContext(base: Context, private val databaseName: String, private val ownedCache: File) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getCacheDir(): File = ownedCache
        private fun redirect(requested: String): String { check(requested == "vocabulary.db"); return databaseName }
        override fun getDatabasePath(name: String): File = super.getDatabasePath(redirect(name))
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase =
            super.openOrCreateDatabase(redirect(name), mode, factory)
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, handler: DatabaseErrorHandler?): SQLiteDatabase =
            super.openOrCreateDatabase(redirect(name), mode, factory, handler)
    }
}
