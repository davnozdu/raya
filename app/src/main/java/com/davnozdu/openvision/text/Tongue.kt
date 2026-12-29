package com.davnozdu.openvision.text

/** In which of the owner's languages a text is to be read aloud. */
object Tongue {
    private const val CZECH = "řěšůžčýáíďťň"

    /** What most of the letters say: a Russian answer may name a Czech street. [before]: what was said until now, for a short sentence that
     * could be Czech or English. Null: there is not a letter in it. */
    fun of(text: String, before: String = ""): String? {
        val letters = text.count(Char::isLetter)
        if (letters == 0) return null
        if (text.count { it in 'А'..'я' || it == 'ё' || it == 'Ё' } * 2 >= letters) return "ru"
        fun czech(s: String) = s.any { it.lowercaseChar() in CZECH }
        return if (czech(text) || czech(before)) "cs" else "en"
    }
}
