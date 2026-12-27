package com.davnozdu.openvision.text

import java.time.LocalDate
import java.time.LocalDateTime

/** Opening hours as the map writes them, «Tu-We,Fr-Su 10:00-18:00; Th 10:00-20:00», and whether it is open now. What is not surely understood is
 * not guessed at: then the words of the map stand as they are. Public holidays are not known here. */
object Hours {
    private const val DAY = "(?:Mo|Tu|We|Th|Fr|Sa|Su|PH|SH)"
    private const val MONTH = "(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)"
    private const val DATE = "$MONTH(?:\\s+\\d{1,2})?"
    private const val TIME = "\\d{1,2}:\\d{2}\\s*-\\s*\\d{1,2}:\\d{2}"
    private val rule = Regex("^(?:($DATE(?:\\s*-\\s*(?:$DATE|\\d{1,2}))?(?:\\s*,\\s*$DATE(?:\\s*-\\s*(?:$DATE|\\d{1,2}))?)*)\\s*:?)?\\s*(?:($DAY(?:\\s*-\\s*$DAY)?(?:\\s*,\\s*$DAY(?:\\s*-\\s*$DAY)?)*)\\s*:?)?\\s*($TIME(?:\\s*,\\s*$TIME)*|off|closed|24/7)?$")
    /** Some write a comma where a semicolon belongs: «Su-Th 18:00-02:00, Fr-Sa 18:00-05:00». */
    private val apart = Regex(";|(?<=\\d),(?=\\s*$DAY)")
    private val days = listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su")
    private val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    private class Rule(val dates: List<IntRange>, val days: Set<Int>?, val spans: List<IntRange>)

    /** «открыто до 18:00», «закрыто, откроется в 10:00», «сегодня закрыто»; null when it is not understood. */
    fun now(text: String, at: LocalDateTime): String? {
        val rules = text.split(apart).map { it.trim() }.filter { it.isNotEmpty() }.map { read(it) ?: return null }.ifEmpty { return null }
        val minute = at.hour * 60 + at.minute
        val today = spans(rules, at.toLocalDate())
        // After midnight the last evening may still go on.
        val late = spans(rules, at.toLocalDate().minusDays(1)).firstOrNull { minute + DAY_MINUTES in it.first until it.last }
        if (late != null) return "открыто до ${clock(late.last)}"
        today.firstOrNull { minute in it.first until it.last }?.let { return if (it.first == 0 && it.last == DAY_MINUTES) "открыто круглосуточно" else "открыто до ${clock(it.last)}" }
        return today.filter { it.first > minute }.minByOrNull { it.first }?.let { "закрыто, откроется в ${clock(it.first)}" } ?: if (today.isEmpty()) "сегодня закрыто" else "уже закрыто"
    }

    private const val DAY_MINUTES = 24 * 60
    private fun clock(minute: Int) = "%d:%02d".format(minute / 60 % 24, minute % 60)

    /** The last rule that is about this day counts. */
    private fun spans(rules: List<Rule>, date: LocalDate): List<IntRange> {
        val day = date.monthValue * 100 + date.dayOfMonth
        return rules.lastOrNull { r -> (r.dates.isEmpty() || r.dates.any { if (it.first <= it.last) day in it.first..it.last else day >= it.first || day <= it.last }) && (r.days == null || date.dayOfWeek.value - 1 in r.days) }?.spans.orEmpty()
    }

    private fun read(text: String): Rule? {
        val m = rule.find(text) ?: return null
        val (dates, week, times) = m.destructured
        if (times.isEmpty()) return null
        return Rule(if (dates.isEmpty()) emptyList() else dates.split(',').map { range(it.trim()) }, if (week.isEmpty()) null else week.split(',').flatMap { part ->
            val (from, to) = part.split('-').map { days.indexOf(it.trim()) }.let { it.first() to it.last() }
            // A holiday or the school's are no day of the week.
            if (from < 0 || to < 0) emptyList() else if (from <= to) (from..to).toList() else (from..6) + (0..to)
        }.toSet(), when (times) {
            "off", "closed" -> emptyList()
            "24/7" -> listOf(0..DAY_MINUTES)
            else -> times.split(',').map { span -> val (from, to) = span.split('-').map { t -> t.trim().split(':').let { it[0].toInt() * 60 + it[1].toInt() } }; from..(if (to <= from) to + DAY_MINUTES else to) }
        })
    }

    /** «May-Sep», «Apr 15-Oct 31», «Dec 24-26», as 415..1031. */
    private fun range(text: String): IntRange {
        val (a, b) = text.split('-').map { it.trim() }.let { it.first() to it.last() }
        fun month(t: String) = months.indexOf(t.take(3)) + 1
        fun day(t: String) = t.drop(3).trim().toIntOrNull()
        val from = month(a) * 100 + (day(a) ?: 1)
        return from..(if (b[0].isDigit()) month(a) * 100 + b.toInt() else month(b) * 100 + (day(b) ?: 31))
    }
}
