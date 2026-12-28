package com.davnozdu.openvision.speech

import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The owner's program that reads books. To Android it is a speech engine, so that it is asked like any other; its voices made of a recording are among the rest. */
class Skaz(context: Context) : AutoCloseable {
    data class Voice(val name: String, val title: String, val own: Boolean)

    private val app = context.applicationContext
    private val ready = CompletableDeferred<Boolean>()
    private val asked = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val lock = Mutex()
    @Volatile private var tts: TextToSpeech? = null
    private var chosen = ""
    private var count = 0
    @Volatile private var stops = 0
    /** Skaz itself did not manage the last phrase; false when it was only told to stop. */
    @Volatile var refused = false
        private set

    // Android quietly takes another engine when the one that was asked for is missing.
    val installed get() = try { app.packageManager.getPackageInfo(PACKAGE, 0); true } catch (_: PackageManager.NameNotFoundException) { false }

    private suspend fun engine(): TextToSpeech? {
        if (!installed) return null
        val engine = tts ?: TextToSpeech(app, { ready.complete(it == TextToSpeech.SUCCESS) }, PACKAGE).also {
            tts = it
            it.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String) {}
                override fun onDone(id: String) { asked.remove(id)?.complete(true) }
                @Deprecated("Deprecated in Java") override fun onError(id: String) { asked.remove(id)?.complete(false) }
                override fun onError(id: String, code: Int) { Log.w(TAG, "refused: $code"); asked.remove(id)?.complete(false) }
                override fun onStop(id: String, interrupted: Boolean) { asked.remove(id)?.complete(false) }
            })
        }
        return engine.takeIf { withTimeoutOrNull(START_MS) { ready.await() } == true }
    }

    /** Those of the model that is chosen in Skaz; the ones made of a recording come first. */
    suspend fun voices(): List<Voice> = withContext(Dispatchers.IO) {
        lock.withLock { names() }.map { Voice(it, title(it), own(it)) }.sortedBy { !it.own }
    }

    private suspend fun names() = engine()?.voices?.map { it.name }?.filter { it.startsWith(RUSSIAN) }?.sorted().orEmpty()

    /** 48 kHz mono, or null when Skaz does not answer in time or was stopped. */
    suspend fun say(text: String, voice: String, ms: Long = PATIENCE_MS + text.length * EACH_MS): ShortArray? {
        val before = stops
        return made(text, voice, ms).also { refused = it == null && before == stops }
    }

    private suspend fun made(text: String, voice: String, ms: Long): ShortArray? = withContext(Dispatchers.IO) {
        lock.withLock {
            val engine = engine() ?: return@withLock null
            if (chosen != voice) {
                val one = engine.voices?.firstOrNull { it.name == voice }
                if (one == null || engine.setVoice(one) != TextToSpeech.SUCCESS) { Log.w(TAG, "no such voice now"); return@withLock null }
                chosen = voice
            }
            val began = System.nanoTime()
            val id = "raya:${++count}"
            val file = File(app.cacheDir, "skaz.wav")
            val done = CompletableDeferred<Boolean>().also { asked[id] = it }
            try {
                if (engine.synthesizeToFile(text, Bundle(), file, id) != TextToSpeech.SUCCESS) return@withLock null
                val whole = withTimeoutOrNull(ms) { done.await() }
                if (whole == null) { Log.w(TAG, "too slow: ${text.length} letters in $ms ms"); engine.stop() }
                if (whole != true) return@withLock null
                Wav.mono(file.readBytes())?.also { Log.i(TAG, "${text.length} letters: ${it.size / (NativeTts.RATE / 1000)} ms of speech in ${(System.nanoTime() - began) / 1_000_000} ms") }
            } catch (e: IOException) { Log.w(TAG, "no sound came", e); null } finally { asked.remove(id); file.delete() }
        }
    }

    /** What is being made now is not wanted any more. */
    fun stop() { stops++; if (asked.isNotEmpty()) tts?.stop() }
    override fun close() { tts?.shutdown(); tts = null }

    companion object {
        const val PACKAGE = "com.davnozdu.supertonic.tts.fork"
        private const val TAG = "SkazVoice"
        private const val RUSSIAN = "ru-supertonic-"
        private const val OWN = "my_"
        private const val START_MS = 8_000L
        private const val PATIENCE_MS = 6_000L
        private const val EACH_MS = 60L

        fun own(name: String) = name.removePrefix(RUSSIAN).startsWith(OWN)
        /** «ru-supertonic-my_Папа_a1b2c3» → «Папа». */
        fun title(name: String) = name.removePrefix(RUSSIAN).let { if (it.startsWith(OWN)) it.removePrefix(OWN).replace(Regex("_[0-9a-f]{6}$"), "") else it }
            .replace('_', ' ').trim().replaceFirstChar { it.uppercaseChar() }
    }
}
