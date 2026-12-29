package com.davnozdu.openvision.speech

import android.os.ParcelFileDescriptor

/** GigaAM: hears a whole phrase at once, far better than the live engine. Every call must come from one thread. */
class NativeGiga(weights: ParcelFileDescriptor, threads: Int) : AutoCloseable {
    /** The file is mapped, so [weights] may be closed at once. */
    private var handle = nativeOpen(weights.fd, threads).also { check(it != 0L) { "Не открылась точная модель" } }
    private val words = nativeWords(handle)

    /** Numbers of the pieces of the text. */
    fun hear(pcm: ShortArray, names: Names): IntArray {
        val count = nativeHear(handle, pcm, pcm.size)
        check(count >= 0) { "the phrase was not recognised" }
        val odds = FloatArray(words)
        return Guesses.search(object : Transducer<FloatArray> {
            override val frames = count
            override val blank = words - 1
            override fun predict(state: FloatArray?, token: Int) = (state?.copyOf() ?: FloatArray(STATE)).also { nativePredict(handle, token, it) }
            override fun odds(frame: Int, state: FloatArray) = odds.also { nativeJoint(handle, frame, state, it) }
        }, names, MOST)
    }

    override fun close() {
        if (handle != 0L) nativeClose(handle)
        handle = 0L
    }

    private companion object {
        const val STATE = 3 * 320
        /** Tokens in one frame of 40 ms, as the model was trained. */
        const val MOST = 10

        init { System.loadLibrary("speech") }

        @JvmStatic private external fun nativeOpen(fd: Int, threads: Int): Long
        @JvmStatic private external fun nativeWords(handle: Long): Int
        @JvmStatic private external fun nativeHear(handle: Long, pcm: ShortArray, n: Int): Int
        @JvmStatic private external fun nativePredict(handle: Long, token: Int, state: FloatArray)
        @JvmStatic private external fun nativeJoint(handle: Long, frame: Int, state: FloatArray, out: FloatArray)
        @JvmStatic private external fun nativeClose(handle: Long)
    }
}
