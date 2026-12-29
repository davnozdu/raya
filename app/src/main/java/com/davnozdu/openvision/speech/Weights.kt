package com.davnozdu.openvision.speech

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/** The weights of a model that is too big for the APK, which is fetched anew with every build: they are fetched once, by a button. */
open class Weights(private val tag: String, private val from: String, val size: Long, private val sha256: String, private val path: String) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    /** How the fetching goes; empty: nothing to tell. */
    val state = MutableStateFlow("")

    fun file(context: Context) = File(context.noBackupFilesDir, path)
    open fun here(context: Context) = file(context).length() == size

    /** Goes on although the settings are left; what has come already is kept for the next time. */
    @Synchronized fun fetch(context: Context) {
        if (job?.isActive == true || here(context)) return
        val target = file(context)
        job = scope.launch {
            state.value = "Начинаю…"
            state.value = try { persist(target); "" } catch (e: IOException) { Log.w(tag, "not fetched", e); e.message?.takeIf { it.startsWith("Модель") } ?: "Связь прервалась. Нажмите ещё раз, скачивание продолжится." }
        }
    }

    @Synchronized fun remove(context: Context) {
        job?.cancel(); job = null
        file(context).delete()
        part(file(context)).delete()
        state.value = ""
    }

    private fun part(target: File) = File(target.path + ".part")

    /** A gigabyte seldom comes in one go. */
    private suspend fun persist(target: File) {
        var left = 5
        while (true) try { return load(target) } catch (e: IOException) {
            if (e.message?.startsWith("Модель") == true || --left == 0) throw e
            Log.i(tag, "goes on after ${e.message}")
            delay(3_000)
        }
    }

    private suspend fun load(target: File) {
        val part = part(target)
        target.parentFile!!.mkdirs()
        if (part.length() > size) part.delete()
        if (target.parentFile!!.usableSpace < size - part.length() + 100_000_000) throw IOException("Модель не помещается: нужно ${(size - part.length() + 100_000_000) / 1_000_000} МБ свободного места")
        if (part.length() < size) {
            val had = part.length()
            val connection = (URL(from).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000; readTimeout = 30_000
                if (had > 0) setRequestProperty("Range", "bytes=$had-")
            }
            try {
                val code = connection.responseCode
                if (code != 200 && code != 206) throw IOException("HTTP $code")
                RandomAccessFile(part, "rw").use { to ->
                    var done = if (code == 206) had else 0L
                    to.setLength(done); to.seek(done)
                    var shown = -1L
                    connection.inputStream.use { input ->
                        val buffer = ByteArray(1 shl 16)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            to.write(buffer, 0, n); done += n
                            if (done * 100 / size != shown) { shown = done * 100 / size; state.value = "Скачиваю: $shown %" }
                        }
                    }
                }
            } finally { connection.disconnect() }
        }
        state.value = "Проверяю…"
        val digest = MessageDigest.getInstance("SHA-256")
        part.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) { coroutineContext.ensureActive(); val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        if (digest.digest().joinToString("") { "%02x".format(it) } != sha256) {
            // Cut short: the rest comes the next time. Whole but wrong: from the beginning.
            if (part.length() >= size) { part.delete(); throw IOException("Модель скачалась с ошибкой, попробуйте ещё раз") }
            throw IOException("cut short")
        }
        if (!part.renameTo(target)) throw IOException("Модель не сохранилась")
        Log.i(tag, "the model is here")
    }
}
