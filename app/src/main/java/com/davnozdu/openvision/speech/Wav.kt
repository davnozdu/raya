package com.davnozdu.openvision.speech

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** What another speech engine has written into a file, in the form the [Speaker] plays. */
object Wav {
    /** 16-bit PCM of any rate, one or two channels → mono at [rate]; null when it is something else. */
    fun mono(bytes: ByteArray, rate: Int = NativeTts.RATE): ShortArray? {
        if (bytes.size < 44 || String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF") return null
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var channels = 0; var from = 0; var bits = 0
        var at = 12
        while (at + 8 <= bytes.size) {
            val name = String(bytes, at, 4, Charsets.US_ASCII)
            // A file that was not closed properly says nought or minus one here: then the rest of it is meant.
            val size = buffer.getInt(at + 4).let { if (it < 0 || at + 8L + it > bytes.size || name == "data" && it == 0) bytes.size - at - 8 else it }
            if (name == "fmt ") { channels = buffer.getShort(at + 10).toInt(); from = buffer.getInt(at + 12); bits = buffer.getShort(at + 22).toInt() }
            if (name == "data") {
                if (channels !in 1..2 || bits != 16 || from <= 0) return null
                val frames = size / 2 / channels
                val mono = ShortArray(frames) { i ->
                    val p = at + 8 + i * 2 * channels
                    if (channels == 1) buffer.getShort(p) else ((buffer.getShort(p) + buffer.getShort(p + 2)) / 2).toShort()
                }
                return resample(mono, from, rate)
            }
            at += 8 + size + (size and 1)
        }
        return null
    }

    /** A smooth curve through the samples: upwards only, as the engines give 24 or 44 kHz and the speaker takes 48. */
    fun resample(pcm: ShortArray, from: Int, to: Int): ShortArray {
        if (from == to || pcm.isEmpty()) return pcm
        fun at(i: Int) = pcm[i.coerceIn(0, pcm.size - 1)].toDouble()
        return ShortArray((pcm.size.toLong() * to / from).toInt()) { n ->
            val x = n.toDouble() * from / to
            val i = x.toInt(); val t = x - i
            val a = at(i - 1); val b = at(i); val c = at(i + 1); val d = at(i + 2)
            (b + t / 2 * (c - a + t * (2 * a - 5 * b + 4 * c - d + t * (3 * (b - c) + d - a)))).coerceIn(-32768.0, 32767.0).toInt().toShort()
        }
    }
}
