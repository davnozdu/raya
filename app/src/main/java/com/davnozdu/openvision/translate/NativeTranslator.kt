package com.davnozdu.openvision.translate

import android.system.Os

internal object NativeTranslator {
    /** Told of everything written so far; false ends the work. */
    fun interface Ear { fun on(text: ByteArray): Boolean }

    /** [libs]: the folder where the neural unit finds its own part of the engine. To be called before anything else. */
    fun load(libs: String) {
        Os.setenv("ADSP_LIBRARY_PATH", libs, true)
        System.loadLibrary("translator")
    }

    @JvmStatic external fun nativeOpen(path: String, device: String?, threads: Int): Long
    @JvmStatic external fun nativeRun(handle: Long, ask: ByteArray, to: Ear): ByteArray?
    @JvmStatic external fun nativeClose(handle: Long)
}
