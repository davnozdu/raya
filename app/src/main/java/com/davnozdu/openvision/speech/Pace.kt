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
    private var touchedAt = 0L
    private val opened = mutableSetOf<String>()

    /** A finger came down on her button at [at]: from there on it is waited. */
    @Synchronized fun touched(at: Long) { if (at != 0L && at != touchedAt) { touchedAt = at; calledAt = at; opened.clear() } }

    /** She was called while the microphone was shut: how long until it hears, and until the tone says so. */
    @Synchronized fun called() {
        val now = SystemClock.elapsedRealtime()
        // By that finger, which has just been lifted.
        if (calledAt != touchedAt || now - touchedAt > OPENING_MS) { calledAt = now; opened.clear() }
        opening("called")
    }

    @Synchronized fun opening(name: String) {
        val ms = SystemClock.elapsedRealtime() - calledAt
        if (calledAt != 0L && ms < OPENING_MS && opened.add(name)) Log.i("Pace", "opening, $name: $ms ms")
    }

    private const val OPENING_MS = 5_000L
    private const val LONGEST_MS = 60_000L
}
