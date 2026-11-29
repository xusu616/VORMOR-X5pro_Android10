package xusu616.vormor.scantranslate.vocab

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.Locale

class VocabStore(context: Context) : SQLiteOpenHelper(context.applicationContext, "vocabulary.db", null, 1) {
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
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("词库没有从 $oldVersion 到 $newVersion 的迁移实现")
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
}
