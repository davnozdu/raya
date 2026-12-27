package com.davnozdu.openvision

import android.os.SystemClock
import com.davnozdu.openvision.text.Clues
import com.davnozdu.openvision.text.Mode
import kotlinx.coroutines.flow.MutableStateFlow

/** Where the owner is by all that is known, for the camera screen and for the talk alike, see [Clues]. In memory only: nothing of it is written
 * down, and nothing is listened to for it but what is said to her anyway. */
object Situation {
    private val clues = Clues()
    /** What was said or chosen plainly. */
    val named = MutableStateFlow<Mode?>(null)
    /** Set while the screen «Что передо мной» is seen: it looks by itself then. */
    @Volatile var look: (() -> Unit)? = null

    /** «Где вы?» stands on the screen: one word is enough for an answer. */
    @Volatile var pending = false

    private val now get() = SystemClock.elapsedRealtime()

    @Synchronized fun name(mode: Mode?) { clues.name(mode?.takeIf { it != Mode.AUTO }, now); refresh() }
    /** Half an hour may be over. */
    @Synchronized fun refresh() { named.value = clues.named(now) }
    fun said(phrase: String): Mode? = if (pending) Mode.answered(phrase) else Mode.said(phrase)
    @Synchronized fun hear(phrase: String) { clues.hear(phrase, now) }
    @Synchronized fun see(mode: Mode, weight: Float = 1f) { clues.add(mode, weight, now) }
    @Synchronized fun where(): Mode? = clues.where(now)
    @Synchronized fun mayAsk() = clues.mayAsk(now)

    /** The one question, as narrow as it can be. */
    @Synchronized fun question(): String { clues.asked(now); return clues.doubt(now)?.let { (a, b) -> "Вы ${a.where} или ${b.where}?" } ?: "Где вы?" }

    /** For the AI in a talk. */
    @Synchronized fun told(): String {
        clues.where(now)?.let { return "\n" + it.voice }
        val (a, b) = clues.doubt(now) ?: return ""
        if (!clues.mayAsk(now)) return ""
        clues.asked(now)
        return "\nНеясно, где пользователь: ${a.where} или ${b.where}. Если от этого зависит ответ, один раз коротко спроси."
    }
}
