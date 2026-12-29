package com.davnozdu.openvision.translate

/** The languages that the translator on the phone was tried with. [english]: how the model is told of it. [into]: «Перевести на …». */
enum class Lang(val code: String, val english: String, val into: String) {
    RU("ru", "Russian", "русский"), EN("en", "English", "английский"), CS("cs", "Czech", "чешский"), DE("de", "German", "немецкий"), NL("nl", "Dutch", "нидерландский");

    companion object {
        fun of(code: String?) = entries.firstOrNull { it.code == code }

        /** Without the name of the language the model takes one for another: «Nouzový východ» was «Западное утро». */
        fun ask(text: String, from: Lang, to: Lang, manner: Manner? = null) =
            (if (from == RU) Glossary.hint(text, to) else "") + "Translate the following ${from.english} text into ${to.english}${manner?.wording(to).orEmpty()}. Note that you should **only output the translated result without any additional explanation**:\n\n$text"

        /** Into what a text in [from] is translated when nobody has said it: Russian, and from it into the language of the country. */
        fun across(from: Lang, land: String) = if (from != RU) RU else when (land.uppercase()) { "CZ", "SK" -> CS; "DE", "AT", "CH", "LI" -> DE; "NL", "BE" -> NL; else -> EN }

        private val WORDS = mapOf(
            CS to "je se na že ze jsem jsi jsme jste to ale jak kde kdy pro si do ve od by byl bude budu mám mam máme mame máte mate prosím prosim děkuji dekuji díky diky dobrý dobry den ahoj ano není neni už uz tak který nebo jen až vám vam vás vas zítra zitra dnes co po za z k v s o jsou může muze můžu muzu",
            EN to "the and is you to of in it for that are on with this have be me my your we at not can will what when i i'm please thanks hello hi yes no let know do don't here he she they was if",
            DE to "der die das und ist ich nicht ein eine zu mit den auf für sie wir es im dem bitte danke guten hallo ja nein von was wie sind haben wird kein keine nur bis kann du wo wann",
            NL to "de het een en van ik je is niet dat op te zijn voor met we wij u er maar ook aan bij naar goed dank bedankt hallo ja nee wat hoe kan geen alleen uw waar buiten",
        ).mapValues { (_, words) -> words.split(' ').toSet() }

        /** Null: it cannot be told, or it is a language that the translator does not know. */
        fun guess(text: String): Lang? {
            val low = text.lowercase()
            val letters = low.count(Char::isLetter)
            if (letters == 0) return null
            if (low.count { it in 'а'..'я' || it == 'ё' } * 2 >= letters) return if (low.any { it in "іїєґў" }) null else RU
            if (low.any { it in "łżąęćńś" }) return null
            val words = low.split(Regex("[^\\p{L}']+")).filter { it.isNotEmpty() }
            val points = WORDS.mapValues { (lang, known) ->
                words.count { it in known } + when (lang) {
                    CS -> 3 * low.count { it in "ěščřžůťďň" } + low.count { it in "áíéýú" }
                    DE -> 3 * low.count { it in "äöüß" }
                    else -> 0
                }
            }
            val best = points.maxBy { it.value }
            return best.key.takeIf { best.value > 0 && points.count { it.value == best.value } == 1 }
        }
    }
}
