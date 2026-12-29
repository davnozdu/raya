package com.davnozdu.openvision.translate

/** What is translated at one go, and what stands between it and the next: line breaks and spaces are not for the model. */
data class Piece(val text: String, val after: String)

/** Lines are translated one by one, long ones in groups of sentences. The cuts are made from the beginning, so that while a text is being written
 * all but the last piece stay as they were and are not translated again. */
object Pieces {
    /** So many sentences go together that a «она» still finds whom it means. */
    const val MOST = 300
    /** Of a sentence without an end. */
    const val LONGEST = 600
    private val LINE = Regex("\\s*\\n\\s*")
    private val END = Regex("(?<=[.!?…])\\s+")
    private val LINK = Regex("\\S+://\\S+|www\\.\\S+")

    fun of(text: String): List<Piece> {
        val pieces = ArrayList<Piece>()
        val lead = text.length - text.trimStart().length
        if (lead > 0) pieces += Piece("", text.take(lead))
        cut(text.drop(lead), LINE) { line, gap -> pieces += sentences(line, gap) }
        return pieces
    }

    /** There are words in it. */
    fun wordy(text: String) = LINK.replace(text, "").any(Char::isLetter)

    private inline fun cut(text: String, at: Regex, take: (String, String) -> Unit) {
        var from = 0
        for (gap in at.findAll(text)) { take(text.substring(from, gap.range.first), gap.value); from = gap.range.last + 1 }
        if (from < text.length) text.substring(from).let { take(it.trimEnd(), it.drop(it.trimEnd().length)) }
    }

    private fun sentences(line: String, gap: String): List<Piece> {
        if (line.length <= MOST) return listOf(Piece(line, gap))
        val pieces = ArrayList<Piece>()
        fun add(text: String, after: String) {
            val last = pieces.lastOrNull()
            if (last != null && last.text.length + last.after.length + text.length <= MOST) pieces[pieces.size - 1] = Piece(last.text + last.after + text, after)
            else pieces += Piece(text, after)
        }
        cut(line, END) { sentence, space ->
            var rest = sentence
            while (rest.length > LONGEST) {
                val end = rest.lastIndexOf(' ', LONGEST).takeIf { it > 0 } ?: LONGEST
                val part = rest.take(end)
                rest = rest.drop(end)
                val spaces = rest.takeWhile { it == ' ' }
                rest = rest.drop(spaces.length)
                pieces += Piece(part, spaces)
            }
            if (rest.isNotEmpty()) add(rest, space) else if (pieces.isNotEmpty()) pieces[pieces.size - 1] = pieces.last().let { it.copy(after = it.after + space) }
        }
        pieces[pieces.size - 1] = pieces.last().let { it.copy(after = it.after + gap) }
        return pieces
    }
}
