package xusu616.vormor.scantranslate.vocab

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import java.io.Writer
import java.security.MessageDigest
import java.util.Locale

class VocabStore(context: Context) : SQLiteOpenHelper(context.applicationContext, "vocabulary.db", null, 3) {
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
        createLibraries(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion in 1..2 && newVersion == 3) { "词库没有从 $oldVersion 到 $newVersion 的迁移实现" }
        if (oldVersion == 1) createQuestions(db)
        createLibraries(db)
        // Version 2 never stored complete word provenance. Preserve it explicitly, without guessing.
        val legacy = ensureLibrary(db, LEGACY_KEY, "原有未分类词库", "legacy", true)
        db.execSQL("INSERT INTO vocabulary_library_words SELECT ?, _id FROM vocabulary", arrayOf(legacy))
        // Questions do have a source title in v2, so their known sources remain independently selectable.
        db.rawQuery("SELECT DISTINCT source_title FROM vocabulary_questions ORDER BY source_title", null).use { cursor ->
            while (cursor.moveToNext()) {
                val title = cursor.getString(0)
                val source = ensureLibrary(db, legacySourceKey(title), title.ifBlank { "原有未命名题库" }, "legacy_source", true)
                db.execSQL("INSERT INTO vocabulary_library_questions SELECT ?, _id FROM vocabulary_questions WHERE source_title=?", arrayOf(source, title))
                db.execSQL("INSERT INTO vocabulary_library_words SELECT ?, vocabulary_id FROM vocabulary_questions WHERE source_title=? GROUP BY vocabulary_id",
                    arrayOf(source, title))
            }
        }
    }

    private fun createLibraries(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE vocabulary_libraries (
                _id INTEGER PRIMARY KEY AUTOINCREMENT,
                library_key TEXT NOT NULL UNIQUE,
                title TEXT NOT NULL CHECK(length(trim(title)) > 0),
                kind TEXT NOT NULL CHECK(kind IN ('manual','legacy','legacy_source','import')),
                enabled INTEGER NOT NULL CHECK(enabled IN (0,1))
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE vocabulary_library_words (
                library_id INTEGER NOT NULL REFERENCES vocabulary_libraries(_id) ON DELETE CASCADE,
                vocabulary_id INTEGER NOT NULL REFERENCES vocabulary(_id) ON DELETE CASCADE,
                PRIMARY KEY(library_id, vocabulary_id)
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX library_words_word ON vocabulary_library_words(vocabulary_id, library_id)")
        db.execSQL("""
            CREATE TABLE vocabulary_library_questions (
                library_id INTEGER NOT NULL REFERENCES vocabulary_libraries(_id) ON DELETE CASCADE,
                question_id INTEGER NOT NULL REFERENCES vocabulary_questions(_id) ON DELETE CASCADE,
                PRIMARY KEY(library_id, question_id)
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX library_questions_question ON vocabulary_library_questions(question_id, library_id)")
        ensureLibrary(db, MANUAL_KEY, "我的生词", "manual", true)
    }

    private fun ensureLibrary(db: SQLiteDatabase, key: String, title: String, kind: String, enabled: Boolean): Long {
        db.query("vocabulary_libraries", arrayOf("_id"), "library_key = ?", arrayOf(key), null, null, null).use {
            if (it.moveToFirst()) return it.getLong(0)
        }
        return db.insertOrThrow("vocabulary_libraries", null, ContentValues().apply {
            put("library_key", key); put("title", title); put("kind", kind); put("enabled", if (enabled) 1 else 0)
        })
    }

    private fun linkWord(db: SQLiteDatabase, libraryId: Long, wordId: Long) {
        db.execSQL("INSERT OR IGNORE INTO vocabulary_library_words(library_id,vocabulary_id) VALUES (?,?)", arrayOf(libraryId, wordId))
    }

    private fun linkQuestion(db: SQLiteDatabase, libraryId: Long, questionId: Long) {
        db.execSQL("INSERT OR IGNORE INTO vocabulary_library_questions(library_id,question_id) VALUES (?,?)", arrayOf(libraryId, questionId))
    }

    fun libraries(): List<VocabularyLibrary> = readableDatabase.rawQuery("""
        SELECT l.*, (SELECT COUNT(*) FROM vocabulary_library_words w WHERE w.library_id=l._id) AS word_count,
            (SELECT COUNT(*) FROM vocabulary_library_questions q WHERE q.library_id=l._id) AS question_count
        FROM vocabulary_libraries l
        WHERE l.kind != 'legacy_source' OR EXISTS(SELECT 1 FROM vocabulary_library_questions q WHERE q.library_id=l._id)
        ORDER BY CASE l.kind WHEN 'manual' THEN 0 WHEN 'legacy' THEN 1 ELSE 2 END, l.title, l._id
    """.trimIndent(), null).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(VocabularyLibrary(cursor.getLong(cursor.getColumnIndexOrThrow("_id")),
                cursor.getString(cursor.getColumnIndexOrThrow("library_key")), cursor.getString(cursor.getColumnIndexOrThrow("title")),
                cursor.getInt(cursor.getColumnIndexOrThrow("enabled")) == 1, cursor.getString(cursor.getColumnIndexOrThrow("kind")),
                cursor.getInt(cursor.getColumnIndexOrThrow("word_count")), cursor.getInt(cursor.getColumnIndexOrThrow("question_count"))))
        }
    }

    fun setLibraryEnabled(id: Long, enabled: Boolean) {
        require(id > 0)
        check(writableDatabase.update("vocabulary_libraries", ContentValues().apply { put("enabled", if (enabled) 1 else 0) },
            "_id = ?", arrayOf(id.toString())) == 1) { "词库已不存在" }
    }

    /** The current study screen reloads when the user's library selection changes. */
    fun librarySelectionVersion(): String = readableDatabase.rawQuery(
        "SELECT _id, enabled FROM vocabulary_libraries ORDER BY _id", null
    ).use { cursor -> buildString { while (cursor.moveToNext()) append("${cursor.getLong(0)}:${cursor.getInt(1)};") } }

    /** Queue and selection must describe the same database snapshot. */
    fun studySourceSnapshot(nowMs: Long = System.currentTimeMillis()): StudySourceSnapshot = readSourceSnapshot {
        StudySourceSnapshot(due(nowMs), nextDueAt(), librarySelectionVersion())
    }

    fun quizSourceSnapshot(
        wordId: Long? = null,
        restoredQuestionIds: List<Long>? = null,
        nowMs: Long = System.currentTimeMillis()
    ): QuizSourceSnapshot = readSourceSnapshot {
        val items = if (restoredQuestionIds == null) quizReviewItems(wordId, nowMs) else quizItemsByQuestionIds(restoredQuestionIds)
        QuizSourceSnapshot(items, librarySelectionVersion())
    }

    private fun <T> readSourceSnapshot(action: () -> T): T {
        val db = readableDatabase
        db.beginTransactionNonExclusive()
        try {
            val result = action()
            db.setTransactionSuccessful()
            return result
        } finally { db.endTransaction() }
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
        nowMs: Long = System.currentTimeMillis(),
        enableLibrary: Boolean? = null
    ): VocabImportResult {
        val batch = VocabImportValidation.normalize(words, title)
        val db = writableDatabase
        var addedWords = 0
        var retainedWords = 0
        var addedQuestions = 0
        var duplicateQuestions = 0
        db.beginTransaction()
        try {
            val previousSource = db.query("vocabulary_libraries", arrayOf("_id", "enabled"), "library_key = ?",
                arrayOf(legacySourceKey(batch.title)), null, null, null).use {
                if (it.moveToFirst()) it.getLong(0) to (it.getInt(1) == 1) else null
            }
            val sourceId = previousSource?.first
            val libraryId = ensureLibrary(db, VocabularyLibraryIdentity.key(batch), batch.title, "import",
                enableLibrary ?: previousSource?.second ?: true)
            if (enableLibrary != null) {
                check(db.update("vocabulary_libraries", ContentValues().apply { put("enabled", if (enableLibrary) 1 else 0) },
                    "_id = ?", arrayOf(libraryId.toString())) == 1)
            }
            val legacyId = db.query("vocabulary_libraries", arrayOf("_id"), "library_key = ?", arrayOf(LEGACY_KEY),
                null, null, null).use { if (it.moveToFirst()) it.getLong(0) else null }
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
                linkWord(db, libraryId, wordId)
                // Confirming this exact file is the explicit operation that classifies old words.
                if (legacyId != null) db.delete("vocabulary_library_words", "library_id = ? AND vocabulary_id = ?",
                    arrayOf(legacyId.toString(), wordId.toString()))
                for (question in imported.questions) {
                    val hash = VocabImportValidation.questionHash(question)
                    val existingQuestionId = db.query("vocabulary_questions", arrayOf("_id"),
                        "vocabulary_id = ? AND question_hash = ?", arrayOf(wordId.toString(), hash),
                        null, null, null).use { if (it.moveToFirst()) it.getLong(0) else null }
                    val questionId = if (existingQuestionId != null) {
                        duplicateQuestions++
                        existingQuestionId
                    } else {
                        val values = ContentValues().apply {
                            put("vocabulary_id", wordId); put("question_hash", hash)
                            put("prompt", question.prompt); put("choices_json", JSONArray(question.choices).toString())
                            put("answer_index", question.answerIndex); put("explanation", question.explanation)
                            put("source_title", batch.title); put("created_at", nowMs)
                        }
                        addedQuestions++
                        db.insertOrThrow("vocabulary_questions", null, values)
                    }
                    linkQuestion(db, libraryId, questionId)
                    if (sourceId != null) db.delete("vocabulary_library_questions", "library_id = ? AND question_id = ?",
                        arrayOf(sourceId.toString(), questionId.toString()))
                }
            }
            if (sourceId != null) db.execSQL("""
                DELETE FROM vocabulary_library_words WHERE library_id=? AND NOT EXISTS (
                    SELECT 1 FROM vocabulary_library_questions lq JOIN vocabulary_questions q ON q._id=lq.question_id
                    WHERE lq.library_id=? AND q.vocabulary_id=vocabulary_library_words.vocabulary_id
                )
            """.trimIndent(), arrayOf(sourceId, sourceId))
            db.setTransactionSuccessful()
            return VocabImportResult(addedWords, retainedWords, addedQuestions, duplicateQuestions, libraryId)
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
            linkWord(db, ensureLibrary(db, MANUAL_KEY, "我的生词", "manual", true), result.entry.id)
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

    /** One ordered read cursor keeps the export independent from search and library switches. */
    fun exportTo(writer: Writer, scope: VocabularyExportScope): Int = readableDatabase.query(
        "vocabulary", null, scope.sqlSelection, null, null, null, "word_key, _id"
    ).use { cursor ->
        VocabularyExport.write(writer, sequence {
            while (cursor.moveToNext()) yield(cursor.entry())
        })
    }

    fun get(id: Long): VocabEntry? = queryEntries(readableDatabase, "_id = ?", arrayOf(id.toString())).firstOrNull()

    fun due(nowMs: Long = System.currentTimeMillis()): List<VocabEntry> = queryEntries(
        readableDatabase, "due_at <= ? AND length(trim(meaning)) > 0 AND $ENABLED_WORD", arrayOf(nowMs.toString()), "due_at, created_at, _id"
    )

    fun nextDueAt(): Long? = readableDatabase.rawQuery("SELECT MIN(due_at) FROM vocabulary WHERE length(trim(meaning)) > 0 AND $ENABLED_WORD", null).use {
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
            queryEntries(db, "_id = ? AND $ENABLED_WORD", arrayOf(wordId.toString()))
        } else queryEntries(db,
            "due_at <= ? AND $ENABLED_WORD AND EXISTS (SELECT 1 FROM vocabulary_questions q WHERE q.vocabulary_id = vocabulary._id AND ${enabledQuestion("q._id")})",
            arrayOf(nowMs.toString()), "due_at, created_at, _id")
        return entries.mapNotNull { entry ->
            val available = queryQuestions(db, "vocabulary_id = ? AND ${enabledQuestion("vocabulary_questions._id")}", arrayOf(entry.id.toString()))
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
                WHERE q._id = ? AND ${enabledQuestion("q._id")} AND ${enabledWord("v._id")}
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
        // Compatibility for older diagnostic callers; live quiz screens use the exact-question API.
        val result = saveReview(id, null, rating, expectedReviewCount, nowMs)
        return when (result.status) {
            ReviewSaveStatus.APPLIED -> QuizReviewSaveResult(checkNotNull(result.entry), true)
            ReviewSaveStatus.ALREADY_REVIEWED -> QuizReviewSaveResult(checkNotNull(result.entry), false)
            else -> null
        }
    }

    fun review(id: Long, rating: ReviewRating, nowMs: Long = System.currentTimeMillis()): VocabEntry? {
        val result = saveReview(id, null, rating, null, nowMs)
        return if (result.status == ReviewSaveStatus.APPLIED) result.entry else null
    }

    fun saveStudyReview(id: Long, rating: ReviewRating, expectedReviewCount: Int, nowMs: Long = System.currentTimeMillis()): ReviewSaveOutcome =
        saveReview(id, null, rating, expectedReviewCount, nowMs)

    fun saveQuizAnswer(id: Long, questionId: Long, rating: ReviewRating, expectedReviewCount: Int,
        nowMs: Long = System.currentTimeMillis()): ReviewSaveOutcome {
        require(questionId > 0)
        return saveReview(id, questionId, rating, expectedReviewCount, nowMs)
    }

    /** Check exact source eligibility in the same transaction that owns the grade. */
    private fun saveReview(id: Long, questionId: Long?, rating: ReviewRating, expectedReviewCount: Int?, nowMs: Long): ReviewSaveOutcome {
        require(id > 0)
        require(expectedReviewCount == null || expectedReviewCount >= 0)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val entry = queryEntries(db, "_id = ?", arrayOf(id.toString())).firstOrNull()
                ?: return ReviewSaveOutcome(ReviewSaveStatus.ENTRY_REMOVED, null)
            val enabled = db.rawQuery("SELECT 1 FROM vocabulary WHERE _id=? AND $ENABLED_WORD", arrayOf(id.toString())).use { it.moveToFirst() }
            if (!enabled) return ReviewSaveOutcome(ReviewSaveStatus.SOURCE_DISABLED, entry)
            if (questionId != null) {
                val questionWordId = db.query("vocabulary_questions", arrayOf("vocabulary_id"), "_id=?", arrayOf(questionId.toString()),
                    null, null, null).use { if (it.moveToFirst()) it.getLong(0) else null }
                    ?: return ReviewSaveOutcome(ReviewSaveStatus.QUESTION_REMOVED, entry)
                check(questionWordId == id) { "评分题目必须属于当前词条" }
                val questionEnabled = db.rawQuery("SELECT 1 FROM vocabulary_questions WHERE _id=? AND ${enabledQuestion("vocabulary_questions._id")}",
                    arrayOf(questionId.toString())).use { it.moveToFirst() }
                if (!questionEnabled) return ReviewSaveOutcome(ReviewSaveStatus.SOURCE_DISABLED, entry)
            }
            if (expectedReviewCount != null && entry.reviewCount != expectedReviewCount) {
                return ReviewSaveOutcome(ReviewSaveStatus.ALREADY_REVIEWED, entry)
            }
            val schedule = ReviewScheduler.next(entry, rating, nowMs)
            val values = ContentValues().apply {
                put("due_at", schedule.dueAtMs); put("interval_days", schedule.intervalDays)
                put("review_count", schedule.reviewCount); put("lapse_count", schedule.lapseCount)
            }
            check(db.update("vocabulary", values, "_id = ?", arrayOf(id.toString())) == 1)
            db.setTransactionSuccessful()
            return ReviewSaveOutcome(ReviewSaveStatus.APPLIED, entry.copy(
                dueAtMs = schedule.dueAtMs, intervalDays = schedule.intervalDays,
                reviewCount = schedule.reviewCount, lapseCount = schedule.lapseCount
            ))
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

    private fun enabledQuestion(id: String): String = "EXISTS (SELECT 1 FROM vocabulary_library_questions lq " +
        "JOIN vocabulary_libraries l ON l._id=lq.library_id WHERE lq.question_id=$id AND l.enabled=1)"

    private fun enabledWord(id: String): String = "EXISTS (SELECT 1 FROM vocabulary_library_words lw " +
        "JOIN vocabulary_libraries l ON l._id=lw.library_id WHERE lw.vocabulary_id=$id AND l.enabled=1)"

    private fun legacySourceKey(title: String): String = "legacy-source:" + MessageDigest.getInstance("SHA-256")
        .digest(title.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    companion object {
        private const val MANUAL_KEY = "manual"
        private const val LEGACY_KEY = "legacy-unclassified"
        private const val ENABLED_WORD = "EXISTS (SELECT 1 FROM vocabulary_library_words lw " +
            "JOIN vocabulary_libraries l ON l._id=lw.library_id WHERE lw.vocabulary_id=vocabulary._id AND l.enabled=1)"
    }
}
