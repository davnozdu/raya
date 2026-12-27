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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/** The weights of GigaAM-Dev. They are too big for the APK, which is fetched anew with every build, so they are fetched once, by a button. */
object PreciseModel {
    const val SIZE = 250_668_416L
    private const val TAG = "Precise"
    private const val FROM = "https://github.com/davnozdu/raya/releases/download/models-1/gigaam_dev_v4.gamc"
    private const val SHA256 = "769ea872386bb1365bff867caabcb98066b2f6332c7f7c683e60206188277742"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    /** How the fetching goes; empty: nothing to tell. */
    val state = MutableStateFlow("")

    fun file(context: Context) = File(context.noBackupFilesDir, "speech/gigaam_dev_v4.gamc")
    fun here(context: Context) = file(context).length() == SIZE

    /** Goes on although the settings are left; what has come already is kept for the next time. */
    @Synchronized fun fetch(context: Context) {
        if (job?.isActive == true || here(context)) return
        val target = file(context)
        job = scope.launch {
            state.value = "Начинаю…"
            state.value = try { load(target); "" } catch (e: IOException) { Log.w(TAG, "not fetched", e); e.message?.takeIf { it.startsWith("Модель") } ?: "Связь прервалась. Нажмите ещё раз, скачивание продолжится." }
        }
    }

    @Synchronized fun remove(context: Context) {
        job?.cancel(); job = null
        file(context).delete()
        part(file(context)).delete()
        state.value = ""
    }

    private fun part(target: File) = File(target.path + ".part")

    private suspend fun load(target: File) {
        val part = part(target)
        target.parentFile!!.mkdirs()
        if (part.length() > SIZE) part.delete()
        if (target.parentFile!!.usableSpace < SIZE - part.length() + 100_000_000) throw IOException("Модель не помещается: нужно 350 МБ свободного места")
        if (part.length() < SIZE) {
            val from = part.length()
            val connection = (URL(FROM).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000; readTimeout = 30_000
                if (from > 0) setRequestProperty("Range", "bytes=$from-")
            }
            try {
                val code = connection.responseCode
                if (code != 200 && code != 206) throw IOException("HTTP $code")
                RandomAccessFile(part, "rw").use { to ->
                    var done = if (code == 206) from else 0L
                    to.setLength(done); to.seek(done)
                    var shown = -1L
                    connection.inputStream.use { input ->
                        val buffer = ByteArray(1 shl 16)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            to.write(buffer, 0, n); done += n
                            if (done * 100 / SIZE != shown) { shown = done * 100 / SIZE; state.value = "Скачиваю: $shown %" }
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
        if (digest.digest().joinToString("") { "%02x".format(it) } != SHA256) {
            // Cut short: the rest comes the next time. Whole but wrong: from the beginning.
            if (part.length() >= SIZE) { part.delete(); throw IOException("Модель скачалась с ошибкой, попробуйте ещё раз") }
            throw IOException("cut short")
        }
        if (!part.renameTo(target)) throw IOException("Модель не сохранилась")
        Log.i(TAG, "the model is here")
    }
}
