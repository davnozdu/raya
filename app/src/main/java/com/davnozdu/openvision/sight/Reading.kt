package com.davnozdu.openvision.sight

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** One line as it was read, and how sure of it the reader is, 0 to 1. */
data class Read(val spot: Spot, val text: String, val sure: Float)

/** What was read in a picture. [whole]: the time was enough for all of its lines. */
class Reading(lines: List<Read>, val whole: Boolean, val zone: Zone?) {
    /** Dots, icons and pieces of a pattern are no text. */
    val lines = lines.filter { r -> r.text.count(Char::isLetterOrDigit) > 0 && r.sure >= DOUBTFUL }
    val certain = this.lines.filter(::certain)

    /** Nothing in the picture is left in doubt: the text can stand for it. */
    val clear get() = whole && certain.isNotEmpty() && lines.size == certain.size

    /** Letters so small that the reader could not make them out: coming closer helps. */
    val small get() = lines.size >= 3 && certain.size * 3 < lines.size && lines.map { it.spot.high }.sorted()[lines.size / 2] < SMALL

    /** From top to bottom, pieces of one line together: a price stays with its dish. */
    fun text(marked: Boolean = true): String {
        val rows = mutableListOf<MutableList<Read>>()
        for (r in lines.sortedBy { it.spot.y }) {
            val row = rows.lastOrNull { row -> row.any { abs(level(it, r)) < 0.5f * min(it.spot.high, r.spot.high) } }
            if (row != null) row += r else rows += mutableListOf(r)
        }
        return rows.joinToString("\n") { row -> row.sortedBy { it.spot.x }.joinToString("   ") { if (marked && !certain(it)) "${it.text} (?)" else it.text } }
    }

    /** Russian and nothing else: she can say it herself. */
    val russian: Boolean get() {
        val letters = certain.joinToString("") { it.text }.filter(Char::isLetter).lowercase()
        return letters.length >= 3 && letters.all { it in 'а'..'я' || it == 'ё' }
    }

    companion object {
        /** On real photos nearly every line above this was right, and below 0.9 nearly none. */
        const val SURE = 0.95f
        private const val DOUBTFUL = 0.5f
        private const val SMALL = 24f

        /** A long line of which only a comma was read is not read, however sure the reader is. */
        fun certain(r: Read) = r.sure >= SURE && r.text.count { !it.isWhitespace() } >= max(1f, r.spot.long / r.spot.high / 3)

        /** How far the second lies below the line that the first one runs along. */
        private fun level(a: Read, b: Read) = (b.spot.y - a.spot.y) * a.spot.dx - (b.spot.x - a.spot.x) * a.spot.dy

        /** The reader's answer: for each step along the line the likeliest letter and how likely it is; 0 is a gap, the last one a space. */
        fun letters(best: IntArray, chance: FloatArray, alphabet: List<String>): Pair<String, Float> {
            val out = StringBuilder()
            var sum = 0f; var count = 0
            for (i in best.indices) {
                if (best[i] == 0 || i > 0 && best[i] == best[i - 1]) continue
                out.append(alphabet.getOrElse(best[i] - 1) { " " })
                sum += chance[i]; count++
            }
            return out.toString().trim() to if (count == 0) 0f else sum / count
        }
    }
}
