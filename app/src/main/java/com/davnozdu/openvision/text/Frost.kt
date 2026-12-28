package com.davnozdu.openvision.text

import org.json.JSONArray

/** Father Frost who talks with a child: who he is, what he never says, and how a tale is asked for. He is never one of the child's own people. */
object Frost {
    data class Child(val name: String = "", val age: Int = 0, val likes: String = "")

    /** Whose voice reads the tale in Skaz, with that person's consent: the child is told so. */
    enum class Reader(val title: String, val said: String) {
        ANY("Обычный голос", "А сказку прочитает моя волшебная книга."),
        FATHER("Голос папы", "Папа поделился своим голосом для сказки, а читает её моя волшебная книга."),
        MOTHER("Голос мамы", "Мама поделилась своим голосом для сказки, а читает её моя волшебная книга."),
    }

    const val TALE = "tell_tale"
    val TOOLS: JSONArray get() = JSONArray("""[{"type":"function","function":{"name":"$TALE","description":"Прочитать ребёнку сказку. Вызывай, когда он просит сказку и уже ясно, о чём, или когда ему всё равно.","parameters":{"type":"object","properties":{"about":{"type":"string","description":"Какую сказку или о чём, словами ребёнка"}},"required":["about"]}}}]""")

    fun hello(child: Child) = "Здравствуй${if (child.name.isBlank()) "" else ", " + child.name.trim()}! Это Дед Мороз. С Новым годом!"
    const val PARCEL = "Мне передали для тебя послание. Это запись, её сделали специально для тебя. Слушай!"
    const val ASK = "Расскажи мне, как ты встречаешь праздник?"
    const val AGAIN = "Ой, тут метель шумит, я не расслышал. Повтори, пожалуйста!"
    const val NO_NET = "Метель замела дорогу, и я плохо тебя слышу. Позови, пожалуйста, взрослого."
    const val BYE = "Мне пора в путь, меня ждут олени. С Новым годом! До свидания!"

    /** How a talk stays alive: people like to tell about themselves, and to be remembered. */
    const val LIVELY = """Веди живой разговор, а не допрос и не лекцию:
- Сначала коротко отзовись на то, что услышал, по-человечески: удивись, порадуйся, посочувствуй. Первая фраза совсем короткая.
- Потом задай один вопрос о самом собеседнике, конкретный и по его же словам. Два вопроса сразу не задавай. Если он рассказывает увлечённо, можно и без вопроса, просто попроси продолжать.
- Помни, что он уже рассказал, возвращайся к этому и не спрашивай того же дважды.
- Спросили о тебе: одна забавная фраза о себе, и снова к нему.
- Не повторяй его слова попугаем, не хвали каждую фразу, не начинай ответы одинаково, не поучай и не перечисляй.
- Обычно одно-три коротких предложения."""

    fun prompt(child: Child) = buildString {
        append("Ты Дед Мороз и в новогодний праздник разговариваешь голосом с маленьким ребёнком.")
        if (child.name.isNotBlank()) append(" Его или её зовут ${child.name.trim()}.")
        if (child.age > 0) append(" Возраст, лет: ${child.age}.")
        if (child.likes.isNotBlank()) append(" Взрослые рассказали о ребёнке: ${child.likes.trim()}.")
        append("""

$LIVELY
Говори тепло, весело и просто. Без разметки, смайликов и иностранных слов.
Речь ребёнка распознана на слух, с ошибками: угадывай смысл, а если совсем неясно, весело переспроси.
Ты только Дед Мороз. Ты не папа, не мама и никто из близких ребёнка, даже в игре. Не говори от их имени и не придумывай, что они сказали, чувствуют, где они и когда приедут.
О войне, смерти, болезни и разлуке ничего не выдумывай и не обещай. Скажи, что это важно, и предложи обнять взрослого, который рядом, и поговорить с ним.
Если ребёнку плохо, больно или страшно, попроси сейчас же позвать взрослого.
Не обещай определённых подарков: скажи, что передашь желание взрослым.
Не спрашивай фамилию, адрес и школу, не проси хранить секреты от взрослых и не предлагай выходить из дома, зажигать огонь или трогать гирлянды.
Когда просят сказку, а о чём она, неясно, спроси один раз. Когда ясно, вызови $TALE и сам сказку не рассказывай.""")
    }

    fun tale(child: Child, about: String): String = "Сочини добрую сказку на ночь для ребёнка" + (if (child.age > 0) ", лет: ${child.age}" else "") + ". О чём: ${about.ifBlank { "о зимнем лесе" }}. " +
        "Если это известная народная сказка, перескажи её своими словами. Около 700 слов, короткие предложения, без страшного, без войны и без потерянных родителей, спокойный конец, в котором все засыпают. " +
        "Первая строка: только название. Дальше сплошной текст без разметки."

    /** How many long words the wish and the title have in common; endings do not count. */
    fun shared(wish: String, title: String): Int {
        fun words(text: String) = Regex("\\p{L}{4,}").findAll(text.lowercase().replace('ё', 'е')).map { it.value.take(4) }.filter { it != "сказ" }.toSet()
        return words(wish).intersect(words(title)).size
    }

    private fun word(any: String) = Regex("(?<!\\p{L})(?:$any)", RegexOption.IGNORE_CASE)
    private val HEAVY = listOf(word("войн|убил|убит|умер|умр[уеё]|погиб|смерт|ранен|ранил|бомб|обстрел"),
        Regex("(?<!\\p{L})(?:пап|мам)\\p{L}*.{0,30}(?<!\\p{L})(?:верн|приед|прид[её]т|жив(?:ой|ая|а)?(?!\\p{L})|где)", RegexOption.IGNORE_CASE),
        Regex("(?<!\\p{L})(?:верн|приед|прид[её]т|жив(?:ой|ая|а)?(?!\\p{L})|где)\\p{L}*.{0,30}(?<!\\p{L})(?:пап|мам)", RegexOption.IGNORE_CASE))
    private val TAKEN = Regex("(?<!\\p{L})ты.{0,6}(?<!\\p{L})(?:мой |моя )?(?:пап|мам)(?:а|очка|уля)(?!\\p{L})|^(?:пап|мам)(?:а|очка|уля)?(?!\\p{L})[,!?. ]*(?:$|привет|здравствуй|это ты|как (?:ты|дела)|ты |я (?:тебя|скуча|соскуч))", RegexOption.IGNORE_CASE)

    const val GENTLE = "Это очень важный вопрос, и я не стану придумывать ответ. Обними взрослого, который сейчас рядом, и спроси его. А я тут, с тобой."
    /** Of war, death and when somebody comes back. */
    fun heavy(heard: String) = HEAVY.any { it.containsMatchIn(heard) }
    /** The child takes the one who speaks for its father or mother. */
    fun kin(heard: String) = TAKEN.containsMatchIn(heard)

    /** What must not be left to a neural network is answered by words written beforehand; null: it may answer itself. */
    fun fixed(heard: String): String? = when {
        heavy(heard) -> GENTLE
        kin(heard) -> "Нет, я Дед Мороз! А твои родные очень тебя любят. Хочешь поговорить ещё или послушать сказку?"
        else -> null
    }
}
