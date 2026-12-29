package com.davnozdu.openvision.speech

/** Tells by loudness alone that somebody has spoken and fallen silent: in a language that the live engine does not know it may write no words at all. */
class Loud {
    private var floor = -1f
    private var voiced = 0
    private var quiet = 0
    val speaking get() = voiced >= ENOUGH_MS

    /** [level]: how loud the last [ms] were. True once, when the phrase is over. */
    fun accept(level: Int, ms: Int): Boolean {
        // It falls to the quietest at once and climbs slowly, so that a long phrase does not become the silence.
        floor = if (floor < 0 || level < floor) level.toFloat() else floor + (level - floor) * minOf(1f, ms / CLIMB_MS)
        if (level > maxOf(floor * 3, LEAST_VOICE)) { voiced += ms; quiet = 0 } else quiet += ms
        if (quiet < if (speaking) OVER_MS else SCRAP_MS) return false
        return speaking.also { next() }
    }

    fun next() { voiced = 0; quiet = 0 }

    private companion object {
        const val LEAST_VOICE = 200f
        /** Shorter is a knock or a cough. */
        const val ENOUGH_MS = 320
        const val OVER_MS = 960
        const val SCRAP_MS = 480
        const val CLIMB_MS = 30_000f
    }
}
