package xusu616.vormor.scantranslate.debug

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.os.Bundle
import android.util.Log
import android.widget.TextView
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import xusu616.vormor.scantranslate.vocab.ImportedQuestion
import xusu616.vormor.scantranslate.vocab.ImportedWord
import xusu616.vormor.scantranslate.vocab.ReviewRating
import xusu616.vormor.scantranslate.vocab.VocabEntry
import xusu616.vormor.scantranslate.vocab.VocabStore

/** Every database operation is redirected to an exclusively created probe-only filename. */
class QuizStoreProbeActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val output = TextView(this).apply { text = "独立数据库迁移探针运行中…"; textSize = 16f }
        setContentView(output)
        worker.execute {
            val result = try {
                runProbe()
            } catch (failure: Exception) {
                JSONObject().put("ok", false).put("error", failure.javaClass.simpleName).put("message", failure.message)
            }
            Log.d("QuizStoreProbe", result.toString())
            runOnUiThread { if (!isDestroyed) output.text = result.toString(2) }
        }
    }

    private fun runProbe(): JSONObject {
        val isolatedName = "quiz-store-probe-${UUID.randomUUID()}.db"
        val base = applicationContext
        val isolated = ProbeDatabaseContext(base, isolatedName)
        val file = base.getDatabasePath(isolatedName)
        check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
        check(file.createNewFile()) { "探针数据库必须为本次独占的新文件" }
        var store: VocabStore? = null
        try {
            isolated.openOrCreateDatabase("vocabulary.db", Context.MODE_PRIVATE, null).use { db ->
                db.execSQL("""
                    CREATE TABLE vocabulary (
                        _id INTEGER PRIMARY KEY AUTOINCREMENT,
                        word TEXT NOT NULL CHECK(length(trim(word)) > 0),
                        word_key TEXT NOT NULL UNIQUE,
                        meaning TEXT NOT NULL,
                        created_at INTEGER NOT NULL,
                        due_at INTEGER NOT NULL,
                        interval_days INTEGER NOT NULL DEFAULT 0 CHECK(interval_days BETWEEN 0 AND 365),
                        review_count INTEGER NOT NULL DEFAULT 0 CHECK(review_count >= 0),
                        lapse_count INTEGER NOT NULL DEFAULT 0 CHECK(lapse_count >= 0)
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX vocabulary_due ON vocabulary(due_at, created_at, _id)")
                db.execSQL("INSERT INTO vocabulary VALUES (7, 'Keep', 'keep', '原释义', 100, 9999, 7, 4, 2)")
                db.version = 1
            }
            val expected = VocabEntry(7, "Keep", "原释义", 100, 9999, 7, 4, 2)
            val migrated = VocabStore(isolated).also { store = it }
            check(migrated.writableDatabase.version == 3)
            check(migrated.get(7) == expected)
            check(migrated.questions(7).isEmpty())
            val question = ImportedQuestion("Which choice?", listOf("a", "b"), 1, "b is correct")
            val batch = listOf(
                ImportedWord(" keep ", "不得覆盖", listOf(question)),
                ImportedWord("new", "新增释义", listOf(question.copy(prompt = "New question?")))
            )
            val first = migrated.importWords(batch, "隔离题库", 1234)
            check(first.addedWords == 1 && first.retainedWords == 1 && first.addedQuestions == 2)
            check(migrated.get(7) == expected)
            val second = migrated.importWords(batch, "另一个标题", 5678)
            check(second.addedWords == 0 && second.retainedWords == 2 && second.duplicateQuestions == 2)
            check(migrated.get(7) == expected)
            val rowsBefore = migrated.all()
            val questionRowsBefore = migrated.writableDatabase.rawQuery("SELECT COUNT(*) FROM vocabulary_questions", null).use {
                check(it.moveToFirst()); it.getInt(0)
            }
            var invalidRejected = false
            try {
                migrated.importWords(listOf(ImportedWord("should-not-exist", ""),
                    ImportedWord("invalid", "", listOf(question.copy(answerIndex = 9)))), "校验回滚")
            } catch (_: IllegalArgumentException) { invalidRejected = true }
            check(invalidRejected && migrated.all() == rowsBefore)

            migrated.writableDatabase.execSQL("""
                CREATE TRIGGER probe_force_failure BEFORE INSERT ON vocabulary_questions
                WHEN NEW.prompt = 'probe-forced-abort'
                BEGIN SELECT RAISE(ABORT, 'probe rollback'); END
            """.trimIndent())
            var sqlRejected = false
            try {
                migrated.importWords(listOf(
                    ImportedWord("before-failure", "", listOf(question)),
                    ImportedWord("on-failure", "", listOf(question.copy(prompt = "probe-forced-abort")))
                ), "事务回滚")
            } catch (_: SQLiteException) { sqlRejected = true }
            check(sqlRejected && migrated.all() == rowsBefore)
            migrated.writableDatabase.rawQuery("SELECT COUNT(*) FROM vocabulary_questions", null).use {
                check(it.moveToFirst() && it.getInt(0) == questionRowsBefore)
            }
            check(migrated.questions(7).size == 1)
            migrated.writableDatabase.execSQL("DROP TRIGGER probe_force_failure")

            val graded = migrated.saveQuizReview(7, ReviewRating.GOOD, 4, 99999)
            check(graded?.applied == true && graded.entry.reviewCount == 5)
            val duplicateGrade = migrated.saveQuizReview(7, ReviewRating.GOOD, 4, 100000)
            check(duplicateGrade?.applied == false && duplicateGrade.entry.reviewCount == 5)
            val newWord = migrated.all().single { it.word == "new" }
            check(migrated.delete(newWord.id))
            check(migrated.questions(newWord.id).isEmpty())
            val retainedAfterReview = migrated.get(7)
            migrated.close(); store = null
            val reopened = VocabStore(isolated).also { store = it }
            check(reopened.get(7) == retainedAfterReview && reopened.questions(7).size == 1)
            return JSONObject().put("ok", true).put("migration", "v1_to_v3_preserved")
                .put("batch_import", true).put("question_deduplication", true)
                .put("validation_no_write", true).put("sqlite_transaction_rollback", true)
                .put("duplicate_grade_blocked", true).put("foreign_key_cascade", true)
                .put("reopen_persistence", true).put("database_scope", "exclusive_probe_only")
        } finally {
            try {
                store?.close()
            } finally {
                check(base.deleteDatabase(isolatedName)) { "本次隔离探针数据库清理失败" }
            }
        }
    }

    override fun onDestroy() { worker.shutdown(); super.onDestroy() }

    private class ProbeDatabaseContext(base: Context, private val isolatedName: String) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this

        private fun redirect(name: String): String {
            check(name == "vocabulary.db") { "探针收到未授权的数据库名称" }
            return isolatedName
        }

        override fun getDatabasePath(name: String): File = super.getDatabasePath(redirect(name))
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase =
            super.openOrCreateDatabase(redirect(name), mode, factory)
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
            errorHandler: DatabaseErrorHandler?): SQLiteDatabase = super.openOrCreateDatabase(redirect(name), mode, factory, errorHandler)
        override fun deleteDatabase(name: String): Boolean = super.deleteDatabase(redirect(name))
    }
}
