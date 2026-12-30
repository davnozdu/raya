package com.davnozdu.openvision.speech

import kotlin.math.abs

/** Makes quiet speech louder for the live engine, which mishears it: Android's microphone for recognition is quiet by its rules. Measured on spoken
 * commands with a third of their loudness: 19 % wrong words instead of 26, and none of them passed unheard. The exact model does not need it. */
class Louder {
    private var top = 0f
    private var gain = 0f
    private var out = ShortArray(0)

    /** The first [n] of [pcm], louder; valid until the next call. */
    fun of(pcm: ShortArray, n: Int): ShortArray {
        if (out.size < n) out = ShortArray(n)
        var peak = 0
        for (i in 0 until n) peak = maxOf(peak, abs(pcm[i].toInt()))
        top = maxOf(peak.toFloat(), top * (1 - n / FADE))
        val to = (TARGET / maxOf(top, 1f)).coerceIn(1f, MOST)
        // Louder little by little, quieter at once: a sudden shout must not be torn.
        val from = if (gain == 0f || to < gain) to else gain
        for (i in 0 until n) out[i] = (pcm[i] * (from + (to - from) * i / n)).toInt().coerceIn(-32768, 32767).toShort()
        gain = to
        return out
    }

    private companion object {
        const val TARGET = 0.35f * 32768
        const val MOST = 8f
        /** Ten seconds of sound. */
        const val FADE = NativeAsr.RATE * 10f
    }
}
