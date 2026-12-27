package com.davnozdu.openvision.text

/** What a used or old thing is and for how much such ones change hands. [examples]: sales and offers that were found, each with its link. */
data class Appraisal(val what: String, val low: Int?, val high: Int?, val sure: String, val check: String, val about: String, val examples: List<String>) {
    /** Examples of what was really paid, not of what somebody asks. */
    val sold get() = examples.count { SOLD.containsMatchIn(it) && LINK.containsMatchIn(it) }

    /** [tag]: what the seller wants, when that can be seen. */
    fun verdict(tag: Int?, money: Money): Judgement {
        if (low == null || high == null) return Judgement(Deal.UNKNOWN, "За сколько такие продают, найти не удалось.")
        val usual = money.range(low, high)
        val basis = if (sold == 0) " Проданных таких не нашлось, это прикидка." else ""
        return when {
            tag == null -> Judgement(Deal.UNKNOWN, "Такие стоят $usual.$basis")
            tag > high * 1.1f -> Judgement(Deal.DEAR, "Просят дорого: такие стоят $usual.$basis")
            tag < low -> Judgement(Deal.GOOD, "Просят меньше обычного: такие стоят $usual.$basis")
            else -> Judgement(Deal.USUAL, "Просят обычную цену: такие стоят $usual.$basis")
        }
    }

    /** For the ears; the rest is on the screen. */
    fun aloud(tag: Int?, money: Money) = listOf(if (sure.startsWith("низк", ignoreCase = true)) "Узнала неуверенно" else "", what, verdict(tag, money).text, check)
        .map { it.trim().trimEnd('.') }.filter { it.isNotEmpty() }.joinToString(". ", postfix = ".")

    companion object {
        private val SOLD = Regex("(?<!не )продан", RegexOption.IGNORE_CASE)
        /** ChatGPT names its sources in brackets after whatever it says. */
        private val CITED = Regex("\\s*\\((?:\\[[^\\]]+]\\([^)]*\\)[,;\\s]*)+\\)")
        private val LINK = Regex("https?://\\S+")
        private val label = Regex("^[*#\\s-]*(ЧТО|ЦЕНА|УВЕРЕННОСТЬ|ВАЖНО|О ВЕЩИ|ПРИМЕР)[*\\s\\d]*:[*\\s]*(.*)$", RegexOption.IGNORE_CASE)

        /** Null while there is nothing yet to show. */
        fun of(answer: String): Appraisal? {
            val said = mutableMapOf<String, String>()
            val examples = mutableListOf<String>()
            var at = ""
            for (line in answer.lines().map { it.trim() }) {
                val m = label.find(line)
                if (m != null) at = m.groupValues[1].uppercase()
                val text = (m?.groupValues?.get(2) ?: line).trim()
                if (text.isEmpty() || at.isEmpty() || text == "-") continue
                if (at == "ПРИМЕР") examples += text.trimStart('-', '•', '*', ' ').let { CITED.replace(it, "").takeIf(LINK::containsMatchIn) ?: it } else said[at] = listOfNotNull(said[at], text).joinToString(" ")
            }
            if (said.isEmpty()) return null
            val range = Money.amounts(said["ЦЕНА"].orEmpty()).take(2)
            fun plain(name: String) = CITED.replace(said[name].orEmpty(), "").trim()
            return Appraisal(plain("ЧТО"), range.minOrNull(), range.maxOrNull(), plain("УВЕРЕННОСТЬ"), plain("ВАЖНО"), said["О ВЕЩИ"].orEmpty(), examples)
        }
    }
}
