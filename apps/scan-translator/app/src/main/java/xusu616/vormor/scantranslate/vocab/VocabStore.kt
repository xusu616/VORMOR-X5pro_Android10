package xusu616.vormor.scantranslate.vocab

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import java.util.Locale

class VocabStore(context: Context) : SQLiteOpenHelper(context.applicationContext, "vocabulary.db", null, 2) {
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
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
        createQuestions(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion == 1 && newVersion == 2) { "词库没有从 $oldVersion 到 $newVersion 的迁移实现" }
        createQuestions(db)
    }

    private fun createQuestions(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE vocabulary_questions (
                _id INTEGER PRIMARY KEY AUTOINCREMENT,
                vocabulary_id INTEGER NOT NULL REFERENCES vocabulary(_id) ON DELETE CASCADE,
                question_hash TEXT NOT NULL CHECK(length(question_hash) = 64),
                prompt TEXT NOT NULL CHECK(length(trim(prompt)) > 0),
                choices_json TEXT NOT NULL,
                answer_index INTEGER NOT NULL CHECK(answer_index >= 0),
                explanation TEXT NOT NULL,
                source_title TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                UNIQUE(vocabulary_id, question_hash)
            )
        """.trimIndent())
    }

    fun importWords(
        words: List<ImportedWord>,
        title: String,
        nowMs: Long = System.currentTimeMillis()
    ): VocabImportResult {
        val batch = VocabImportValidation.normalize(words, title)
        val db = writableDatabase
        var addedWords = 0
        var retainedWords = 0
        var addedQuestions = 0
        var duplicateQuestions = 0
        db.beginTransaction()
        try {
            for (imported in batch.words) {
                val key = VocabImportValidation.wordKey(imported.word)
                val existing = queryEntries(db, "word_key = ?", arrayOf(key)).firstOrNull()
                val wordId = if (existing != null) {
                    retainedWords++
                    existing.id
                } else {
                    val values = ContentValues().apply {
                        put("word", imported.word); put("word_key", key); put("meaning", imported.meaning)
                        put("created_at", nowMs); put("due_at", nowMs)
                        put("interval_days", 0); put("review_count", 0); put("lapse_count", 0)
                    }
                    addedWords++
                    db.insertOrThrow("vocabulary", null, values)
                }
                for (question in imported.questions) {
                    val hash = VocabImportValidation.questionHash(question)
                    val exists = db.query("vocabulary_questions", arrayOf("_id"),
                        "vocabulary_id = ? AND question_hash = ?", arrayOf(wordId.toString(), hash),
                        null, null, null).use { it.moveToFirst() }
                    if (exists) {
                        duplicateQuestions++
                    } else {
                        val values = ContentValues().apply {
                            put("vocabulary_id", wordId); put("question_hash", hash)
                            put("prompt", question.prompt); put("choices_json", JSONArray(question.choices).toString())
                            put("answer_index", question.answerIndex); put("explanation", question.explanation)
                            put("source_title", batch.title); put("created_at", nowMs)
                        }
                        db.insertOrThrow("vocabulary_questions", null, values)
                        addedQuestions++
                    }
                }
            }
            db.setTransactionSuccessful()
            return VocabImportResult(addedWords, retainedWords, addedQuestions, duplicateQuestions)
        } finally { db.endTransaction() }
    }

    fun add(word: String, meaning: String = "", nowMs: Long = System.currentTimeMillis()): AddVocabResult {
        val cleanWord = word.trim()
        val cleanMeaning = meaning.trim()
        require(cleanWord.isNotEmpty()) { "单词不能为空" }
        val wordKey = cleanWord.lowercase(Locale.ROOT)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existing = queryEntries(db, "word_key = ?", arrayOf(wordKey)).firstOrNull()
            val result = if (existing != null) AddVocabResult(existing, false) else {
                val values = ContentValues().apply {
                    put("word", cleanWord); put("word_key", wordKey); put("meaning", cleanMeaning)
                    put("created_at", nowMs); put("due_at", nowMs)
                    put("interval_days", 0); put("review_count", 0); put("lapse_count", 0)
                }
                val id = db.insertOrThrow("vocabulary", null, values)
                AddVocabResult(VocabEntry(id, cleanWord, cleanMeaning, nowMs, nowMs, 0, 0, 0), true)
            }
            db.setTransactionSuccessful()
            return result
        } finally { db.endTransaction() }
    }

    fun all(search: String = ""): List<VocabEntry> {
        val text = search.trim()
        return if (text.isEmpty()) queryEntries(readableDatabase) else queryEntries(
            readableDatabase,
            "instr(word_key, ?) > 0 OR instr(meaning, ?) > 0",
            arrayOf(text.lowercase(Locale.ROOT), text)
        )
    }

    fun get(id: Long): VocabEntry? = queryEntries(readableDatabase, "_id = ?", arrayOf(id.toString())).firstOrNull()

    fun due(nowMs: Long = System.currentTimeMillis()): List<VocabEntry> = queryEntries(
        readableDatabase, "due_at <= ? AND length(trim(meaning)) > 0", arrayOf(nowMs.toString()), "due_at, created_at, _id"
    )

    fun nextDueAt(): Long? = readableDatabase.rawQuery("SELECT MIN(due_at) FROM vocabulary WHERE length(trim(meaning)) > 0", null).use {
        check(it.moveToFirst())
        if (it.isNull(0)) null else it.getLong(0)
    }

    fun questions(wordId: Long): List<VocabQuestion> = queryQuestions(
        readableDatabase, "vocabulary_id = ?", arrayOf(wordId.toString())
    )

    /** Select one rotating question per word; manual word entry is allowed before its due date. */
    fun quizReviewItems(wordId: Long? = null, nowMs: Long = System.currentTimeMillis()): List<QuizReviewItem> {
        val db = readableDatabase
        val entries = if (wordId != null) {
            require(wordId > 0) { "词条 ID 无效" }
            queryEntries(db, "_id = ?", arrayOf(wordId.toString()))
        } else queryEntries(db,
            "due_at <= ? AND EXISTS (SELECT 1 FROM vocabulary_questions q WHERE q.vocabulary_id = vocabulary._id)",
            arrayOf(nowMs.toString()), "due_at, created_at, _id")
        return entries.mapNotNull { entry ->
            val available = queryQuestions(db, "vocabulary_id = ?", arrayOf(entry.id.toString()))
            if (available.isEmpty()) null else QuizReviewItem(entry, available[entry.reviewCount % available.size])
        }
    }

    fun quizItemsByQuestionIds(questionIds: List<Long>): List<QuizReviewItem> {
        val db = readableDatabase
        return questionIds.mapNotNull { id ->
            // One joined read cannot observe a word deletion between separate question/word queries.
            db.rawQuery("""
                SELECT v.*, q._id AS question_id, q.vocabulary_id, q.prompt, q.choices_json,
                    q.answer_index, q.explanation, q.source_title
                FROM vocabulary_questions q JOIN vocabulary v ON v._id = q.vocabulary_id
                WHERE q._id = ?
            """.trimIndent(), arrayOf(id.toString())).use { cursor ->
                if (!cursor.moveToFirst()) null else QuizReviewItem(cursor.entry(), cursor.question("question_id"))
            }
        }
    }

    /** A recreated screen cannot apply the same answer over a review already committed. */
    fun saveQuizReview(
        id: Long,
        rating: ReviewRating,
        expectedReviewCount: Int,
        nowMs: Long = System.currentTimeMillis()
    ): QuizReviewSaveResult? {
        require(expectedReviewCount >= 0)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val entry = queryEntries(db, "_id = ?", arrayOf(id.toString())).firstOrNull() ?: return null
            if (entry.reviewCount != expectedReviewCount) {
                db.setTransactionSuccessful()
                return QuizReviewSaveResult(entry, false)
            }
            val schedule = ReviewScheduler.next(entry, rating, nowMs)
            val values = ContentValues().apply {
                put("due_at", schedule.dueAtMs); put("interval_days", schedule.intervalDays)
                put("review_count", schedule.reviewCount); put("lapse_count", schedule.lapseCount)
            }
            check(db.update("vocabulary", values, "_id = ?", arrayOf(id.toString())) == 1)
            db.setTransactionSuccessful()
            return QuizReviewSaveResult(entry.copy(
                dueAtMs = schedule.dueAtMs, intervalDays = schedule.intervalDays,
                reviewCount = schedule.reviewCount, lapseCount = schedule.lapseCount
            ), true)
        } finally { db.endTransaction() }
    }

    fun review(id: Long, rating: ReviewRating, nowMs: Long = System.currentTimeMillis()): VocabEntry? {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val entry = queryEntries(db, "_id = ?", arrayOf(id.toString())).firstOrNull() ?: return null
            val schedule = ReviewScheduler.next(entry, rating, nowMs)
            val values = ContentValues().apply {
                put("due_at", schedule.dueAtMs); put("interval_days", schedule.intervalDays)
                put("review_count", schedule.reviewCount); put("lapse_count", schedule.lapseCount)
            }
            check(db.update("vocabulary", values, "_id = ?", arrayOf(id.toString())) == 1)
            db.setTransactionSuccessful()
            return entry.copy(
                dueAtMs = schedule.dueAtMs, intervalDays = schedule.intervalDays,
                reviewCount = schedule.reviewCount, lapseCount = schedule.lapseCount
            )
        } finally { db.endTransaction() }
    }

    fun delete(id: Long): Boolean = writableDatabase.delete("vocabulary", "_id = ?", arrayOf(id.toString())) == 1

    fun updateMeaning(id: Long, meaning: String): Boolean = writableDatabase.update(
        "vocabulary", ContentValues().apply { put("meaning", meaning.trim()) }, "_id = ?", arrayOf(id.toString())
    ) == 1

    private fun queryEntries(
        db: SQLiteDatabase,
        selection: String? = null,
        arguments: Array<String>? = null,
        orderBy: String = "word_key, _id"
    ): List<VocabEntry> = db.query("vocabulary", null, selection, arguments, null, null, orderBy).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.entry()) }
    }

    private fun Cursor.entry(): VocabEntry = VocabEntry(
        getLong(getColumnIndexOrThrow("_id")), getString(getColumnIndexOrThrow("word")),
        getString(getColumnIndexOrThrow("meaning")), getLong(getColumnIndexOrThrow("created_at")),
        getLong(getColumnIndexOrThrow("due_at")), getInt(getColumnIndexOrThrow("interval_days")),
        getInt(getColumnIndexOrThrow("review_count")), getInt(getColumnIndexOrThrow("lapse_count"))
    )

    private fun queryQuestions(db: SQLiteDatabase, selection: String, arguments: Array<String>): List<VocabQuestion> =
        db.query("vocabulary_questions", null, selection, arguments, null, null, "_id").use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.question())
            }
        }

    private fun Cursor.question(idColumn: String = "_id"): VocabQuestion {
        val choices = JSONArray(getString(getColumnIndexOrThrow("choices_json")))
        val options = (0 until choices.length()).map(choices::getString)
        val answer = getInt(getColumnIndexOrThrow("answer_index"))
        check(options.size >= 2 && answer in options.indices && options.all(String::isNotBlank)) {
            "保存的选择题结构已损坏"
        }
        return VocabQuestion(getLong(getColumnIndexOrThrow(idColumn)),
            getLong(getColumnIndexOrThrow("vocabulary_id")), getString(getColumnIndexOrThrow("prompt")),
            options, answer, getString(getColumnIndexOrThrow("explanation")), getString(getColumnIndexOrThrow("source_title")))
    }
}
