package com.davnozdu.openvision

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import android.util.AtomicFile
import java.io.File
import java.net.URL
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** One private archive, independent of clipboard sharing. The server never receives the AES key. */
class ArchiveSync(private val context: Context) {
    private val file = File(context.noBackupFilesDir, "archive-config")
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pending: Job? = null
    val linked get() = file.isFile
    private val db: SQLiteDatabase get() = QueryArchive.get(context).writableDatabase
    /** The server is there and does not take this. */
    private class Refused(val code: Int) : java.io.IOException("$code")
    private class Config(text: String) {
        val host: String
        val token: String
        val key: SecretKeySpec
        init {
            val o = JSONObject(text)
            host = o.getString("host")
            token = o.getString("token")
            require(host.matches(Regex("raya-private-text\\.[a-z0-9-]+\\.workers\\.dev")))
            require(token.matches(Regex("[a-f0-9]{64}")))
            key = SecretKeySpec(Base64.decode(o.getString("key"), Base64.DEFAULT).also { require(it.size == 32) }, "AES")
        }

        fun seal(id: String, value: JSONObject): String {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key)
            c.updateAAD(id.toByteArray())
            return Base64.encodeToString(c.iv + c.doFinal(value.toString().toByteArray()), Base64.NO_WRAP)
        }

        fun open(id: String, raw: String): JSONObject {
            val bytes = Base64.decode(raw, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
            c.updateAAD(id.toByteArray())
            return JSONObject(String(c.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
        }

        fun post(json: JSONObject): JSONObject {
            val connection = URL("https://$host/sync").openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 10000
                connection.readTimeout = 15000
                connection.requestMethod = "POST"
                connection.setRequestProperty("Authorization", "Bearer $token")
                connection.setRequestProperty("Content-Type", "application/json")
                val bytes = json.toString().toByteArray()
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
                if (connection.responseCode != 200) throw Refused(connection.responseCode)
                return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            } finally { connection.disconnect() }
        }
    }

    suspend fun connect(text: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            check(!linked)
            val config = Config(text)
            val rows = config.post(JSONObject().put("after",0)).getJSONArray("rows")
            if (rows.length() > 0) rows.getJSONObject(0).let { config.open(it.getString("id"), it.getString("blob")) }
            val identity = Base64.encodeToString(java.security.MessageDigest.getInstance("SHA-256")
                .digest(config.key.encoded + config.host.toByteArray()), Base64.NO_WRAP)
            val saved = context.getSharedPreferences("archive", Context.MODE_PRIVATE)
            check(saved.getString("identity", identity) == identity)
            check(saved.edit().putString("identity", identity).commit())
            val atomic = AtomicFile(file)
            val out = atomic.startWrite()
            try { out.write(text.toByteArray()); atomic.finishWrite(out) }
            catch (t: Throwable) { atomic.failWrite(out); throw t }
        }
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) {
        lock.withLock {
            AtomicFile(file).delete()
            db.execSQL("UPDATE state SET cursor=0")
        }
    }

    @Synchronized fun schedule() {
        if (!linked) return
        pending?.cancel()
        pending = scope.launch { delay(1500); runCatching { sync() } }
    }

    suspend fun sync() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!linked) return@withLock
            val config = Config(file.readText())
            QueryArchive.get(context).expire()
            while (true) {
                ensureActive()
                val after = db.rawQuery("SELECT cursor FROM state",null).use { it.moveToFirst(); it.getLong(0) }
                val rows = config.post(JSONObject().put("after",after)).getJSONArray("rows")
                if (rows.length() == 0) break
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val id = row.getString("id")
                    val seq = row.getLong("seq")
                    check(seq > after && id.matches(Regex("[0-9a-f]{32}")))
                    val value = config.open(id, row.getString("blob"))
                    db.beginTransaction()
                    try {
                        merge(id, seq, value)
                        db.execSQL("UPDATE state SET cursor=?", arrayOf(seq))
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                }
                if (rows.length() < 10) break
            }
            QueryArchive.get(context).expire()
            // One that the server does not take waits for the next time and does not hold up the others: they come after it.
            var refused = 0
            while (true) {
                ensureActive()
                val item = db.rawQuery("SELECT r.id,r.seq,r.dirty,e.stamp,e.contact,e.body FROM replica r LEFT JOIN entries e ON r.local=e.id WHERE dirty>0 ORDER BY r.rowid LIMIT 1 OFFSET $refused",null).use { c ->
                    if (!c.moveToFirst()) return@use null
                    val id = c.getString(0)
                    val blob = if (c.isNull(3)) config.seal(id,JSONObject().put("deleted",true)) else {
                        val at = c.getLong(3); val label = c.getString(4); val text = c.getString(5)
                        fun sealed(part: String) = config.seal(id,JSONObject().put("at",at).put("label",label).put("text",part).apply { if (part.length < text.length) put("cut",true) })
                        sealed(shorten(text) { sealed(it).length })
                    }
                    JSONObject().put("id",id).put("base",c.getLong(1)).put("blob",blob) to c.getLong(2)
                } ?: break
                val sent = try { config.post(JSONObject().put("after",0).put("item",item.first)) } catch (e: Refused) {
                    if (e.code != 400 && e.code != 413) throw e
                    android.util.Log.w("ArchiveSync", "one was refused: ${e.code}")
                    refused++
                    continue
                }
                db.execSQL("UPDATE replica SET seq=?,dirty=CASE WHEN dirty=? THEN 0 ELSE dirty END WHERE id=?",
                    arrayOf<Any>(sent.getLong("seq"),item.second,item.first.getString("id")))
            }
        }
    }

    private fun merge(id: String, seq: Long, value: JSONObject) {
        val row = db.rawQuery("SELECT local,seq,dirty FROM replica WHERE id=?", arrayOf(id)).use {
            if (!it.moveToFirst()) null else Triple(if (it.isNull(0)) null else it.getLong(0),it.getLong(1),it.getLong(2))
        }
        if (row != null && row.second >= seq) return
        val local = row?.first
        if (value.optBoolean("deleted")) {
            if (local != null) {
                // Deleted on another phone while it goes on here.
                if (local < 0) Forgotten.add(-local)
                db.delete("entries","id=?",arrayOf(local.toString()))
            }
            db.execSQL("INSERT OR REPLACE INTO replica VALUES(?,NULL,?,0)",arrayOf<Any>(id,seq))
        } else if (row != null && row.third > 0) {
            // A pending local deletion wins over an edit made while disconnected.
            db.execSQL("UPDATE replica SET seq=? WHERE id=?",arrayOf<Any>(seq,id))
        } else {
            val data = android.content.ContentValues().apply {
                put("stamp",value.getLong("at")); put("contact",value.getString("label")); put("body",value.getString("text"))
            }
            // The same, brought here from a backup and never sent: it is that one.
            val here = local ?: db.rawQuery("SELECT e.id FROM entries e JOIN replica r ON r.local=e.id WHERE e.stamp=? AND e.body=? AND r.seq=0 LIMIT 1",
                arrayOf(value.getLong("at").toString(),value.getString("text"))).use { if (it.moveToFirst()) it.getLong(0) else null }
            // The server has only the beginning of a very long one: whoever has all of it keeps it.
            if (here != null && value.optBoolean("cut") && db.rawQuery("SELECT body FROM entries WHERE id=?",arrayOf(here.toString()))
                    .use { it.moveToFirst() && it.getString(0).startsWith(value.getString("text")) }) data.remove("body")
            val key = if (here == null) db.insertOrThrow("entries",null,data) else {
                db.update("entries",data,"id=?",arrayOf(here.toString())); here
            }
            db.execSQL("INSERT OR REPLACE INTO replica VALUES(?,?,?,0)",arrayOf<Any>(id,key,seq))
        }
    }

    companion object {
        /** So long may a sealed record be, see tools/archive/index.js. */
        private const val MOST = 380_000

        /** As much of the beginning of [text] as fits; [size]: how long a part of it becomes when it is sealed. */
        internal fun shorten(text: String, most: Int = MOST, size: (String) -> Int): String {
            var part = text
            while (true) {
                val n = size(part)
                if (n <= most || part.isEmpty()) return part
                part = part.take((part.length.toLong() * most / n * 95 / 100).toInt())
                if (part.isNotEmpty() && part.last().isHighSurrogate()) part = part.dropLast(1)
            }
        }

        fun create(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE state(cursor INTEGER NOT NULL)")
            db.execSQL("INSERT INTO state VALUES(0)")
            db.execSQL("CREATE TABLE replica(id TEXT PRIMARY KEY, local INTEGER UNIQUE, seq INTEGER NOT NULL, dirty INTEGER NOT NULL)")
            db.execSQL("CREATE INDEX pending ON replica(dirty)")
            db.execSQL("INSERT INTO replica SELECT lower(hex(randomblob(16))),id,0,1 FROM entries")
            db.execSQL("CREATE TRIGGER track_add AFTER INSERT ON entries BEGIN INSERT INTO replica VALUES(lower(hex(randomblob(16))),new.id,0,1); END")
            db.execSQL("CREATE TRIGGER track_change AFTER UPDATE ON entries BEGIN UPDATE replica SET dirty=dirty+1 WHERE local=new.id; END")
            db.execSQL("CREATE TRIGGER track_delete AFTER DELETE ON entries BEGIN UPDATE replica SET dirty=dirty+1,local=NULL WHERE local=old.id; END")
        }
    }
}
