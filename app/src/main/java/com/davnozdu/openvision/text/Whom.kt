package com.davnozdu.openvision.text

/** Whom «позвони маме в Чехию» means, found among the numbers of the contacts on the phone itself: the AI would need several seconds for it. */
object Whom {
    /** [main]: chosen in the contacts as the usual number of this person. */
    data class Entry(val name: String, val number: String, val type: String = "", val main: Boolean = false)

    val order = setOf("позвони", "позвоните", "позвонить", "звони", "набери", "наберите", "набрать", "вызови", "соедини", "звякни", "дозвонись", "перезвони", "позвоню")
    private val polite = setOf("рая", "пожалуйста", "мне", "ну", "давай", "окей", "на", "по", "номер", "телефон", "сейчас", "быстро", "срочно", "надо", "нужно", "хочу", "моей", "моему", "мою", "моя", "мой")
    private val yes = setOf("да", "ага", "угу", "давай", "звони", "позвони", "набирай", "набери", "конечно", "верно", "подтверждаю", "хорошо", "точно", "именно", "yes")
    val no = setOf("нет", "не", "отмена", "отмени", "стоп", "подожди", "погоди", "другой", "другому", "другая")
    private val never = setOf("нет", "не", "надо", "нужно", "звони", "отмена", "отмени", "никому", "никто", "никого")

    /** How a country is said or written in a contact, and how its numbers begin. */
    private val countries = listOf(
        Triple("чехия", Regex("чехи[яиюе]|чешск.*|cz|czech|cesko"), "420"),
        Triple("россия", Regex("росси[яиюе]|российск.*|русск.*|рф|ru|russia"), "7"),
        Triple("украина", Regex("украин.*|ua|ukraine"), "380"),
        Triple("словакия", Regex("словаки[яиюе]|словацк.*|sk|slovakia"), "421"),
        Triple("германия", Regex("германи[яиюе]|немецк.*|germany"), "49"),
        Triple("нидерланды", Regex("нидерланд.*|голланд.*|nl|netherlands|holland"), "31"),
        Triple("польша", Regex("польш[аеиу]|польск.*|poland"), "48"),
    )
    private fun country(word: String) = countries.firstOrNull { it.second.matches(word) }

    fun words(text: String) = Regex("[\\p{L}\\p{N}]{2,}").findAll(text.lowercase().replace('ё', 'е')).map { it.value }.toList()
    fun stem(word: String) = word.take(maxOf(2, word.length - 2))

    /** Whether [said] is the [name] in some case: «мама» and «маме», «чехия» and «чехию». */
    fun same(name: String, said: String): Boolean {
        if (name == said) return true
        country(name)?.let { return it == country(said) }
        val common = name.commonPrefixWith(said).length
        return common >= maxOf(2, name.length - 2, minOf(3, name.length - 1)) && said.length <= name.length + if (name.length <= 3) 0 else 2
    }

    fun names(name: String, said: List<String>) = words(name).let { all -> all.isNotEmpty() && all.all { w -> said.any { same(w, it) } } }

    fun asksToCall(text: String) = words(text).let { all -> all.size <= 12 && all.any { it in order } && all.none { it in no } }

    /** What is said of the person: without the order and the polite words. */
    fun said(text: String) = words(text).filter { it !in order && it !in polite }

    /** The same number may be written as +420 123…, 00420 123… and 123…. */
    fun sameNumber(a: String, b: String) = a.filter(Char::isDigit).let { x -> b.filter(Char::isDigit).let { y ->
        x == y || minOf(x.length, y.length) >= 9 && x.takeLast(9) == y.takeLast(9)
    } }

    private fun abroad(number: String, code: String) = number.startsWith("+$code") || number.startsWith("00$code")

    private fun fits(e: Entry, word: String) = words(e.name).any { same(it, word) } || words(e.type).any { same(it, word) } ||
        country(word)?.let { abroad(e.number, it.third) } == true

    /** One entry: this one is called. Several: one of each person, and the owner is asked which. None: it is not that simple.
     * Every word that was said must have its place: «позвони маме, если…» is not simple. [recent]: the numbers of the last calls, newest first. */
    fun pick(question: String, contacts: List<Entry>, recent: () -> List<String> = { emptyList() }): List<Entry> {
        if (!asksToCall(question)) return emptyList()
        val said = said(question)
        if (said.isEmpty()) return emptyList()
        val fit = contacts.filter { e -> said.all { fits(e, it) } && words(e.name).any { n -> said.any { same(n, it) } } }.ifEmpty { misheard(said, contacts) }
        // «Мама» is «Мама» and not «Мама Чехия», when both are there.
        val full = fit.filter { names(it.name, said) }
        val longest = full.maxOfOrNull { words(it.name).size }
        val people = (if (longest == null) fit else full.filter { words(it.name).size == longest }).groupBy { it.name.trim().lowercase() }.values
        return people.map { if (people.size == 1) number(it, recent) else it.first() }
    }

    /** «Мама пехе» is how the recogniser heard «мама Чехии». One word may be wrong, when the others name the person, and only if it sounds
     * clearly more like this contact than like any other of them. */
    private fun misheard(said: List<String>, contacts: List<Entry>): List<Entry> {
        val near = contacts.mapNotNull { e ->
            val wrong = said.filter { !fits(e, it) }.singleOrNull()?.takeIf { it.length >= 3 } ?: return@mapNotNull null
            val name = words(e.name)
            if (name.none { n -> said.any { it != wrong && same(n, it) } }) return@mapNotNull null
            val far = name.filter { n -> n.length >= 4 && said.none { same(n, it) } }.minOfOrNull { unlike(it, wrong) } ?: return@mapNotNull null
            e to far
        }
        val best = near.minByOrNull { it.second }?.takeIf { it.second <= 0.4 } ?: return emptyList()
        val person = best.first.name.trim().lowercase()
        if (near.any { it.first.name.trim().lowercase() != person && it.second < best.second + 0.2 }) return emptyList()
        return near.map { it.first }.filter { it.name.trim().lowercase() == person }
    }

    /** From 0, the same, to 1. The ending counts little, and one vowel is easily taken for another. */
    internal fun unlike(name: String, heard: String) = (name.length - 1..name.length).minOf { n -> distance(name.take(n), heard) / maxOf(n, heard.length) }

    private fun distance(a: String, b: String): Double {
        val vowels = "аеиоуыэюя"
        var row = DoubleArray(b.length + 1) { it.toDouble() }
        for (i in a.indices) {
            val next = DoubleArray(b.length + 1)
            next[0] = i + 1.0
            for (j in b.indices) {
                val swap = if (a[i] == b[j]) 0.0 else if (a[i] in vowels && b[j] in vowels) 0.5 else 1.0
                next[j + 1] = minOf(row[j] + swap, row[j + 1] + 1, next[j] + 1)
            }
            row = next
        }
        return row[b.length]
    }

    /** Which of the numbers of one person: the usual one, the one of the last call, the mobile one. */
    private fun number(all: List<Entry>, recent: () -> List<String>): Entry {
        // Written with the country it can be dialled from anywhere.
        val different = all.sortedByDescending { it.number.startsWith("+") }.fold(listOf<Entry>()) { out, e -> if (out.any { sameNumber(it.number, e.number) }) out else out + e }
        if (different.size == 1) return different[0]
        all.firstOrNull { it.main }?.let { return it }
        recent().forEach { last -> different.firstOrNull { sameNumber(it.number, last) }?.let { return it } }
        return different.firstOrNull { e -> words(e.type).any { it.startsWith("моб") || it.startsWith("сотов") || it == "mobile" } } ?: different[0]
    }

    /** The answer to «Кому позвонить: … или …?». */
    fun choose(answer: String, offered: List<Entry>): Entry? {
        if (words(answer).any { it in no }) return null
        val said = said(answer).filter { it !in yes }
        if (said.isEmpty()) return null
        said.singleOrNull()?.let { w -> listOf("перв", "втор", "трет").indexOfFirst { w.startsWith(it) } }?.let { i -> offered.getOrNull(i)?.let { return it } }
        val fit = offered.filter { e -> said.all { fits(e, it) } }
        return fit.singleOrNull() ?: fit.singleOrNull { names(it.name, said) }
    }

    fun agrees(text: String): Boolean {
        val words = Regex("\\p{L}+").findAll(text.lowercase()).map { it.value }.toList()
        return words.size <= 6 && words.any { it in yes } && words.none { it in no }
    }

    /** «Да», «да, звони маме», but not «позвони папе», which is another order. */
    fun agrees(text: String, offered: Entry) = agrees(text) && said(text).all { it in yes || fits(offered, it) }

    /** «Нет», «не надо», «не звони» and nothing else. */
    fun declines(text: String) = words(text).filter { it !in polite }.let { all -> all.any { it in no } && all.all { it in never } }
}
