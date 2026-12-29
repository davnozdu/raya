package com.davnozdu.openvision.translate

import android.content.Context
import android.util.Log
import com.davnozdu.openvision.BuildConfig
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** The model itself. Lives in the process of [TranslatorService], everything on one thread. */
internal class Interpreter(private val context: Context) {
    private val phrases by lazy { Phrases(context.assets.open("phrases.tsv").bufferedReader().use { it.readLines() }) }
    /** What was translated last: while a text is being written only its end is new. */
    private val lately = object : LinkedHashMap<String, String>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 64
    }
    private var handle = 0L
    private var loaded = false
    /** Where the model runs. */
    var unit = ""; private set

    /** [onPart] gets everything written so far. [wanted] is asked all the time. */
    fun translate(text: String, from: Lang, to: Lang, wanted: () -> Boolean, onPart: (String) -> Unit): String {
        val whole = StringBuilder()
        // Of the whole text: a sentence by itself often does not tell.
        val manner = if (from == Lang.RU) Manner.of(text) else null
        for (piece in Pieces.of(text)) {
            whole.append(if (piece.text.isEmpty() || !Pieces.wordy(piece.text)) piece.text else word(piece.text, from, to, manner, wanted) { onPart(whole.toString() + it) }).append(piece.after)
        }
        return whole.toString()
    }

    private fun word(text: String, from: Lang, to: Lang, manner: Manner?, wanted: () -> Boolean, onPart: (String) -> Unit): String {
        if (to == Lang.RU) phrases.find(text, from)?.let { return it }
        val ask = Lang.ask(text, from, to, manner)
        lately[ask]?.let { return it }
        open()
        val began = System.nanoTime()
        val done = NativeTranslator.nativeRun(handle, ask.toByteArray()) { soFar -> if (soFar.isNotEmpty()) onPart(soFar.decodeToString().trim()); wanted() }
        if (!wanted()) throw CancellationException("not wanted any more")
        val result = done?.decodeToString()?.trim() ?: throw IOException("no translation")
        Log.i(TAG, "${text.length} characters in ${(System.nanoTime() - began) / 1_000_000} ms, $unit")
        lately[ask] = result
        return result
    }

    /** The neural unit first. If the process died on it twice, this build does not try it again. */
    fun open() {
        if (handle != 0L) return
        val model = TranslatorModel.file(context)
        if (!TranslatorModel.here(context)) throw IOException("no model")
        // The engine is built for processors that have it, others would stop at an unknown instruction.
        if (!File("/proc/cpuinfo").readText().contains("i8mm")) throw IOException("the processor is too old")
        if (!loaded) { NativeTranslator.load(context.applicationInfo.nativeLibraryDir); loaded = true }
        val began = System.nanoTime()
        val tries = File(model.parentFile, "tries")
        val build = BuildConfig.VERSION_CODE.toString()
        val failed = runCatching { tries.readText().split(' ').let { if (it[0] == build) it[1].toInt() else 0 } }.getOrDefault(0)
        if (failed < 2) {
            tries.writeText("$build ${failed + 1}")
            handle = NativeTranslator.nativeOpen(model.path, "HTP0", THREADS)
            // The unit is started only by the first work.
            if (handle != 0L && NativeTranslator.nativeRun(handle, Lang.ask("Ano", Lang.CS, Lang.RU).toByteArray()) { true } == null) shut()
            tries.delete()
            unit = "нейронный блок"
        }
        if (handle == 0L) { handle = NativeTranslator.nativeOpen(model.path, null, THREADS); unit = "процессор" }
        if (handle == 0L) throw IOException("the model did not open")
        Log.i(TAG, "opened in ${(System.nanoTime() - began) / 1_000_000} ms, $unit")
    }

    fun shut() { if (handle != 0L) NativeTranslator.nativeClose(handle); handle = 0L }

    private companion object {
        const val TAG = "Translator"
        const val THREADS = 4
    }
}
