package com.davnozdu.openvision.translate

/** «Вы» or «ты». Left to itself the model writes «Přijdeš zítra?» for «Вы придёте завтра?», and to a doctor or a landlord that is rude.
 * Told of it, it does not err; and it was right without that from Czech and into Dutch. */
enum class Manner {
    POLITE, FAMILIAR;

    /** What is added to the request; empty where it is not needed. */
    fun wording(to: Lang) = when (to) {
        Lang.CS -> if (this == POLITE) "formally (vykání)" else "informally (tykání)"
        Lang.DE -> if (this == POLITE) "formally (Sie)" else "informally (du)"
        else -> null
    }?.let { ", addressing the reader $it" }.orEmpty()

    companion object {
        private fun words(list: String) = Regex("(?<!\\p{L})(?:$list)(?!\\p{L})")
        /** Nouns that end like a verb: «на сайте», «в защите». */
        private const val NOUNS = "(?!(?:сайт|веб-сайт|защит|визит|кредит|лимит|элит|транзит|аудит|орбит|гранит|магнит|депозит|реквизит|дебит|свит|сует)е(?!\\p{L}))"
        private val POLITELY = words("вы|вас|вам|вами|ваш\\p{L}{0,3}|$NOUNS\\p{L}+(?:йте|ьте|ите|ёте|[аяуе]ете)|(?:с?може|буде|приде|приеде|пойде|поеде|найде|жде|живе|бере|иде|еде|скаже|напише|пришле|возьме)те")
        private val FAMILIARLY = words("ты|тебя|тебе|тобой|тобою|тво(?:й|я|ё|е|и|ю|его|ей|ему|им|их|ими|ём|ем)|(?!лишь|тишь|брешь|плешь)\\p{L}+[еёи]шь|пришли(?= мне| нам|,? пожалуйста)|" +
            "скинь|напиши|позвони|перезвони|скажи|подскажи|посмотри|подожди|приходи|приезжай|купи|возьми|дай|сделай|отправь|извини|прости|привези|принеси|забери|проверь|помоги")

        /** Of a Russian text; null: nobody is addressed in it, or it cannot be told. */
        fun of(text: String): Manner? {
            val low = text.lowercase()
            val polite = POLITELY.containsMatchIn(low)
            return if (polite == FAMILIARLY.containsMatchIn(low)) null else if (polite) POLITE else FAMILIAR
        }
    }
}
