package com.aura.agent.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** One remembered item found by a search: an explicit memory or a note about an earlier session. */
class MemoryHit(val key: String, val kind: String, val text: String, val updated: Long)

/**
 * Local memory that finds what matters instead of sending everything: facts and short notes about earlier sessions go into a small SQLite file
 * with a full-text index (FTS5 with the unicode tokenizer, so Hindi and English both work), and only the best matches for the user's
 * current message are put into the prompt. If the phone's SQLite has no FTS5 it falls back to counting matching words. Nothing leaves the phone.
 *
 * "Semantic" here means ranking by the words of the question (BM25), not by meaning: it finds "Pune" or "dark mode" when the user says them again.
 */
class MemoryStore(ctx: Context, name: String? = "aura_memory.db") : SQLiteOpenHelper(ctx.applicationContext, name, null, 1) {
    @Volatile var ftsAvailable = false
        private set

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS facts(key TEXT PRIMARY KEY, kind TEXT NOT NULL, text TEXT NOT NULL, updated INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX IF NOT EXISTS facts_kind ON facts(kind, updated)")
        createFts(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        ftsAvailable = hasFts(db) || createFts(db)
    }

    private fun hasFts(db: SQLiteDatabase) = runCatching { db.rawQuery("SELECT 1 FROM sqlite_master WHERE name='facts_fts'", null).use { it.moveToFirst() } }.getOrDefault(false)

    private fun createFts(db: SQLiteDatabase): Boolean = try {
        db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS facts_fts USING fts5(key UNINDEXED, text, tokenize='unicode61 remove_diacritics 2')")
        true
    } catch (e: Exception) { false }

    // ---------------------------------------------------------------- writing

    fun upsert(key: String, kind: String, text: String, updated: Long = System.currentTimeMillis()) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.insertWithOnConflict("facts", null, ContentValues().apply { put("key", key); put("kind", kind); put("text", text); put("updated", updated) }, SQLiteDatabase.CONFLICT_REPLACE)
            if (ftsAvailable) {
                db.execSQL("DELETE FROM facts_fts WHERE key = ?", arrayOf(key))
                db.execSQL("INSERT INTO facts_fts(key, text) VALUES(?, ?)", arrayOf(key, text))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun delete(key: String) {
        val db = writableDatabase
        db.delete("facts", "key = ?", arrayOf(key))
        if (ftsAvailable) db.execSQL("DELETE FROM facts_fts WHERE key = ?", arrayOf(key))
    }

    /** Keeps the newest [keep] notes of a kind and forgets the rest (the notes about earlier sessions must not grow forever). */
    fun trimKind(kind: String, keep: Int) {
        val db = writableDatabase
        val old = db.rawQuery("SELECT key FROM facts WHERE kind = ? ORDER BY updated DESC LIMIT -1 OFFSET ?", arrayOf(kind, keep.toString())).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        old.forEach { delete(it) }
    }

    /** Makes the index match the explicit memories (the ones saved in the Memory screen and by the agent): adds, updates and removes. Cheap when nothing changed. */
    fun syncMemories(all: List<MemoryEntity>) {
        val db = writableDatabase
        val have = db.rawQuery("SELECT key, updated FROM facts WHERE kind != 'episode'", null).use { c -> buildMap { while (c.moveToNext()) put(c.getString(0), c.getLong(1)) } }
        val want = all.associateBy { it.key }
        want.values.filter { have[it.key] != it.updatedAt }.forEach { upsert(it.key, it.category, "${it.key.replace('_', ' ')}: ${it.value}", it.updatedAt) }
        have.keys.filter { it !in want }.forEach { delete(it) }
    }

    fun count(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM facts", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    // ---------------------------------------------------------------- reading

    /** The words worth searching for in a sentence: letters and digits of any script, at least 2 long, without very common words. */
    fun terms(query: String): List<String> =
        Regex("[\\p{L}\\p{M}\\p{N}]{2,}").findAll(query.lowercase()).map { it.value }.filter { it !in STOP }.distinct().take(12).toList()

    /** The best matches for [query], best first. */
    fun search(query: String, limit: Int = 6, kinds: List<String>? = null): List<MemoryHit> {
        val t = terms(query)
        if (t.isEmpty()) return emptyList()
        val db = readableDatabase
        val hits = ArrayList<MemoryHit>()
        val kindSql = kinds?.takeIf { it.isNotEmpty() }?.let { k -> " AND f.kind IN (${k.joinToString(",") { "'" + it.replace("'", "") + "'" }})" }.orEmpty()
        if (ftsAvailable) {
            val match = t.joinToString(" OR ") { "\"" + it.replace("\"", "") + "\"*" }
            runCatching {
                db.rawQuery("SELECT f.key, f.kind, f.text, f.updated FROM facts_fts JOIN facts f ON f.key = facts_fts.key WHERE facts_fts MATCH ?$kindSql ORDER BY bm25(facts_fts) LIMIT ?", arrayOf(match, limit.toString())).use { c ->
                    while (c.moveToNext()) hits += MemoryHit(c.getString(0), c.getString(1), c.getString(2), c.getLong(3))
                }
            }
            if (hits.isNotEmpty()) return hits
        }
        // no FTS5 (or nothing matched): count how many of the words each note contains
        val all = db.rawQuery("SELECT key, kind, text, updated FROM facts f WHERE 1=1$kindSql ORDER BY updated DESC LIMIT 400", null).use { c -> buildList { while (c.moveToNext()) add(MemoryHit(c.getString(0), c.getString(1), c.getString(2), c.getLong(3))) } }
        // whole words only (and words that start with the searched word), so "in" does not match "boring"
        return all.map { h -> val words = Regex("[\\p{L}\\p{M}\\p{N}]+").findAll(h.text.lowercase()).map { it.value }.toSet(); h to t.count { w -> w in words || words.any { it.startsWith(w) && w.length >= 3 } } }.filter { it.second > 0 }.sortedWith(compareByDescending<Pair<MemoryHit, Int>> { it.second }.thenByDescending { it.first.updated }).take(limit).map { it.first }
    }

    companion object {
        private val STOP = setOf("is", "in", "of", "on", "at", "it", "be", "an", "as", "or", "if", "my", "me", "we", "do", "no", "so", "up", "the", "and", "for", "you", "are", "with", "that", "this", "have", "was", "what", "how", "can", "please", "hai", "kya", "aur", "ko", "ka", "ki", "ke", "se", "me", "mein", "ho", "hain", "tha", "karo", "kar", "ek", "ye", "yeh", "wo", "woh", "bhi", "nahi", "toh", "to")
        const val EPISODE = "episode"
    }
}
