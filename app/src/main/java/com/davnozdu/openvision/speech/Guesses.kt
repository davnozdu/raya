package com.davnozdu.openvision.speech

import kotlin.math.exp
import kotlin.math.ln1p
import kotlin.math.max
import kotlin.math.min

/** The decoder of a transducer, step by step. */
interface Transducer<S> {
    val frames: Int
    val blank: Int
    /** The state after this token; null: the beginning of the phrase. */
    fun predict(state: S?, token: Int): S
    /** Logarithms of the probabilities, valid until the next call. */
    fun odds(frame: Int, state: S): FloatArray
}

/** Names that are likely to be said, as a tree of letters: the model may build the same word of different pieces.
 * [own] are trusted always, the [common] ones only when the sound is almost as much for them. The same as src/beam.rs of LLM-dict. */
class Names(own: List<String>, common: List<String>, tokens: List<String>) {
    private class Node { val next = HashMap<Char, Int>(); var end = false; var own = false }

    /** Where a guess is inside a name. [node] below zero: in the middle of another word. */
    class Place(val node: Int, val pending: Float, val trusted: Boolean)

    private val nodes = arrayListOf(Node())
    private val pieces = tokens.map { t -> CharArray(t.length) { fold(t[it]) } }

    init {
        for ((name, mine) in own.map { it to true } + common.map { it to false }) {
            var at = 0
            for (c in name.trim()) at = nodes[at].next.getOrPut(fold(c)) { nodes += Node(); nodes.lastIndex }
            if (at != 0) nodes[at].let { it.end = true; it.own = it.own || mine }
        }
    }

    /** The most that [token] can add. */
    val most = FloatArray(pieces.size) { pieces[it].size * BONUS }

    /** The place after [token] and what it adds to the score. */
    fun advance(from: Place, token: Int): Pair<Place, Float> {
        var node = from.node; var pending = from.pending; var trusted = from.trusted
        var gain = 0f
        for (c in pieces[token]) {
            if (node >= 0) {
                if (node == 0 && c == ' ') continue
                val next = nodes[node].next[c]
                if (next != null) {
                    gain += BONUS; pending += BONUS; node = next
                    // The word is said; an ending after it takes nothing back.
                    if (nodes[next].end) { pending = 0f; trusted = trusted || nodes[next].own }
                    continue
                }
                gain -= pending; pending = 0f
            }
            // A name begins only where a word begins.
            node = if (c.isLetterOrDigit()) -1 else 0
        }
        return Place(node, pending, trusted) to gain
    }

    companion object {
        const val BONUS = 0.6f
        val START = Place(0, 0f, false)
        private fun fold(c: Char) = when (val l = c.lowercaseChar()) { 'ё' -> 'е'; '▁' -> ' '; else -> l }
    }
}

/** Follows four guesses at once and takes the likeliest. */
object Guesses {
    private const val BEAM = 4
    /** How much less likely by its sound a common name may be. */
    private const val MAX_DOUBT = 4f

    private class Guess<S>(val tokens: IntArray, var score: Float, val bonus: Float, val state: S, val place: Names.Place)
    private class Step(val from: Int, val token: Int, val score: Float, val bonus: Float, val place: Names.Place)

    fun <S> search(model: Transducer<S>, names: Names, most: Int): IntArray {
        val blank = model.blank
        var beam = listOf(Guess(IntArray(0), 0f, 0f, model.predict(null, blank), Names.START))
        for (frame in 0 until model.frames) {
            val done = ArrayList<Guess<S>>()
            var active = beam
            for (step in 0..most) {
                // Only the best few are kept, the best first: what cannot come among them is not even looked at.
                val grown = ArrayList<Step>(BEAM + 1)
                active.forEachIndexed { i, g ->
                    val odds = model.odds(frame, g.state)
                    finish(done, g, g.score + odds[blank])
                    if (step < most) for (token in odds.indices) {
                        val odd = odds[token]
                        if (token == blank || grown.size == BEAM && g.score + odd + names.most[token] <= grown[BEAM - 1].score) continue
                        val (place, gain) = names.advance(g.place, token)
                        val score = g.score + odd + gain
                        val at = grown.indexOfFirst { it.score < score }.let { if (it < 0) grown.size else it }
                        if (at == BEAM) continue
                        grown.add(at, Step(i, token, score, g.bonus + gain, place))
                        if (grown.size > BEAM) grown.removeAt(BEAM)
                    }
                }
                done.sortByDescending { it.score }
                val bar = if (done.size >= BEAM) done[BEAM - 1].score else Float.NEGATIVE_INFINITY
                val before = active
                active = grown.filter { it.score > bar }.map { Guess(before[it.from].tokens + it.token, it.score, it.bonus, model.predict(before[it.from].state, it.token), it.place) }
                if (active.isEmpty()) break
            }
            done.sortByDescending { it.score }
            beam = done.take(BEAM)
        }
        val best = beam.maxOf { it.score - it.bonus }
        return beam.filter { it.place.trusted || it.score - it.bonus >= best - MAX_DOUBT }.maxByOrNull { it.score - it.place.pending }?.tokens ?: IntArray(0)
    }

    /** The same words found in two ways are twice as likely. */
    private fun <S> finish(done: ArrayList<Guess<S>>, g: Guess<S>, score: Float) {
        val same = done.find { it.tokens.contentEquals(g.tokens) }
        if (same == null) { done += Guess(g.tokens, score, g.bonus, g.state, g.place); return }
        val high = max(same.score, score); val low = min(same.score, score)
        same.score = high + ln1p(exp(low - high))
    }

    /** The words of the model's list, «piece number» in every line. */
    fun words(list: String): List<String> = list.lineSequence().filter { it.isNotEmpty() }.mapIndexed { i, line ->
        require(line.substringAfterLast(' ').toInt() == i) { "bad list of words" }
        line.substringBeforeLast(' ').replace('▁', ' ')
    }.toList()

    /** Pieces into a text: a space stays only before a word or something that opens. */
    fun text(pieces: List<String>): String {
        val all = pieces.filter { it != "<unk>" }.joinToString("")
        val out = StringBuilder(all.length)
        for ((i, c) in all.withIndex()) {
            if (c == ' ') { val next = all.getOrNull(i + 1); if (out.isEmpty() || next == null || !(next.isLetterOrDigit() || next == '_' || next in "«„“\"([{")) continue }
            out.append(c)
        }
        return out.toString().replaceFirstChar { it.uppercaseChar() }
    }
}
