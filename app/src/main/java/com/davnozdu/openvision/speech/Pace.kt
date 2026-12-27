package com.davnozdu.openvision.speech

import android.os.SystemClock
import android.util.Log

/** How long the owner waits: every step since the last word that was recognised, in the log under «Pace». What was said is not written there. */
object Pace {
    private var since = 0L
    private val passed = mutableSetOf<String>()

    /** The phrase is over; its last word was recognised at [lastWordAt]. */
    @Synchronized fun heard(lastWordAt: Long) {
        since = lastWordAt
        passed.clear()
        step("phrase over")
    }

    /** Each step counts once for a phrase. */
    @Synchronized fun step(name: String) {
        val ms = SystemClock.elapsedRealtime() - since
        if (since != 0L && ms < LONGEST_MS && passed.add(name)) Log.i("Pace", "$name: $ms ms")
    }

    private var calledAt = 0L
    private val opened = mutableSetOf<String>()

    /** She was called while the microphone was shut: how long until it hears, and until the tone says so. */
    @Synchronized fun called() { calledAt = SystemClock.elapsedRealtime(); opened.clear() }

    @Synchronized fun opening(name: String) {
        val ms = SystemClock.elapsedRealtime() - calledAt
        if (calledAt != 0L && ms < OPENING_MS && opened.add(name)) Log.i("Pace", "opening, $name: $ms ms")
    }

    private const val OPENING_MS = 5_000L
    private const val LONGEST_MS = 60_000L
}
