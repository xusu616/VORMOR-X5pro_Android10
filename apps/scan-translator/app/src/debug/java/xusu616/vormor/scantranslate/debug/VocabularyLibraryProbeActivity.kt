package xusu616.vormor.scantranslate.debug

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.util.Log
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import xusu616.vormor.scantranslate.vocab.ImportedQuestion
import xusu616.vormor.scantranslate.vocab.ImportedWord
import xusu616.vormor.scantranslate.vocab.VocabEntry
import xusu616.vormor.scantranslate.vocab.VocabImportValidation
import xusu616.vormor.scantranslate.vocab.VocabStore
import xusu616.vormor.scantranslate.vocab.ReviewRating
import xusu616.vormor.scantranslate.vocab.ReviewSaveStatus

/** Uses only an exclusively created database, including upgrade and source-selection checks. */
class VocabularyLibraryProbeActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        check(packageName.endsWith(".validation")) { "词库回归只允许独立测试包" }
        val output = TextView(this).apply { text = "独立词库启用回归…"; textSize = 15f }
        setContentView(output)
        worker.execute {
            val report = try { runProbe() } catch (failure: Exception) {
                JSONObject().put("ok", false).put("error", failure.javaClass.simpleName).put("message", failure.message)
            }
            Log.d("VocabularyLibraryProbe", report.toString())
            runOnUiThread { if (!isDestroyed) output.text = report.toString(2) }
        }
    }

    private fun runProbe(): JSONObject {
        val name = "library-probe-${UUID.randomUUID()}.db"
        val base = applicationContext
        val isolated = ProbeContext(base, name)
        val file = base.getDatabasePath(name)
        check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
        check(file.createNewFile())
        var store: VocabStore? = null
        try {
            val q = ImportedQuestion("old-question", listOf("a", "b"), 0, "old explanation")
            isolated.openOrCreateDatabase("vocabulary.db", Context.MODE_PRIVATE, null).use { db ->
                db.execSQL("""
                    CREATE TABLE vocabulary (_id INTEGER PRIMARY KEY AUTOINCREMENT, word TEXT NOT NULL,
                        word_key TEXT NOT NULL UNIQUE, meaning TEXT NOT NULL, created_at INTEGER NOT NULL,
                        due_at INTEGER NOT NULL, interval_days INTEGER NOT NULL, review_count INTEGER NOT NULL,
                        lapse_count INTEGER NOT NULL)
                """.trimIndent())
                db.execSQL("CREATE INDEX vocabulary_due ON vocabulary(due_at,created_at,_id)")
                db.execSQL("""
                    CREATE TABLE vocabulary_questions (_id INTEGER PRIMARY KEY AUTOINCREMENT,
                        vocabulary_id INTEGER NOT NULL REFERENCES vocabulary(_id) ON DELETE CASCADE,
                        question_hash TEXT NOT NULL, prompt TEXT NOT NULL, choices_json TEXT NOT NULL,
                        answer_index INTEGER NOT NULL, explanation TEXT NOT NULL, source_title TEXT NOT NULL,
                        created_at INTEGER NOT NULL, UNIQUE(vocabulary_id,question_hash))
                """.trimIndent())
                db.execSQL("INSERT INTO vocabulary VALUES(7,'Keep','keep','原释义',100,1,7,4,2)")
                db.execSQL("INSERT INTO vocabulary VALUES(8,'Old','old','旧未分类',100,1,0,0,0)")
                db.execSQL("INSERT INTO vocabulary_questions VALUES(9,7,?,?,?,?,?,?,1234)", arrayOf<Any>(
                    VocabImportValidation.questionHash(q), q.prompt, JSONArray(q.choices).toString(), q.answerIndex, q.explanation, "初中"))
                db.version = 2
            }
            val expected = VocabEntry(7, "Keep", "原释义", 100, 1, 7, 4, 2)
            val migrated = VocabStore(isolated).also { store = it }
            check(migrated.writableDatabase.version == 3 && migrated.get(7) == expected)
            val knownSource = migrated.libraries().single { it.kind == "legacy_source" }
            val legacy = migrated.libraries().single { it.kind == "legacy" }
            check(legacy.wordCount == 2 && legacy.questionCount == 0)
            check(knownSource.wordCount == 1 && knownSource.questionCount == 1)
            migrated.setLibraryEnabled(knownSource.id, false)
            check(migrated.quizReviewItems(nowMs = 10000).isEmpty()) // Unknown words cannot re-enable a known disabled question.
            migrated.setLibraryEnabled(knownSource.id, true)
            check(migrated.quizReviewItems(nowMs = 10000).single().question.id == 9L)
            val first = migrated.importWords(listOf(ImportedWord("Keep", "不得覆盖", listOf(q))), "初中", 500, enableLibrary = true)
            check(first.addedWords == 0 && first.duplicateQuestions == 1 && migrated.get(7) == expected)
            check(migrated.libraries().none { it.kind == "legacy_source" })
            val otherQ = q.copy(prompt = "high-school-only")
            val second = migrated.importWords(listOf(ImportedWord("Keep", "另一个释义", listOf(otherQ)), ImportedWord("New", "新词")),
                "高中", 600, enableLibrary = false)
            migrated.setLibraryEnabled(legacy.id, false)
            check(migrated.due(10000).map { it.id } == listOf(7L))
            check(migrated.quizReviewItems(nowMs = 10000).single().question.prompt == q.prompt)
            migrated.setLibraryEnabled(first.libraryId, false)
            check(migrated.due(10000).isEmpty() && migrated.quizReviewItems(nowMs = 10000).isEmpty())
            val staleStudy = migrated.saveStudyReview(7, ReviewRating.GOOD, expected.reviewCount, 10000)
            check(staleStudy.status == ReviewSaveStatus.SOURCE_DISABLED && migrated.get(7) == expected)
            val emptyStudy = migrated.studySourceSnapshot(10000)
            check(emptyStudy.entries.isEmpty() && emptyStudy.selectionVersion == migrated.librarySelectionVersion())
            migrated.setLibraryEnabled(second.libraryId, true)
            check(migrated.due(10000).map { it.word }.toSet() == setOf("Keep", "New"))
            val secondItems = migrated.quizReviewItems(nowMs = 10000)
            check(secondItems.single().question.prompt == otherQ.prompt)
            check(migrated.quizItemsByQuestionIds(listOf(9)).isEmpty())
            val staleQuiz = migrated.saveQuizAnswer(7, 9, ReviewRating.GOOD, expected.reviewCount, 10000)
            check(staleQuiz.status == ReviewSaveStatus.SOURCE_DISABLED && migrated.get(7) == expected)
            // A different active source for the same word must not permit the old disabled question to grade.
            val restoredSources = migrated.quizSourceSnapshot(restoredQuestionIds = listOf(9), nowMs = 10000)
            check(restoredSources.items.isEmpty() && restoredSources.selectionVersion == migrated.librarySelectionVersion())
            migrated.setLibraryEnabled(first.libraryId, true)
            val both = migrated.quizReviewItems(nowMs = 10000)
            check(both.size == 1) // An overlapping word is graded once, despite two active sources.
            check(migrated.get(7) == expected && migrated.questions(7).size == 2)
            val manual = migrated.add("Keep", "仍不覆盖", 700)
            migrated.setLibraryEnabled(first.libraryId, false); migrated.setLibraryEnabled(second.libraryId, false)
            check(migrated.due(10000).single().id == manual.entry.id)
            check(migrated.quizReviewItems(nowMs = 10000).isEmpty()) // Manual membership does not enable imported questions.
            val beforeLibraries = migrated.libraries()
            migrated.writableDatabase.execSQL("""
                CREATE TRIGGER probe_abort BEFORE INSERT ON vocabulary_questions WHEN NEW.prompt='forced-abort'
                BEGIN SELECT RAISE(ABORT,'probe rollback'); END
            """.trimIndent())
            var rolledBack = false
            try {
                migrated.importWords(listOf(ImportedWord("Rollback", "rollback", listOf(q.copy(prompt = "forced-abort")))), "失败库")
            } catch (_: android.database.sqlite.SQLiteException) { rolledBack = true }
            check(rolledBack && migrated.libraries() == beforeLibraries && migrated.all().none { it.word == "Rollback" })
            val selection = migrated.librarySelectionVersion()
            migrated.close(); store = null
            val reopened = VocabStore(isolated).also { store = it }
            check(reopened.get(7) == expected && reopened.librarySelectionVersion() == selection)
            return JSONObject().put("ok", true).put("migration_v2_preserves_all_fields", true)
                .put("known_source_disable_excludes_questions", true).put("exact_file_relink", true)
                .put("overlapping_membership", true).put("source_specific_questions", true)
                .put("disabled_all_is_empty", true).put("manual_membership", true)
                .put("stale_disabled_study_grade_not_written", true).put("stale_disabled_exact_quiz_grade_not_written", true)
                .put("source_queue_snapshot", true)
                .put("transaction_rollback", true).put("reopen_persistence", true)
                .put("scope", "exclusive_validation_database")
        } finally { try { store?.close() } finally { check(base.deleteDatabase(name)) } }
    }

    override fun onDestroy() { worker.shutdown(); super.onDestroy() }

    private class ProbeContext(base: Context, private val name: String) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        private fun redirect(requested: String): String { check(requested == "vocabulary.db"); return name }
        override fun getDatabasePath(name: String): File = super.getDatabasePath(redirect(name))
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase =
            super.openOrCreateDatabase(redirect(name), mode, factory)
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, handler: DatabaseErrorHandler?): SQLiteDatabase =
            super.openOrCreateDatabase(redirect(name), mode, factory, handler)
    }
}
