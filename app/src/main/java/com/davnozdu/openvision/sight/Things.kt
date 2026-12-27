package com.davnozdu.openvision.sight

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.util.Log
import com.davnozdu.openvision.Idle
import com.davnozdu.openvision.text.Mode
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Knows things by their look, on the phone and at once: SigLIP 2 B/32 of Google (Apache-2.0), its half that sees. The other half, which reads,
 * has done its work already: assets/things.bin holds what the 517 names of things.txt mean to it (tools/things.py makes both). It does not know
 * makers and models. Chosen by measurement: docs/superpowers/specs/2026-12-27-what-is-it-design.md; the int8 file of the same model is broken. */
object Things {
    private const val TAG = "Things"
    private val part = Part("things-q4.onnx", 69_938_403, "9e82237d9a1d89948502aff9df02129c28698d793e01f15f62e2267682615499",
        "https://huggingface.co/onnx-community/siglip2-base-patch32-256-ONNX/resolve/7efccb86b5b6601bfe9e14326e1c11b40b68d44c/onnx/vision_model_q4.onnx")
    private const val SIDE = 256
    private const val THREADS = 2
    /** One step of things.bin, and how the model turns nearness into certainty. */
    private const val STEP = 0.00552274f
    private const val SCALE = 111.833f
    private const val BIAS = -16.767f
    /** From here up 12 names of 14 were right on 123 pictures, a little lower many are not: only a hint for the eyes. */
    private const val SURE = -1.5f
    /** On the same pictures no thing was taken for a wall or a floor from here up. */
    private const val IDLE = -4f
    /** On 96 labelled pictures a place that led by so much was always the right one, but for the flea market: five times a shop or a museum was taken
     * for it. So that one is never chosen by the phone alone. */
    private const val LEAD = 2.5f

    /** [name]: what it looks like, empty when in doubt. [idle]: a wall, the floor or a person, which nobody asks the price of.
     * [place]: what kind of place it looks like, null when in doubt or when it is nothing of the kind. */
    class Glimpse(private val likeness: FloatArray, val name: String, val idle: Boolean, val place: Mode?) {
        /** The same thing from a slightly different side: on 70 pairs above this it always was, and below it never. */
        fun same(other: Glimpse): Boolean { var sum = 0f; for (i in likeness.indices) sum += likeness[i] * other.likeness[i]; return sum > 0.75f }
    }

    private val thread = Executors.newSingleThreadExecutor { Thread(it, "things") }.asCoroutineDispatcher()
    private val own = CoroutineScope(thread + SupervisorJob())
    /** [kinds]: to which place each row of [places] belongs. */
    private class Engine(val session: OrtSession, val names: List<String>, val meanings: ByteArray, val kinds: List<Mode>, val places: ByteArray)
    private var engine: Engine? = null

    private fun folder(context: Context) = File(context.noBackupFilesDir, "things")
    fun ready(context: Context) = part.here(folder(context))
    suspend fun fetch(context: Context, onPercent: (Int) -> Unit) = Part.fetch(folder(context), listOf(part), onPercent)

    fun warm(context: Context) { own.launch { if (open(context) != null) idle.used(context) } }
    private val idle = Idle(TAG, own) { engine?.session?.close(); engine = null }

    private fun open(context: Context): Engine? {
        engine?.let { return it }
        if (!ready(context)) return null
        val began = SystemClock.elapsedRealtime()
        return try {
            val names = context.assets.open("things.txt").bufferedReader().use { it.readText() }.trimEnd('\n').split('\n')
            val meanings = context.assets.open("things.bin").use { it.readBytes() }
            val session = OrtSession.SessionOptions().use { it.setIntraOpNumThreads(THREADS); OrtEnvironment.getEnvironment().createSession(File(folder(context), part.name).path, it) }
            val kinds = context.assets.open("kinds.txt").bufferedReader().use { it.readText() }.trimEnd('\n').split('\n').map { Mode.of(it.substringBefore('|')) }
            val places = context.assets.open("kinds.bin").use { it.readBytes() }
            Engine(session, names, meanings, kinds, places).also { engine = it; Log.i(TAG, "model loaded in ${SystemClock.elapsedRealtime() - began} ms") }
        } catch (e: OrtException) { Log.w(TAG, "model", e); null
        } catch (e: IOException) { Log.w(TAG, "names", e); null
        } catch (e: LinkageError) { Log.w(TAG, "no engine", e); null }
    }

    /** Null when the model is not there. */
    suspend fun look(context: Context, picture: Bitmap): Glimpse? = withContext(thread) {
        val e = open(context) ?: return@withContext null
        idle.used(context)
        val began = SystemClock.elapsedRealtime()
        try {
            val like = input(picture).use { x -> e.session.run(mapOf("pixel_values" to x), setOf("pooler_output")).use { r -> (r.get(0) as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also { b.get(it) } } } }
            var length = 0f
            for (v in like) length += v * v
            length = sqrt(length)
            for (i in like.indices) like[i] /= length
            fun near(meanings: ByteArray, row: Int): Float { var sum = 0f; val from = row * like.size; for (i in like.indices) sum += like[i] * meanings[from + i]; return sum * STEP * SCALE + BIAS }
            var best = 0; var sure = -Float.MAX_VALUE
            for (n in e.names.indices) near(e.meanings, n).let { if (it > sure) { sure = it; best = n } }
            val places = HashMap<Mode, Float>()
            for (n in e.kinds.indices) near(e.places, n).let { places[e.kinds[n]] = maxOf(it, places[e.kinds[n]] ?: -Float.MAX_VALUE) }
            val (first, second) = places.entries.sortedByDescending { it.value }.let { it[0] to it[1] }
            val place = first.key.takeIf { first.value - second.value >= LEAD && it != Mode.TALK && it != Mode.FLEA }
            val name = e.names[best]
            Log.i(TAG, "$name ${"%.1f".format(sure)}, ${first.key} by ${"%.1f".format(first.value - second.value)}, ${SystemClock.elapsedRealtime() - began} ms")
            Glimpse(like, if (sure >= SURE && name.length > 1) name else "", name == "!" && sure >= IDLE, place)
        } catch (ex: OrtException) { Log.w(TAG, "not seen", ex); null }
    }

    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)

    /** Red, green, blue, one after another, squeezed into a square, as this model learnt them. */
    private fun input(from: Bitmap): OnnxTensor {
        // In halves first: at once, dots would be left out.
        var now = from
        while (now.width >= 2 * SIDE && now.height >= 2 * SIDE && now.width > SIDE && now.height > SIDE) {
            val next = Bitmap.createBitmap(maxOf(SIDE, now.width / 2), maxOf(SIDE, now.height / 2), Bitmap.Config.ARGB_8888)
            Canvas(next).drawBitmap(now, null, Rect(0, 0, next.width, next.height), smooth)
            if (now !== from) now.recycle()
            now = next
        }
        val square = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        Canvas(square).drawBitmap(now, null, Rect(0, 0, SIDE, SIDE), smooth)
        if (now !== from) now.recycle()
        val dots = IntArray(SIDE * SIDE).also { square.getPixels(it, 0, SIDE, 0, 0, SIDE, SIDE) }
        square.recycle()
        val out = ByteBuffer.allocateDirect(3 * SIDE * SIDE * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (shift in intArrayOf(16, 8, 0)) for (dot in dots) out.put((dot shr shift and 0xFF) / 127.5f - 1f)
        out.rewind()
        return OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), out, longArrayOf(1, 3, SIDE.toLong(), SIDE.toLong()))
    }
}
