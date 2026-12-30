package com.davnozdu.openvision.speech

/** How long nobody has spoken. A voice stands out from the quietest of late and is not lost beside the loudest: from across a room
 * it comes at a level of 20, from near the mouth at 4000, so no fixed level tells it. */
class Quiet {
    private var floor = -1f
    private var top = 0f
    /** Everybody counts, not only the one who is near: at a meeting, in a talk that is translated. */
    var everyone = false
    private val near get() = top * if (everyone) FAR else NEAR
    /** Since the voice was last heard. */
    var ms = 0; private set
    /** How long it has been heard in this phrase. */
    var voiced = 0; private set

    /** [level]: how loud the last [audioMs] were. */
    fun accept(level: Int, audioMs: Int) {
        // It falls to the quietest at once and climbs slowly, so that a long phrase does not become the silence.
        floor = if (floor < 0 || level < floor) level.toFloat() else floor + (level - floor) * minOf(1f, audioMs / CLIMB_MS)
        top = maxOf(level.toFloat(), top * (1 - minOf(1f, audioMs / FADE_MS)))
        if (level > maxOf(floor * ABOVE, near, LEAST)) { ms = 0; voiced += audioMs } else ms += audioMs
    }

    /** There is no steady noise in which the end of the last word may be lost. */
    val clear: Boolean get() = !everyone && floor * ABOVE <= near

    /** The next phrase begins. */
    fun next() { voiced = 0 }

    override fun toString() = "loudest ${top.toInt()}, quietest ${floor.toInt()}"

    private companion object {
        const val CLIMB_MS = 30_000f
        const val FADE_MS = 5_000f
        const val LEAST = 10f
        const val ABOVE = 2.5f
        /** Beside the voice of the owner a television or people nearby are no voice. With them 15 dB quieter 15 questions of 24 found no end before, now 4. */
        const val NEAR = 0.3f
        const val FAR = 0.05f
    }
}
