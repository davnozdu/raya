package com.davnozdu.openvision

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.davnozdu.openvision.text.ArchiveQuery
import java.util.Calendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Private text only. Media and the original conversation log never enter the search index. */
class QueryArchive private constructor(context: Context) : SQLiteOpenHelper(context, "questions.db", null, 3) {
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
        index(db)
        ArchiveSync.create(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) ArchiveSync.create(db)
        if (oldVersion < 3) {
            for (name in listOf("added", "removed", "changed")) db.execSQL("DROP TRIGGER IF EXISTS $name")
            index(db)
            db.execSQL("DELETE FROM words")
            db.execSQL("INSERT INTO words(docid,contact,body) SELECT id,${ArchiveQuery.plain("contact")},${ArchiveQuery.plain("body")} FROM entries")
        }
    }

    private fun index(db: SQLiteDatabase) {
        val contact = ArchiveQuery.plain("new.contact")
        val body = ArchiveQuery.plain("new.body")
        db.execSQL("CREATE TRIGGER added AFTER INSERT ON entries BEGIN INSERT INTO words(docid,contact,body) VALUES(new.id,$contact,$body); END")
        db.execSQL("CREATE TRIGGER removed AFTER DELETE ON entries BEGIN DELETE FROM words WHERE docid=old.id; END")
        db.execSQL("CREATE TRIGGER changed AFTER UPDATE ON entries BEGIN UPDATE words SET contact=$contact,body=$body WHERE docid=old.id; END")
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
        if (body.isBlank() || body.contains("dictator://clipboard/") || voice && Forgotten.has(at)) return@withContext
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

    /** All of it. A talk that goes on begins anew, or it would come back whole with its next word. */
    suspend fun clear() = withContext(Dispatchers.IO) {
        Forgotten.all()
        writableDatabase.delete("entries", null, null)
        cloud.schedule()
    }

    /** The text of a talk that is deleted in the history; null: of all of them. */
    suspend fun deleteTalk(startedAt: Long?) = withContext(Dispatchers.IO) {
        if (startedAt == null) writableDatabase.delete("entries", "id<0", null)
        // One that came back from the server has another number, but the same moment.
        else writableDatabase.delete("entries", "id=? OR stamp=?", arrayOf((-startedAt).toString(), startedAt.toString()))
        cloud.schedule()
    }

    /** For a backup. */
    suspend fun export(): String = withContext(Dispatchers.IO) {
        val all = JSONArray()
        readableDatabase.rawQuery("SELECT id, stamp, contact, body FROM entries ORDER BY stamp", null).use { c ->
            while (c.moveToNext()) all.put(JSONObject().put("at", c.getLong(1)).put("contact", c.getString(2)).put("body", c.getString(3)).apply { if (c.getLong(0) < 0) put("talk", true) })
        }
        all.toString(2)
    }

    /** From a backup: what is here already stays as it is. */
    suspend fun bring(all: JSONArray) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (i in 0 until all.length()) {
                val one = all.getJSONObject(i)
                val at = one.getLong("at"); val body = one.getString("body")
                if (db.rawQuery("SELECT 1 FROM entries WHERE stamp=? AND body=?", arrayOf(at.toString(), body)).use { it.moveToFirst() }) continue
                val values = ContentValues().apply { if (one.optBoolean("talk")) put("id", -at); put("stamp", at); put("contact", one.optString("contact")); put("body", body) }
                db.insertWithOnConflict("entries", null, values, SQLiteDatabase.CONFLICT_IGNORE)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        cloud.schedule()
    }

    suspend fun search(query: String, before: Long = Long.MAX_VALUE) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        prune(db)
        val date = runCatching { java.time.LocalDate.parse(query.trim(), java.time.format.DateTimeFormatter.ofPattern("dd.MM.uuuu")) }.getOrNull()
        val args = mutableListOf(before.toString())
        val filter = StringBuilder()
        if (date != null) {
            val zone = java.time.ZoneId.systemDefault()
            filter.append(" AND stamp >= ? AND stamp < ?")
            for (day in listOf(date, date.plusDays(1))) args += day.atStartOfDay(zone).toInstant().toEpochMilli().toString()
        } else {
            val asked = ArchiveQuery.of(query)
            if (asked.words.isNotEmpty()) { filter.append(" AND id IN (SELECT docid FROM words WHERE words MATCH ?)"); args += asked.words }
            for (digits in asked.numbers) { filter.append(" AND instr(${ArchiveQuery.squeezed("contact")}||' '||${ArchiveQuery.squeezed("body")},?)>0"); args += digits }
        }
        db.rawQuery("SELECT id, stamp, contact, body FROM entries WHERE stamp < ?$filter ORDER BY stamp DESC LIMIT 30", args.toTypedArray()).use { c ->
            buildList { while (c.moveToNext()) add(Entry(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3))) }
        }
    }

    companion object {
        private var shared: QueryArchive? = null
        @Synchronized fun get(context: Context) = shared ?: QueryArchive(context.applicationContext).also { shared = it }
    }
}
