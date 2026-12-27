package com.davnozdu.openvision.sight

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.os.SystemClock
import android.util.Log
import com.davnozdu.openvision.camera.Photo
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Reads text in pictures on the phone, without the cloud: PP-OCRv6 (Apache-2.0) finds the lines, one reader knows the Latin letters of
 * Europe, the other the Cyrillic ones. Why these and why nothing is enlarged by a network: docs/superpowers/specs/2026-12-27-text-in-pictures-design.md */
object TextReader {
    private const val TAG = "TextReader"
    private class Part(val name: String, val size: Long, val sha: String, val url: String)
    /** Twice as quick as [finder] and nearly as good at telling where there is text at all. */
    private val glancer = Part("glance.onnx", 1_780_590, "193bab7a04fca699a6c82e6abb5b81bdb28177f0abd4062552b04908dafb19f8",
        "https://huggingface.co/PaddlePaddle/PP-OCRv6_tiny_det_onnx/resolve/2ba1506c0380b8f0b03dd142459aac66d4421f6c/inference.onnx")
    private val finder = Part("find.onnx", 9_880_512, "d73e0058b7a8086bbd57f3d10b8bcd4ff95363f67e06e2762b5e814fe9c9410e",
        "https://huggingface.co/PaddlePaddle/PP-OCRv6_small_det_onnx/resolve/28fe5895c24fd108c19eb3e8479f4ab385fbfc62/inference.onnx")
    private val latin = Part("latin.onnx", 21_159_378, "5435fd747c9e0efe15a96d0b378d5bd157e9492ed8fd80edf08f30d02fa24634",
        "https://huggingface.co/PaddlePaddle/PP-OCRv6_small_rec_onnx/resolve/b8f84f0b80c529de40b4fbb3544b84fa7233a513/inference.onnx")
    private val cyrillic = Part("cyrillic.onnx", 12_520_635, "2a65cb1e61be839195045783d6d85413374232cbaa7c9713a0c163c0ebf76e53",
        "https://huggingface.co/metrika-labs/PP-OCRv6_small_rec_cyrillic_onnx/resolve/38d4ce346f2308f392bda631ace4046ad977fb67/inference.onnx")
    private val parts = listOf(glancer, finder, latin, cyrillic)

    /** On the user's phone two were as quick as four or eight: the two quickest cores do the work. */
    private const val THREADS = 2
    /** The longer side of the picture for the first look and for the closer one: 1600 and 1920 find nearly as much as 1920 and 2624, in half the time. */
    private const val GLANCE = 1600
    private const val CLOSER = 1920
    private const val LINES = 90
    private const val IDLE_MS = 180_000L
    private const val HIGH = 48

    private val thread = Executors.newSingleThreadExecutor { Thread(it, "reading") }.asCoroutineDispatcher()
    private val own = CoroutineScope(thread + SupervisorJob())
    private var idle: Job? = null

    private class Reader(val session: OrtSession, val alphabet: List<String>)
    private class Engine(val glance: OrtSession, val find: OrtSession, val readers: List<Reader>)
    private var engine: Engine? = null

    private fun folder(context: Context) = File(context.noBackupFilesDir, "reading")
    fun ready(context: Context) = parts.all { File(folder(context), it.name).length() == it.size }

    /** Brings the models once; [onPercent] while they come. */
    suspend fun fetch(context: Context, onPercent: (Int) -> Unit) = withContext(Dispatchers.IO) {
        val dir = folder(context).apply { mkdirs() }
        val all = parts.sumOf { it.size }
        var done = 0L
        for (part in parts) {
            val file = File(dir, part.name)
            if (file.length() == part.size) { done += part.size; continue }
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

    suspend fun remove(context: Context) = withContext(thread) { shut(); folder(context).deleteRecursively() }

    /** Loads the models before the picture is there. */
    fun warm(context: Context) { own.launch { open(context); rest() } }
    fun release() { own.launch { idle?.cancel(); shut() } }

    /** The memory is given back some minutes after the last picture. */
    private fun rest() { idle?.cancel(); idle = own.launch { delay(IDLE_MS); shut() } }

    private fun shut() {
        engine?.let { e -> e.glance.close(); e.find.close(); e.readers.forEach { it.session.close() } }
        engine = null
    }

    private fun open(context: Context): Engine? {
        engine?.let { return it }
        if (!ready(context)) return null
        val began = SystemClock.elapsedRealtime()
        return try {
            val runtime = OrtEnvironment.getEnvironment()
            fun session(part: Part) = OrtSession.SessionOptions().use { it.setIntraOpNumThreads(THREADS); runtime.createSession(File(folder(context), part.name).path, it) }
            fun letters(name: String) = context.assets.open(name).bufferedReader().use { it.readText() }.split('\n').dropLast(1)
            Engine(session(glancer), session(finder), listOf(Reader(session(cyrillic), letters("letters_cyrillic.txt")), Reader(session(latin), letters("letters_latin.txt"))))
                .also { engine = it; Log.i(TAG, "models loaded in ${SystemClock.elapsedRealtime() - began} ms") }
        } catch (e: OrtException) { Log.w(TAG, "models", e); null
        } catch (e: IOException) { Log.w(TAG, "letters", e); null
        } catch (e: LinkageError) { Log.w(TAG, "no engine", e); null }
    }

    /** Where text is in a frame of the running camera; null when there is no reader. */
    suspend fun spots(context: Context, frame: Bitmap): List<Spot>? = own.async {
        try { open(context)?.let { find(it.glance, frame, Zone(0, 0, frame.width, frame.height), GLANCE) } } catch (e: OrtException) { Log.w(TAG, "frame", e); null } finally { rest() }
    }.await()

    /** The reading of one picture. It goes on aside, and what is read by now can be taken at any moment. */
    class Look internal constructor(private val scope: CoroutineScope) {
        internal lateinit var job: Job
        @Volatile internal var page: Bitmap? = null
        @Volatile internal var reading: Reading? = null

        /** Waits for the end of it, but no longer than [millis]. */
        suspend fun result(millis: Long): Reading? {
            if (millis > 0) withTimeoutOrNull(millis) { job.join() }
            val now = reading
            job.cancel()
            return now
        }

        /** The part of the picture with the text, upright and with every point of it. */
        suspend fun cut(): ByteArray? = withContext(Dispatchers.Default) {
            val from = page ?: return@withContext null
            val zone = reading?.zone ?: return@withContext null
            val part = Bitmap.createBitmap(from, zone.left, zone.top, zone.width, zone.height)
            ByteArrayOutputStream().also { part.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray().also { if (part !== from) part.recycle() }
        }

        fun close() { scope.launch { job.cancel(); job.join(); page?.recycle(); page = null } }
    }

    fun look(context: Context, photo: Photo): Look {
        val look = Look(own)
        look.job = own.launch {
            try { read(open(context) ?: return@launch, photo, look) { isActive }
            } catch (e: OrtException) { Log.w(TAG, "not read", e)
            } catch (e: IOException) { Log.w(TAG, "picture", e)
            } catch (e: OutOfMemoryError) { Log.w(TAG, "picture too large", e)
            } finally { rest() }
        }
        return look
    }

    private fun read(engine: Engine, photo: Photo, look: Look, goesOn: () -> Boolean) {
        val began = SystemClock.elapsedRealtime()
        fun ms() = SystemClock.elapsedRealtime() - began
        var page = photo.upright().also { look.page = it }
        val decoded = ms()
        if (!goesOn()) return
        fun all() = Zone(0, 0, page.width, page.height)
        var spots = find(engine.glance, page, all(), GLANCE)
        if (Spots.sideways(spots) == true) {
            // The head or the phone was held aslant. Which way: that is seen from the letters of the longest line.
            page = turned(page, 90).also { page.recycle(); look.page = it }
            spots = find(engine.glance, page, all(), GLANCE)
            val longest = spots.filter { it.long > 1.8f * it.high }.maxByOrNull { it.long }
            if (longest != null && best(engine, page, longest, true).second > best(engine, page, longest, false).second) {
                page = turned(page, 180).also { page.recycle(); look.page = it }
                spots = spots.map { it.copy(x = page.width - it.x, y = page.height - it.y) }
            }
            Log.i(TAG, "text lay on its side")
        }
        val zone = Spots.zone(spots, page.width, page.height)
        if (zone == null) { Log.i(TAG, "no text, ${ms()} ms"); look.reading = Reading(emptyList(), true, null); return }
        if (!goesOn()) return
        val seen = ms()
        find(engine.find, page, zone, CLOSER).let { if (it.isNotEmpty()) spots = it }
        val found = ms()
        // The largest and longest first: should the time run out, what matters is read, and not the keys or the small print.
        val lines = spots.filter { it.long >= it.high * 0.8f && it.high >= 8 }.sortedByDescending { it.high * it.long }.take(LINES)
        val done = mutableListOf<Read>()
        for ((i, line) in lines.withIndex()) {
            if (!goesOn()) break
            val (text, sure) = best(engine, page, line, false)
            done += Read(line, text, sure)
            look.reading = Reading(done.toList(), i == lines.size - 1, zone)
        }
        val r = look.reading
        Log.i(TAG, "picture $decoded ms, glance after $seen, found ${spots.size} after $found, read ${done.size} of ${lines.size} after ${ms()}, sure ${r?.certain?.size}, zone ${zone.width}x${zone.height} of ${page.width}x${page.height}${if (r?.small == true) ", too small" else ""}")
    }

    /** The reader that was the surer one last time, and the other only when it doubts. */
    private var lead = 0
    private fun best(engine: Engine, page: Bitmap, spot: Spot, upsideDown: Boolean): Pair<String, Float> {
        val line = line(page, spot, upsideDown)
        try {
            val first = letters(engine.readers[lead], line)
            if (first.second >= Reading.SURE) return first
            val second = letters(engine.readers[1 - lead], line)
            if (second.second <= first.second) return first
            if (second.second >= Reading.SURE) lead = 1 - lead
            return second
        } finally { line.recycle() }
    }

    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)

    private fun turned(from: Bitmap, degrees: Int) = Bitmap.createBitmap(from, 0, 0, from.width, from.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)

    /** [from], or its [zone], made smaller step by step: at once, points would be left out. */
    private fun smaller(from: Bitmap, zone: Zone, width: Int, height: Int): Bitmap {
        var now = from; var left = zone.left; var top = zone.top; var w = zone.width; var h = zone.height
        while (true) {
            val last = w < 2 * width || h < 2 * height
            val toW = if (last) width else w / 2; val toH = if (last) height else h / 2
            val next = Bitmap.createBitmap(toW, toH, Bitmap.Config.ARGB_8888)
            Canvas(next).drawBitmap(now, android.graphics.Rect(left, top, left + w, top + h), android.graphics.Rect(0, 0, toW, toH), smooth)
            if (now !== from) now.recycle()
            if (last) return next
            now = next; left = 0; top = 0; w = toW; h = toH
        }
    }

    private fun line(page: Bitmap, s: Spot, upsideDown: Boolean): Bitmap {
        val w = s.long.roundToInt().coerceIn(2, 8000); val h = s.high.roundToInt().coerceIn(2, 2000)
        val sign = if (upsideDown) -1 else 1
        val ux = s.dx * s.long / 2 * sign; val uy = s.dy * s.long / 2 * sign
        val vx = -s.dy * s.high / 2 * sign; val vy = s.dx * s.high / 2 * sign
        val at = Matrix().apply { setPolyToPoly(floatArrayOf(s.x - ux - vx, s.y - uy - vy, s.x + ux - vx, s.y + uy - vy, s.x - ux + vx, s.y - uy + vy), 0,
            floatArrayOf(0f, 0f, w.toFloat(), 0f, 0f, h.toFloat()), 0, 3) }
        val cut = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(cut).drawBitmap(page, at, smooth)
        return smaller(cut, Zone(0, 0, w, h), (HIGH.toFloat() * w / h).roundToInt().coerceIn(HIGH, 3200), HIGH).also { cut.recycle() }
    }

    /** Blue, green, red, one after another, as these models learnt them. The rest of [width] stays empty. */
    private fun input(from: Bitmap, width: Int, mean: FloatArray, spread: FloatArray): OnnxTensor {
        val w = from.width; val h = from.height
        val dots = IntArray(w * h).also { from.getPixels(it, 0, w, 0, 0, w, h) }
        val row = FloatArray(width)
        val out = ByteBuffer.allocateDirect(3 * width * h * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (c in 0..2) for (y in 0 until h) {
            for (x in 0 until w) row[x] = ((dots[y * w + x] shr (8 * c) and 0xFF) / 255f - mean[c]) / spread[c]
            out.put(row)
        }
        out.rewind()
        return OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), out, longArrayOf(1, 3, h.toLong(), width.toLong()))
    }

    private val seenMean = floatArrayOf(0.485f, 0.456f, 0.406f)
    private val seenSpread = floatArrayOf(0.229f, 0.224f, 0.225f)
    private val half = floatArrayOf(0.5f, 0.5f, 0.5f)

    private fun find(finder: OrtSession, page: Bitmap, zone: Zone, side: Int): List<Spot> {
        val k = min(1f, side.toFloat() / max(zone.width, zone.height))
        fun fit(n: Int) = max(32, (n * k / 32).roundToInt() * 32)
        val w = fit(zone.width); val h = fit(zone.height)
        val small = smaller(page, zone, w, h)
        val asked = input(small, w, seenMean, seenSpread)
        small.recycle()
        val map = asked.use { x -> finder.run(mapOf("x" to x)).use { floats(it) } }
        val sx = zone.width.toFloat() / w; val sy = zone.height.toFloat() / h
        // Both scales differ by less than one step of the grid.
        return Spots.of(map, w, h).map { it.copy(x = it.x * sx + zone.left, y = it.y * sy + zone.top, long = it.long * sx, high = it.high * sy) }
    }

    private fun floats(result: OrtSession.Result): FloatArray { val b = (result.get(0) as OnnxTensor).floatBuffer; return FloatArray(b.remaining()).also { b.get(it) } }

    private fun letters(reader: Reader, line: Bitmap): Pair<String, Float> {
        val kinds = reader.alphabet.size + 2
        val all = input(line, max(320, line.width), half, half).use { x -> reader.session.run(mapOf("x" to x)).use { floats(it) } }
        val steps = all.size / kinds
        val best = IntArray(steps); val chance = FloatArray(steps)
        for (i in 0 until steps) {
            var top = 0
            val from = i * kinds
            for (j in 1 until kinds) if (all[from + j] > all[from + top]) top = j
            best[i] = top; chance[i] = all[from + top]
        }
        return Reading.letters(best, chance, reader.alphabet)
    }
}
