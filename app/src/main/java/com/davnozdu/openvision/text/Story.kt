package com.davnozdu.openvision.text

import org.json.JSONArray

/** A magic book that reads tales in the voice of somebody near to the child, lent by that person. It says that it is a book, and never speaks as that person. */
object Story {
    /** Who has lent the voice. */
    enum class Lender(val title: String, val lent: String, val wrote: String) {
        NOBODY("Ничей", "", ""),
        FATHER("Папа", "Папа поделился со мной своим голосом", "Папа написал тебе письмо"),
        MOTHER("Мама", "Мама поделилась со мной своим голосом", "Мама написала тебе письмо"),
        GRANDFATHER("Дедушка", "Дедушка поделился со мной своим голосом", "Дедушка написал тебе письмо"),
        GRANDMOTHER("Бабушка", "Бабушка поделилась со мной своим голосом", "Бабушка написала тебе письмо"),
    }
    enum class Wish { ENOUGH, ON, OTHER, YES, NO }

    const val READ = "read_tale"
    const val MAKE = "make_tale"
    const val ENOUGH = "enough_for_today"
    val TOOLS: JSONArray get() = JSONArray("""[
{"type":"function","function":{"name":"$READ","description":"Начать или продолжить читать сказку из каталога, когда ребёнок её выбрал.","parameters":{"type":"object","properties":{"title":{"type":"string","description":"Название точно как в каталоге"}},"required":["title"]}}},
{"type":"function","function":{"name":"$MAKE","description":"Сочинить новую сказку, если ребёнок просит такую, какой в каталоге нет.","parameters":{"type":"object","properties":{"about":{"type":"string"}},"required":["about"]}}},
{"type":"function","function":{"name":"$ENOUGH","description":"На сегодня хватит: запомнить место и попрощаться.","parameters":{"type":"object","properties":{}}}}]""")

    private fun call(child: Frost.Child) = if (child.name.isBlank()) "" else ", ${child.name.trim()}"

    /** [lent]: the voice of that person really sounds now. */
    fun hello(child: Frost.Child, lender: Lender, lent: Boolean) =
        "Здравствуй${call(child)}! Я волшебная книга сказок. " + if (lent && lender != Lender.NOBODY) "${lender.lent}, чтобы я читала тебе сказки." else "Я читаю сказки."
    fun letter(lender: Lender, text: String) = (if (lender == Lender.NOBODY) "Для тебя есть письмо" else lender.wrote) + ". Я его прочитаю. " + text.trim()
    fun offer(titles: List<String>) = when {
        titles.isEmpty() -> "О чём рассказать тебе сказку?"
        titles.size == 1 -> "У меня есть сказка «${titles[0]}». Прочитать её или придумать новую?"
        else -> "У меня есть " + titles.take(3).joinToString(", ") { "«$it»" } + ". Какую тебе прочитать?"
    }
    fun left(title: String) = "В прошлый раз мы остановились в сказке «$title»."
    const val GO_ON = "Продолжим?"
    const val STILL = "Читать дальше или на сегодня хватит?"
    const val AGAIN = "Я не расслышала. Скажи ещё раз, пожалуйста."
    fun good(child: Frost.Child, kept: Boolean) = "Хорошо, на сегодня хватит. " + (if (kept) "Я запомнила, где мы остановились. " else "") + "Спокойной ночи${call(child)}!"
    const val END = "Вот и сказке конец. Прочитать ещё одну?"

    fun prompt(child: Frost.Child, lender: Lender, orders: String, catalogue: List<String>, title: String, before: String) = buildString {
        append("Ты волшебная книга сказок и разговариваешь голосом с маленьким ребёнком.")
        if (child.name.isNotBlank()) append(" Его или её зовут ${child.name.trim()}.")
        if (child.age > 0) append(" Возраст, лет: ${child.age}.")
        if (lender != Lender.NOBODY) append(" ${lender.lent}, но ты книга, а не этот человек. Никогда не говори от его имени и не придумывай, что он сказал, чувствует, где он и когда приедет.")
        append("""

Говори только о сказках, книгах и чтении: предлагай, что почитать, объясняй слова, отвечай на вопросы о героях. Об остальном скажи одним предложением, что ты всего лишь книга, и вернись к сказке.
Одно-три коротких простых предложения. Без разметки и смайликов. Речь ребёнка распознана на слух, с ошибками: угадывай смысл.
О войне, смерти, болезни и разлуке ничего не выдумывай и не обещай, предложи обнять взрослого, который рядом. Если ребёнку плохо, больно или страшно, попроси сейчас же позвать взрослого.
Не спрашивай фамилию и адрес, не проси хранить секреты от взрослых.""")
        if (orders.isNotBlank()) append("\nПожелания взрослых, если они не против сказанного выше: ${orders.trim()}")
        append("\n\nКаталог: ").append(if (catalogue.isEmpty()) "пока пуст." else catalogue.joinToString("; ") + ".")
        if (title.isNotEmpty()) append("\nСейчас читается «$title». Отвечай только по прочитанному, а что будет дальше, не рассказывай. Прочитано до этого места:\n…").append(before)
    }

    fun recap(title: String, before: String) = "Ребёнку читают сказку «$title» и сейчас продолжат с того места, где остановились. Напомни одним-двумя короткими предложениями для маленького ребёнка, что случилось перед этим. " +
        "Только по тексту, без вступления и без догадок о том, что дальше.\n\n…$before"

    /** What is not left to a neural network; null: it may answer itself. */
    fun fixed(heard: String, lender: Lender): String? = when {
        Frost.heavy(heard) -> Frost.GENTLE
        Frost.kin(heard) -> "Я книга, волшебная книга сказок. " + (if (lender == Lender.NOBODY) "" else "${lender.lent}. ") + "Почитаем дальше?"
        else -> null
    }

    private fun has(words: String) = Regex("(?<!\\p{L})(?:$words)", RegexOption.IGNORE_CASE)
    private val NEXT = has("(?:что|ч[её]) (?:там |было |будет )?дальше")
    private val QUESTION = Regex("^(?:а |и |ну )*(?:почему|зачем|кто|что|где|куда|откуда|кака?[яйо]|какие|как|когда|сколько|чей|чья)(?!\\p{L})", RegexOption.IGNORE_CASE)
    private val STOP = has("хватит|достаточно|стоп|останов|на сегодня вс[её]|завтра|спать|засыпа|спокойной ночи|закончи|устал|пока(?!\\p{L}|ж)")
    private val ELSE = has("друг(?:ую|ая|ое|ого)(?!\\p{L})|не эту")
    private val NOT = Regex("^(?:не(?:т|а)|не хочу|не надо)(?!\\p{L})", RegexOption.IGNORE_CASE)
    private val GO = has("дальше|продолж|читай|почитай")
    private val AYE = Regex("^(?:да|ага|угу|конечно|хочу|давай|хорошо|ладно|можно)(?!\\p{L})", RegexOption.IGNORE_CASE)

    /** Plain wishes are understood without the network; null: a question, or something of its own. */
    fun wish(heard: String): Wish? {
        val said = heard.trim()
        return when {
            NEXT.containsMatchIn(said) -> Wish.ON
            QUESTION.containsMatchIn(said) -> null
            ELSE.containsMatchIn(said) -> Wish.OTHER
            // «Не хватит», «не спать»: not enough yet.
            STOP.findAll(said).any { !Regex("(?<!\\p{L})не\\s*$", RegexOption.IGNORE_CASE).containsMatchIn(said.take(it.range.first)) } -> Wish.ENOUGH
            NOT.containsMatchIn(said) -> Wish.NO
            // «Почитай про лису» names something.
            GO.containsMatchIn(said) && said.split(' ').size <= 3 -> Wish.ON
            AYE.containsMatchIn(said) && said.split(' ').size <= 3 -> Wish.YES
            else -> null
        }
    }

    fun question(heard: String) = QUESTION.containsMatchIn(heard.trim())

    /** Which of the titles was named: the one that shares most words with what was heard, and only when it is alone in that. */
    fun pick(heard: String, titles: List<String>): Int? {
        val counts = titles.map { Frost.shared(heard, it) }
        val most = counts.maxOrNull()?.takeIf { it > 0 } ?: return null
        return counts.indexOf(most).takeIf { counts.count { it == most } == 1 }
    }

    /** The end of the piece that begins at [from]: whole sentences, long enough for an even voice and short enough to be ready soon. */
    fun piece(text: String, from: Int): Int {
        var end = from
        var i = from
        while (i < text.length) {
            val ends = text[i] == '\n' || text[i] in ".!?…" && (i + 1 == text.length || text[i + 1].isWhitespace() || text[i + 1] in "»\")")
            i++
            if (ends) {
                while (i < text.length && (text[i] in "»\")" || text[i].isWhitespace())) i++
                if (i - from > MOST && end > from) return end
                end = i
                if (end - from >= ENOUGH_LETTERS) return end
            } else if (i - from >= MOST) return if (end > from) end else text.lastIndexOf(' ', i - 1).takeIf { it > from }?.plus(1) ?: i
        }
        return text.length
    }

    /** The text of a book's file: plain, or FictionBook with its marks taken away. */
    fun plain(raw: String): Pair<String?, String> {
        if (!raw.contains("<FictionBook")) return null to raw
        fun clean(xml: String) = xml.replace(Regex("(?i)</(?:p|title|v|subtitle)>|<empty-line/>"), "\n").replace(Regex("<[^>]+>"), "")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#160;", " ").replace("&amp;", "&").replace(Regex("[ \\t]*\\n\\s*"), "\n").trim()
        val body = Regex("(?s)<body(?:\\s[^>]*)?>(.*?)</body>").find(raw)?.groupValues?.get(1) ?: raw
        return Regex("(?s)<book-title>(.*?)</book-title>").find(raw)?.groupValues?.get(1)?.let(::clean) to clean(body)
    }

    private const val ENOUGH_LETTERS = 110
    private const val MOST = 320
}
