package com.davnozdu.openvision.text

/** Names and words of the owner that the recogniser would not guess: «запомни фамилию Кучера». The keyboard «Dictator» keeps the list and Raya
 * has a copy; what she is taught waits until the keyboard has been told. [all]: the copy. [untold]: «+word» and «-word». */
class OwnWords(val all: List<String>, val untold: List<String> = emptyList()) {
    val learn get() = untold.filter { it[0] == '+' }.map { it.drop(1) }
    val forget get() = untold.filter { it[0] == '-' }.map { it.drop(1) }

    fun with(taught: Taught): OwnWords {
        val rest = all.filterNot { it.equals(taught.word, ignoreCase = true) }
        val waiting = untold.filterNot { it.drop(1).equals(taught.word, ignoreCase = true) }
        return OwnWords(if (taught.forget) rest else rest + taught.word, waiting + ((if (taught.forget) "-" else "+") + taught.word))
    }

    /** The keyboard was told of [before] and has [list] now; what was taught meanwhile is still to be told. */
    fun told(before: OwnWords, list: List<String>): OwnWords {
        var now = OwnWords(list)
        for (t in untold - before.untold.toSet()) now = now.with(Taught(t.drop(1), t[0] == '-'))
        return now
    }

    class Taught(val word: String, val forget: Boolean)

    companion object {
        private val order = Regex("^(?:рая[,.!]? )?(запомни|выучи|забудь|добавь в словарь|убери из словаря)(?: новое)? (?:слово|имя|фамилию|название|отчество)[:,]? (.+)$", RegexOption.IGNORE_CASE)

        /** «Запомни имя Пршемысл», but not «запомни слово в слово, что он сказал». */
        fun taught(phrase: String): Taught? {
            val (verb, said) = order.matchEntire(phrase.trim())?.destructured ?: return null
            val word = said.trim(' ', '.', ',', '!', '?', '«', '»', '"').replace(Regex(" +"), " ")
            if (word.length !in 3..48 || word.none { it.isLetter() }) return null
            // Of several words each is a name: «запомни имя сына Пётр» is something to keep in mind, not to spell.
            word.split(' ').let { all -> if (all.size > 3 || all.size > 1 && all.any { !it[0].isUpperCase() }) return null }
            if (word.any { !it.isLetterOrDigit() && it !in " -'’." }) return null
            // The names begin with a capital, however they were heard; the rest is as it was written down.
            val name = !verb.contains("словар") && Regex("(?:имя|фамилию|отчество|название)", RegexOption.IGNORE_CASE).containsMatchIn(phrase.substringBefore(said))
            return Taught(if (name) word.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } } else word,
                verb.lowercase().let { it == "забудь" || it.startsWith("убери") })
        }
    }
}
