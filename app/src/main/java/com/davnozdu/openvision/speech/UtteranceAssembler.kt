package com.davnozdu.openvision.speech

import org.json.JSONArray
import org.json.JSONObject

/** Joins tinyasr's events into whole utterances. The engine closes a sentence at every end of turn; people pause inside a question too, and what
 * they say after the pause becomes words only a second later. So it is silence that ends an utterance, not the lack of new words:
 * the less sure the engine is that the sentence is over, the longer the silence must be. Measured on 92 spoken commands with a pause in the
 * middle: at 0.5 s 2 of them are cut in two instead of 9, at 0.8 s 6 instead of 21, and the usual wait is 1.0 s instead of 1.3.
 * [grace]: how long to wait after these words; 300 and less for plain commands, more than 700 for those that promise more. */
class UtteranceAssembler(private val grace: (String) -> Int = { 700 }) {
    constructor(graceMs: Int) : this({ graceMs })

    private val done = StringBuilder()
    private var open = ""
    /** Since the last new word. */
    private var quietMs = 0
    private val quiet = Quiet()

    /** The engine has noticed a pause after the last word. */
    private var paused = false
    /** How sure it is that the sentence is over; below a half it keeps the words back for three seconds. */
    private var sure = 1f

    /** The words are here, and it is silent, but the engine still waits for more: see [close]. */
    val stuck: Boolean get() = open.isNotEmpty() && over()

    /** Several people talk, and none of them is a stranger. */
    var everyone by quiet::everyone
    /** How long somebody has been speaking since the last phrase ended, in words or not yet. */
    val voiced: Int get() = quiet.voiced
    /** For how long the owner has surely been silent at the end of what was heard; it stays when the phrase is over. */
    var tail = 0; private set
    /** For the log: how loud it is here. */
    val loudness: String get() = quiet.toString()

    private fun over(): Boolean {
        // The engine notices no pause while somebody else goes on talking nearby: then the silence of the owner is enough.
        if (live.isEmpty() || !paused && quietMs < MOST_MS && (everyone || quiet.voiced < VOICE_MS || quiet.ms < ALONE_MS)) return false
        val g = grace(live)
        // A voice that does not stand out from the noise: only the words are left to go by.
        if (quiet.voiced < VOICE_MS) return quietMs >= if (open.isEmpty()) g else MOST_MS
        return quietMs >= MOST_MS || quiet.ms >= silence(g) && (quietMs >= SETTLED_MS || g <= PLAIN)
    }

    private fun silence(g: Int): Int {
        if (g <= PLAIN) return if (open.isEmpty()) g + 400 else 900
        val usual = when { sure > 0.8f -> 900; sure > 0.5f -> 1300; sure >= 0.3f -> 1800; else -> 2400 }
        return if (g <= 700) usual else maxOf(usual, g + 400)
    }

    /** The language of the last words, when the session listens to several. */
    var language = "ru"

    /** What has been heard so far, for the screen and for interrupting. */
    val live: String get() = join(done.toString(), open)

    /** The words of a phrase that seems to be over: silence has come, and it is only waited whether more will be said. */
    val resting: String? get() = if (paused && live.isNotEmpty() && (quiet.ms >= RESTING_MS || quiet.voiced < VOICE_MS)) live else null

    /** [events] for the last [audioMs] of audio; returns a finished utterance or null. [level]: how loud that audio was. */
    fun accept(events: String?, audioMs: Int, level: Int = 0): String? {
        quietMs += audioMs
        quiet.accept(level, audioMs)
        tail = if (quiet.voiced >= VOICE_MS && quiet.clear) quiet.ms else 0
        if (events != null) take(JSONArray(events))
        if (open.isNotEmpty() || !over()) return null
        return done.toString().also { reset() }
    }

    private fun take(events: JSONArray) {
        var noticed = false
        for (i in 0 until events.length()) {
            val e = events.getJSONObject(i)
            when (e.optString("type")) {
                "language" -> language = e.optString("lang", language)
                "eou" -> { sure = e.optDouble("p", 1.0).toFloat(); paused = true; noticed = true }
                "commit" -> { append(words(e.optJSONArray("words"))); open = ""; quietMs = 0; paused = true; noticed = true }
                "partial" -> {
                    val now = join(words(e.optJSONArray("open")), words(e.optJSONArray("tail")))
                    if (now.isNotEmpty() && bare(now) != bare(open)) {
                        quietMs = 0
                        // The last word may be corrected in the pause itself.
                        if (!noticed && quiet.ms < LATE_MS) paused = false
                    }
                    open = now
                }
            }
        }
    }

    /** The phrase was ended by us: [events] with its last words. */
    fun close(events: String?): String? {
        if (events != null) take(JSONArray(events))
        val said = live.removeSuffix("...").trim()
        reset()
        return said.ifEmpty { null }
    }

    fun reset() { done.setLength(0); open = ""; quietMs = 0; paused = false; sure = 1f; quiet.next() }

    private fun bare(text: String) = text.filter { it.isLetterOrDigit() }.lowercase()

    private fun append(text: String) { val all = join(done.toString(), text); done.setLength(0); done.append(all) }

    private fun words(array: JSONArray?): String {
        val out = StringBuilder()
        for (i in 0 until (array?.length() ?: 0)) {
            val w: JSONObject = array!!.getJSONObject(i)
            if (out.isNotEmpty() && !w.optBoolean("join")) out.append(' ')
            out.append(w.optString("text"))
        }
        return out.toString()
    }

    private fun join(a: String, b: String) = if (a.isEmpty()) b else if (b.isEmpty()) a else "$a $b"

    private companion object {
        const val PLAIN = 300
        /** Shorter is a knock or a cough. */
        const val VOICE_MS = 240
        const val RESTING_MS = 160
        /** The last words may still be corrected. */
        const val SETTLED_MS = 240
        const val LATE_MS = 400
        const val ALONE_MS = 1200
        /** Nothing new for so long: whatever the microphone hears, it is not the owner's question. */
        const val MOST_MS = 3000
    }
}
