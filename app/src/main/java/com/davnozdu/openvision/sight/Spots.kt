package com.davnozdu.openvision.sight

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** A line of text as it lies in the picture: its middle, the direction ([dx], [dy]) in which it runs, its length and height in points. */
data class Spot(val x: Float, val y: Float, val dx: Float, val dy: Float, val long: Float, val high: Float) {
    val left get() = x - reachX; val right get() = x + reachX
    val top get() = y - reachY; val bottom get() = y + reachY
    private val reachX get() = (abs(dx) * long + abs(dy) * high) / 2
    private val reachY get() = (abs(dy) * long + abs(dx) * high) / 2

    fun moved(byX: Float, byY: Float, scale: Float = 1f) = Spot(x * scale + byX, y * scale + byY, dx, dy, long * scale, high * scale)
}

/** A part of the picture. */
data class Zone(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
}

/** What can be told about the lines without reading them. */
object Spots {
    /** The limits of PP-OCRv6, from its own description. */
    private const val INK = 0.2f
    private const val SURE = 0.45f
    private const val GROW = 1.4f

    /** Out of the finder's map, where every point says how much it looks like text, the lines. */
    fun of(map: FloatArray, width: Int, height: Int): List<Spot> {
        val seen = BooleanArray(map.size)
        val stack = IntArray(map.size)
        val out = mutableListOf<Spot>()
        for (start in map.indices) {
            if (seen[start] || map[start] <= INK) continue
            var depth = 0
            stack[depth++] = start
            seen[start] = true
            var sum = 0.0
            var count = 0
            // Only the ends of each row can be corners of the hull.
            val rows = HashMap<Int, IntArray>()
            while (depth > 0) {
                val at = stack[--depth]
                val x = at % width; val y = at / width
                sum += map[at]; count++
                rows.getOrPut(y) { intArrayOf(x, x) }.let { if (x < it[0]) it[0] = x; if (x > it[1]) it[1] = x }
                for (ny in max(0, y - 1)..min(height - 1, y + 1)) for (nx in max(0, x - 1)..min(width - 1, x + 1)) {
                    val next = ny * width + nx
                    if (!seen[next] && map[next] > INK) { seen[next] = true; stack[depth++] = next }
                }
            }
            if (count < 9 || sum / count < SURE) continue
            val tight = around(hull(rows.flatMap { (y, ends) -> listOf(ends[0].toFloat() to y.toFloat(), ends[1].toFloat() to y.toFloat()) })) ?: continue
            // The map shows only the heart of a line; the letters reach farther.
            val long = tight.long + 1; val high = tight.high + 1
            if (min(long, high) < 3) continue
            val more = long * high * GROW / (2 * (long + high))
            out += tight.copy(long = long + 2 * more, high = high + 2 * more)
        }
        return out
    }

    private fun hull(points: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        val all = points.distinct().sortedWith(compareBy({ it.first }, { it.second }))
        if (all.size < 3) return all
        fun half(source: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
            val side = ArrayList<Pair<Float, Float>>()
            for (p in source) {
                while (side.size > 1) {
                    val a = side[side.size - 2]; val b = side[side.size - 1]
                    if ((b.first - a.first) * (p.second - a.second) - (b.second - a.second) * (p.first - a.first) > 0) break
                    side.removeAt(side.size - 1)
                }
                side += p
            }
            return side.dropLast(1)
        }
        return half(all) + half(all.reversed())
    }

    /** The smallest rectangle around these; it runs along whichever of its sides is nearer to the horizontal. */
    private fun around(hull: List<Pair<Float, Float>>): Spot? {
        if (hull.isEmpty()) return null
        var best: Spot? = null
        var least = Float.MAX_VALUE
        for (i in hull.indices) {
            val a = hull[i]; val b = hull[(i + 1) % hull.size]
            val length = hypot(b.first - a.first, b.second - a.second)
            var ux = if (length == 0f) 1f else (b.first - a.first) / length
            var uy = if (length == 0f) 0f else (b.second - a.second) / length
            if (abs(ux) < abs(uy)) { val t = ux; ux = -uy; uy = t }
            if (ux < 0) { ux = -ux; uy = -uy }
            var u0 = Float.MAX_VALUE; var u1 = -Float.MAX_VALUE; var v0 = Float.MAX_VALUE; var v1 = -Float.MAX_VALUE
            for ((x, y) in hull) {
                val u = x * ux + y * uy; val v = -x * uy + y * ux
                u0 = min(u0, u); u1 = max(u1, u); v0 = min(v0, v); v1 = max(v1, v)
            }
            val area = (u1 - u0 + 1) * (v1 - v0 + 1)
            if (area < least) {
                least = area
                val u = (u0 + u1) / 2; val v = (v0 + v1) / 2
                best = Spot(u * ux - v * uy, u * uy + v * ux, ux, uy, u1 - u0, v1 - v0)
            }
        }
        return best
    }

    /** Whether the text lies on its side: a line is long, and here the long ones stand upright. Null: these lines do not tell. */
    fun sideways(spots: List<Spot>): Boolean? {
        var along = 0f; var across = 0f
        for (s in spots) if (s.long >= 1.8f * s.high) along += s.long / s.high else if (s.high >= 1.8f * s.long) across += s.high / s.long
        return if (across > 4 && across > 1.5f * along) true else if (along > 4 && along > 1.5f * across) false else null
    }

    /** Where the text is, with a margin; the second, closer look goes only there. */
    fun zone(spots: List<Spot>, width: Int, height: Int): Zone? {
        if (spots.isEmpty()) return null
        val margin = max(width, height) / 25f
        return Zone((spots.minOf { it.left } - margin).toInt().coerceIn(0, width - 1), (spots.minOf { it.top } - margin).toInt().coerceIn(0, height - 1),
            (spots.maxOf { it.right } + margin).toInt().coerceIn(1, width), (spots.maxOf { it.bottom } + margin).toInt().coerceIn(1, height))
    }

    /** How much closer the phone's camera should come: until the letters are large enough, but the greater part of the text stays in the
     * picture. What is at the edges, the keys under a screen or the next poster, may go. It comes closer only to the middle.
     * [photo]: the height of the picture that will be taken; 1: it is good as it is. */
    fun closer(spots: List<Spot>, width: Int, height: Int, photo: Int, most: Float): Float {
        val lines = spots.filter { it.long >= 1.8f * it.high || it.high >= 1.8f * it.long }
        if (lines.isEmpty()) return 1f
        val high = lines.map { min(it.long, it.high) }.sorted()[lines.size / 2] / height * photo
        val all = lines.sumOf { (it.long * it.high).toDouble() }
        var tenths = (min(most, 5f) * 10).toInt()
        while (tenths >= 12) {
            val zoom = tenths / 10f
            val reach = 0.48f / zoom
            if (high * zoom <= LETTERS && lines.sumOf { if (inside(it, width, height, reach)) (it.long * it.high).toDouble() else 0.0 } >= MOST * all) return zoom
            tenths--
        }
        return 1f
    }

    private fun inside(s: Spot, width: Int, height: Int, reach: Float) =
        s.left / width >= 0.5f - reach && s.right / width <= 0.5f + reach && s.top / height >= 0.5f - reach && s.bottom / height <= 0.5f + reach

    private const val MOST = 0.75
    /** A line this high is read without mistakes, as measured; more gains nothing. */
    private const val LETTERS = 66f
}
