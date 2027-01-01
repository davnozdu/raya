package com.davnozdu.openvision.text

/** «Тамада, объяви тост», «Скажи Тамаде, пусть включит музыку»: what is meant for the host of the party. */
object HostPhrase {
    private const val NAME = "т[ао]мад"
    private val TO = Regex("^(?:(?:ну|а|рая)[ ,]+)*(?:скажи|передай|прикажи|вели|попроси|спроси(?: у)?)[ ,]+$NAME(?:е|у|ы)(?![а-яё])(.*)$", RegexOption.IGNORE_CASE)
    private val CALLED = Regex("^(?:(?:эй|ну|а|рая)[ ,]+)*${NAME}а(?![а-яё])(.*)$", RegexOption.IGNORE_CASE)
    private val LINK = Regex("^(?:(?:чтобы|пусть|пускай|он)[ ,]+)+", RegexOption.IGNORE_CASE)

    /** Without the name; null: it is not for him. «Открой Тамаду» is about an app like any other. */
    fun of(text: String): String? {
        val said = text.trim()
        val rest = (TO.find(said) ?: CALLED.find(said) ?: return null).groupValues[1]
        // «Тамада — это кто?» asks about the word.
        if (Regex("^[ ,]*[—–-]").containsMatchIn(rest)) return null
        return rest.trim(' ', ',', ':', '.', '!').replace(LINK, "").ifBlank { null }
    }
}
