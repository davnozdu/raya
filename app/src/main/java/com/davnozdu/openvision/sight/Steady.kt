package com.davnozdu.openvision.sight

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToInt

/** Tells when the hand that holds the phone has come to rest on something, once for each time, from coarse brightness alone. */
class Steady(private val still: Float = 4f, private val moved: Float = 12f, private val restMs: Long = 250) {
    private var last: IntArray? = null
    private var told: IntArray? = null
    private var since = 0L

    /** [sharp]: the camera says that the picture is. */
    fun feed(grid: IntArray, now: Long, sharp: Boolean): Boolean {
        val before = last
        last = grid
        if (before == null || apart(before, grid) > still) { since = now; return false }
        // Moving on slowly is no rest on the same thing, though each step is small.
        told?.let { if (apart(it, grid) <= moved) return false }
        if (!sharp || now - since < restMs) return false
        told = grid
        return true
    }

    /** What lies there is looked at anew. */
    fun again() { told = null }

    /** What lies there has been asked about by a touch: not once more by itself. */
    fun taken() { told = last }

    companion object {
        const val SIDE = 12
        private const val DOTS = 6

        /** How different two looks are; brighter or darker as a whole is no difference, the camera does that by itself. */
        fun apart(a: IntArray, b: IntArray): Float {
            val shift = b.average() - a.average()
            var sum = 0.0
            for (i in a.indices) sum += abs(b[i] - a[i] - shift)
            return (sum / a.size).toFloat()
        }

        /** Mean brightness of the fields of a [SIDE]×[SIDE] grid over [zone] of a frame of red, green, blue and a fourth byte. */
        fun grid(dots: ByteBuffer, row: Int, step: Int, zone: Zone): IntArray = IntArray(SIDE * SIDE) { n ->
            val left = zone.left + zone.width * (n % SIDE) / SIDE; val top = zone.top + zone.height * (n / SIDE) / SIDE
            var sum = 0
            for (i in 0 until DOTS * DOTS) {
                val at = (top + zone.height * (i / DOTS) / (SIDE * DOTS)) * row + (left + zone.width * (i % DOTS) / (SIDE * DOTS)) * step
                sum += (dots.get(at).toInt() and 0xFF) + 2 * (dots.get(at + 1).toInt() and 0xFF) + (dots.get(at + 2).toInt() and 0xFF)
            }
            sum / (4 * DOTS * DOTS)
        }

        /** The frame on the screen, in the middle of a picture of [width]×[height]; [lying]: the sensor gives the picture on its side. */
        fun frame(width: Int, height: Int, lying: Boolean): Zone {
            val across = if (lying) height else width; val along = if (lying) width else height
            val w = (across * WIDE).roundToInt(); val h = minOf(along, (across * WIDE * TALL).roundToInt())
            val zw = if (lying) h else w; val zh = if (lying) w else h
            val left = (width - zw) / 2; val top = (height - zh) / 2
            return Zone(left, top, left + zw, top + zh)
        }

        /** Of the width of the picture, and how much higher than wide the frame is. */
        const val WIDE = 0.86f
        const val TALL = 1.1f
    }
}
