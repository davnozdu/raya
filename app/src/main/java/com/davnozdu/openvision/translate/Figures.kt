package com.davnozdu.openvision.translate

/** Numbers and money are what a translation must not get wrong, and what is easy to check: once «189 Kč» became «189 ккал». */
object Figures {
    private val THOUSANDS = Regex("(?<=\\d)[ .,\u00A0\u202F](?=\\d{3}(?!\\d))")
    /** The month may become a word. */
    private val DAY = Regex("\\b(\\d{1,2})\\. ?\\d{1,2}\\.")
    private val HALF_DAY = Regex("\\b\\d{1,2}(?::(\\d\\d))? ?[ap]\\.?m\\b", RegexOption.IGNORE_CASE)
    private val NUMBER = Regex("\\d+")
    /** Small letters only. */
    private val MONEY = listOf(
        Regex("kč|\\bkc\\b|\\bczk|крон|korun|\\bcrowns?\\b|krone|kroon"),
        Regex("€|\\beur[aoy]?s?\\b|евро"),
        Regex("\\$|\\busd|доллар|doll?ar"),
        Regex("₽|\\brub\\b|рубл|rubl|rubel|roebel"),
    )

    private fun numbers(text: String) = NUMBER.findAll(THOUSANDS.replace(text, "")).map { it.value.trimStart('0') }.filter { it.isNotEmpty() }.groupingBy { it }.eachCount()

    /** A number or a currency of [source] is not in [result]. */
    fun differ(source: String, result: String): Boolean {
        val there = numbers(result)
        val plain = HALF_DAY.replace(DAY.replace(source, "$1 "), " $1 ")
        if (numbers(plain).any { (number, times) -> (there[number] ?: 0) < times }) return true
        val from = source.lowercase()
        val to = result.lowercase()
        return MONEY.any { it.containsMatchIn(from) && !it.containsMatchIn(to) }
    }
}
