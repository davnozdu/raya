package com.davnozdu.openvision

import java.io.File
import org.json.JSONException
import org.json.JSONObject

/** The tales that lie ready on the phone, and where each of them was left off. */
class Tales(private val dir: File) {
    /** [at]: the letter to go on from; [read]: when it was last read, 0 when never. */
    data class Tale(val id: String, val title: String, val at: Int, val length: Int, val read: Long) {
        val done get() = length > 0 && at >= length
        val begun get() = at > 0 && !done
        val percent get() = if (length == 0) 0 else (at * 100L / length).toInt()
    }

    private val places = File(dir, "places.json")
    /** Title and length by the file and its time: a whole book is not read anew for its name. */
    private val known = HashMap<String, Pair<String, Int>>()
    private fun file(id: String) = File(dir, "$id.txt")
    private fun marks() = try { JSONObject(places.readText()) } catch (_: java.io.IOException) { JSONObject() } catch (_: JSONException) { JSONObject() }

    @Synchronized fun all(): List<Tale> {
        val marks = marks()
        return dir.listFiles { f -> f.name.endsWith(".txt") }.orEmpty().sortedBy { it.name }.map { f ->
            val (title, length) = known.getOrPut("${f.name} ${f.lastModified()} ${f.length()}") { f.readText().let { it.substringBefore('\n').trim() to it.substringAfter('\n', "").length } }
            val id = f.name.removeSuffix(".txt")
            val mark = marks.optJSONObject(id)
            Tale(id, title, mark?.optInt("at") ?: 0, length, mark?.optLong("read") ?: 0)
        }
    }

    /** The last one that was begun and not finished. */
    fun open() = all().filter { it.begun }.maxByOrNull { it.read }
    fun text(id: String) = file(id).readText().substringAfter('\n', "")

    @Synchronized fun add(title: String, text: String): Tale {
        val name = title.replace(Regex("\\s+"), " ").trim().take(80).ifEmpty { "Сказка" }
        dir.mkdirs()
        // The same title again: the text is changed, and the old place in it means nothing.
        val id = all().firstOrNull { it.title.equals(name, ignoreCase = true) }?.id ?: ((all().maxOfOrNull { it.id.toIntOrNull() ?: 0 } ?: 0) + 1).toString().padStart(4, '0')
        val body = text.trim()
        write(file(id), "$name\n$body")
        write(places, marks().apply { remove(id) }.toString())
        return Tale(id, name, 0, body.length, 0)
    }

    @Synchronized fun mark(id: String, at: Int, now: Long = System.currentTimeMillis()) {
        if (file(id).isFile) write(places, marks().put(id, JSONObject().put("at", at).put("read", now)).toString())
    }

    @Synchronized fun remove(id: String) { file(id).delete(); if (places.isFile) write(places, marks().apply { remove(id) }.toString()) }

    private fun write(to: File, text: String) {
        val part = File(to.path + ".part")
        part.writeText(text)
        part.renameTo(to)
    }
}
