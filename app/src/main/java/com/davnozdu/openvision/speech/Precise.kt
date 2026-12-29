package com.davnozdu.openvision.speech

import android.content.Context
import android.os.Process
import android.util.Log
import com.davnozdu.openvision.text.ModelAnswer
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** The second, more exact hearing of a phrase, on a thread of its own. It begins in the pause after the last word, while the listener still
 * waits whether more will be said, so mostly nobody waits for it. */
class Precise(context: Context, private val own: () -> List<String>) : AutoCloseable {
    private val worker = Executors.newSingleThreadExecutor { r -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY); r.run() }, "precise") }
    private var engine: NativeGiga? = null
    private lateinit var words: List<String>
    private lateinit var names: Names
    private lateinit var common: List<String>
    private var known = emptyList<String>()
    private var early: Future<String?>? = null
    private var earlyFor = ""

    init {
        val weights = PreciseModel.open(context)
        worker.execute {
            try {
                fun asset(name: String) = context.assets.open(name).bufferedReader().use { it.readText() }
                words = Guesses.words(asset("gigaam_vocab.txt"))
                common = asset("gigaam_terms.txt").lines().filter { it.isNotBlank() }
                known = own()
                names = Names(known, common, words)
                val began = System.nanoTime()
                // The first time the weights are read from the storage: better now than with the first phrase.
                engine = NativeGiga(weights ?: error("no model"), THREADS).also { it.hear(ShortArray(NativeAsr.RATE), names) }
                Log.i(TAG, "ready in ${(System.nanoTime() - began) / 1_000_000} ms")
            } catch (e: Exception) { Log.w(TAG, "no exact hearing", e) } catch (e: LinkageError) { Log.w(TAG, "no exact hearing", e) } finally { weights?.close() }
        }
    }

    /** The phrase seems to be over; [heard]: its words so far. The same words are not heard twice. */
    fun ahead(heard: String, pcm: () -> ShortArray) {
        val key = ModelAnswer.plain(heard)
        if (early != null && key == earlyFor) return
        early?.cancel(false)
        earlyFor = key
        early = hear(pcm())
    }

    /** What was really said, or null when it is not known in time. */
    fun finish(heard: String, pcm: () -> ShortArray): String? {
        val began = System.nanoTime()
        ahead(heard, pcm)
        val task = early ?: return null
        forget()
        return try { task.get(PATIENCE_MS, TimeUnit.MILLISECONDS).also { Log.i(TAG, "waited ${(System.nanoTime() - began) / 1_000_000} ms") } }
            catch (_: TimeoutException) { Log.i(TAG, "too slow"); task.cancel(false); null }
            catch (e: ExecutionException) { Log.w(TAG, "not heard", e.cause); null }
            catch (_: CancellationException) { null }
    }

    fun forget() { early = null; earlyFor = "" }

    private fun hear(pcm: ShortArray): Future<String?> = worker.submit<String?> {
        val began = System.nanoTime()
        // Something may have been learned since; she can listen for days.
        if (engine != null) own().let { if (it != known) { known = it; names = Names(it, common, words) } }
        engine?.let { e -> Guesses.text(e.hear(pcm, names).map { words[it] }) }
            ?.also { Log.i(TAG, "${pcm.size / (NativeAsr.RATE / 1000)} ms of speech in ${(System.nanoTime() - began) / 1_000_000} ms") }
    }

    override fun close() {
        early?.cancel(false)
        worker.execute { engine?.close(); engine = null }
        worker.shutdown()
    }

    private companion object {
        const val TAG = "Precise"
        /** The two fastest cores: with four threads the slower ones hold the others up (measured on a Snapdragon 8 Elite Gen 5). */
        const val THREADS = 2
        const val PATIENCE_MS = 1500L
    }
}

/** The sound of the phrase that is being said, with a little before its first word. */
class PhraseSound(private val before: Int = NativeAsr.RATE * 2, private val most: Int = NativeAsr.RATE * 40) {
    private var pcm = ShortArray(before * 2)
    private var size = 0
    /** Longer than can be heard at once. */
    var tooLong = false
        private set

    /** [speaking]: words have been recognised already; until then only the last moments are kept. */
    fun add(chunk: ShortArray, n: Int, speaking: Boolean) {
        if (tooLong) return
        if (!speaking && size + n > before) { val drop = minOf(size, size + n - before); System.arraycopy(pcm, drop, pcm, 0, size - drop); size -= drop }
        if (size + n > most) { tooLong = true; return }
        if (size + n > pcm.size) pcm = pcm.copyOf(minOf(most, maxOf(pcm.size * 2, size + n)))
        System.arraycopy(chunk, 0, pcm, size, n)
        size += n
    }

    /** Somebody talks without a pause: what there is should be taken now. */
    val long get() = size > NativeAsr.RATE * 25

    /** The phrase is over, but the next one may have begun this very moment. */
    fun next() { val keep = minOf(size, NativeAsr.RATE * 2 / 5); System.arraycopy(pcm, size - keep, pcm, 0, keep); size = keep; tooLong = false }

    fun all(): ShortArray = pcm.copyOf(size)
    fun clear() { size = 0; tooLong = false }
}
