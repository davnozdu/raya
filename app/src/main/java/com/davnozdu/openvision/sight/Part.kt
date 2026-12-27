package com.davnozdu.openvision.sight

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** A file of a model that comes from the net once: always the very same one, by its size and sum. */
class Part(val name: String, val size: Long, val sha: String, val url: String) {
    fun here(dir: File) = File(dir, name).length() == size

    companion object {
        /** Brings what is not there yet; [onPercent] while it comes. */
        suspend fun fetch(dir: File, parts: List<Part>, onPercent: (Int) -> Unit) = withContext(Dispatchers.IO) {
            dir.mkdirs()
            val all = parts.sumOf { it.size }
            var done = 0L
            for (part in parts) {
                val file = File(dir, part.name)
                if (part.here(dir)) { done += part.size; continue }
                val fresh = File(dir, part.name + ".part")
                val sum = MessageDigest.getInstance("SHA-256")
                val connection = URL(part.url).openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 15_000; connection.readTimeout = 30_000
                    if (connection.responseCode != 200) throw IOException("Сервер ответил ${connection.responseCode}")
                    var shown = -1
                    connection.inputStream.use { from -> fresh.outputStream().use { to ->
                        val piece = ByteArray(1 shl 16)
                        while (true) {
                            ensureActive()
                            val n = from.read(piece)
                            if (n < 0) break
                            to.write(piece, 0, n); sum.update(piece, 0, n); done += n
                            val percent = (done * 100 / all).toInt()
                            if (percent != shown) { shown = percent; onPercent(percent) }
                        }
                    } }
                    if (sum.digest().joinToString("") { "%02x".format(it) } != part.sha) throw IOException("Файл пришёл повреждённым")
                    if (!fresh.renameTo(file)) throw IOException("Файл не сохранился")
                } finally { connection.disconnect(); fresh.delete() }
            }
        }
    }
}
