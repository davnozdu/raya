package com.davnozdu.openvision.text

/** How a long text is shown before it is asked about: its [title], and [start], where it really begins, without the date, the author and the captions above.
 * Only the look of it: Raya gets the whole text. [rest]: everything but the title. */
class Glance private constructor(val title: String, val start: List<String>, val rest: List<String>) {
    /** There is more of the text than [title] and [start]. */
    val more get() = start.size < rest.size || start.any { it.length > SHOWN }

    companion object {
        fun of(text: String): Glance {
            val lines = text.lines().map(String::trim).filter(String::isNotEmpty)
            val begins = (1 until minOf(lines.size, NEAR)).firstOrNull { lines[it].length >= SENTENCE && lines[it].last() in ".!?…:»\"" }
            // A talk, a list or a notice has no title: its first line is as good as any other.
            if (begins == null || lines[0].length > TITLE) return Glance("", some(lines), lines)
            return Glance(lines[0], some(lines.drop(begins)), lines.drop(1))
        }

        private fun some(lines: List<String>): List<String> {
            var size = 0
            return lines.take(PARTS).takeWhile { line -> (size < ENOUGH).also { size += line.length } }
        }

        private const val SENTENCE = 50
        private const val TITLE = 250
        private const val NEAR = 16
        private const val PARTS = 4
        private const val ENOUGH = 350
        /** About as many letters of a paragraph fit into the lines that it gets. */
        const val SHOWN = 200
    }
}
