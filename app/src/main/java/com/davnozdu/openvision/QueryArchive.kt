package com.davnozdu.openvision

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.Calendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Private text only. Media and the original conversation log never enter the search index. */
class QueryArchive private constructor(context: Context) : SQLiteOpenHelper(context, "questions.db", null, 2) {
    data class Entry(val id: Long, val at: Long, val contact: String, val body: String)
    private val settings = Settings(context)
    val cloud = ArchiveSync(context)
    override fun onConfigure(db: SQLiteDatabase) {
        db.rawQuery("PRAGMA secure_delete=ON", null).use { it.moveToFirst() }
    }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE entries(id INTEGER PRIMARY KEY, stamp INTEGER NOT NULL, contact TEXT NOT NULL, body TEXT NOT NULL)")
        db.execSQL("CREATE INDEX by_time ON entries(stamp DESC)")
        db.execSQL("CREATE VIRTUAL TABLE words USING fts4(contact,body,tokenize=unicode61)")
        db.execSQL("CREATE TRIGGER added AFTER INSERT ON entries BEGIN INSERT INTO words(docid,contact,body) VALUES(new.id,new.contact,new.body); END")
        db.execSQL("CREATE TRIGGER removed AFTER DELETE ON entries BEGIN DELETE FROM words WHERE docid=old.id; END")
        db.execSQL("CREATE TRIGGER changed AFTER UPDATE ON entries BEGIN UPDATE words SET contact=new.contact,body=new.body WHERE docid=old.id; END")
        ArchiveSync.create(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) ArchiveSync.create(db)
    }

    internal fun expire() = prune(writableDatabase)

    private fun prune(db: SQLiteDatabase) {
        val months = settings.archiveMonths
        if (months > 0) {
            val cutoff = Calendar.getInstance().apply { add(Calendar.MONTH, -months) }.timeInMillis
            db.delete("entries", "stamp < ?", arrayOf(cutoff.toString()))
        }
    }

    suspend fun save(at: Long, contact: String, body: String, voice: Boolean = false) = withContext(Dispatchers.IO) {
        if (settings.privateQuestions || body.isBlank() || body.contains("dictator://clipboard/")) return@withContext
        val db = writableDatabase
        db.beginTransaction()
        try {
            prune(db)
            val values = ContentValues().apply { put("stamp", at); put("body", body) }
            if (!voice || db.update("entries", values, "id=?", arrayOf((-at).toString())) == 0) {
                if (voice) values.put("id", -at)
                values.put("contact", contact)
                db.insertOrThrow("entries", null, values)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        cloud.schedule()
    }

    suspend fun tag(id: Long, name: String) = withContext(Dispatchers.IO) {
        writableDatabase.update("entries", ContentValues().apply { put("contact", name) }, "id=?", arrayOf(id.toString()))
        cloud.schedule()
    }

    suspend fun delete(id: Long? = null) = withContext(Dispatchers.IO) {
        if (id == null) writableDatabase.delete("entries", null, null)
        else writableDatabase.delete("entries", "id=?", arrayOf(id.toString()))
        cloud.schedule()
    }

    suspend fun search(query: String, before: Long = Long.MAX_VALUE) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        prune(db)
        val date = runCatching { java.time.LocalDate.parse(query.trim(), java.time.format.DateTimeFormatter.ofPattern("dd.MM.uuuu")) }.getOrNull()
        val normalized = if (query.matches(Regex("[+0-9 ()-]+"))) query.filter(Char::isDigit) else query
        val terms = Regex("[\\p{L}\\p{N}]+").findAll(normalized).take(12).joinToString(" ") { "\"${it.value.take(80)}*\"" }
        val sql = if (terms.isEmpty()) "" else "AND id IN (SELECT docid FROM words WHERE words MATCH ?)"
        val interval = date?.let {
            val zone = java.time.ZoneId.systemDefault()
            arrayOf(before.toString(), it.atStartOfDay(zone).toInstant().toEpochMilli().toString(),
                it.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli().toString())
        }
        val filter = if (interval != null) "AND stamp >= ? AND stamp < ?" else sql
        val args = interval ?: if (terms.isEmpty()) arrayOf(before.toString()) else arrayOf(before.toString(), terms)
        db.rawQuery("SELECT id, stamp, contact, body FROM entries WHERE stamp < ? $filter ORDER BY stamp DESC LIMIT 30", args).use { c ->
            buildList { while (c.moveToNext()) add(Entry(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3))) }
        }
    }

    companion object {
        private var shared: QueryArchive? = null
        @Synchronized fun get(context: Context) = shared ?: QueryArchive(context.applicationContext).also { shared = it }
    }
}
