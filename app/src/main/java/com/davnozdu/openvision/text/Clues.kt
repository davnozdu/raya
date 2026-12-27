package com.davnozdu.openvision.text

import kotlin.math.pow

/** Where the owner is, put together from what is said to her, what the camera sees and what the map has nearby. One does not get from a market
 * into a museum within five minutes: a place that was named holds for half an hour, and longer while the talk stays with it. All times in ms. */
class Clues {
    private class Clue(val mode: Mode, val weight: Float, val at: Long)
    private val all = ArrayDeque<Clue>()
    private var name: Mode? = null
    private var until = 0L
    private var askedAt = -HOLD_MS

    /** Said or chosen plainly; null: he is somewhere else now, or it does not matter. */
    fun name(mode: Mode?, now: Long) { name = mode; until = now + HOLD_MS; askedAt = now; all.clear() }
    fun named(now: Long): Mode? = name?.takeIf { now < until }

    fun add(mode: Mode, weight: Float, now: Long) {
        if (mode == Mode.AUTO || mode == Mode.TALK) return
        if (named(now) == mode) until = now + HOLD_MS
        all.addLast(Clue(mode, weight, now))
        while (all.size > MOST) all.removeFirst()
    }

    /** Words that belong to a place, wherever they stand in [phrase]; «в музее» weighs twice as much as «картина». */
    fun hear(phrase: String, now: Long) {
        val text = ModelAnswer.plain(phrase)
        if (!Mode.ofNow(text)) return
        for ((mode, cue) in WORDS) { val n = cue.findAll(text).count() + Mode.places(text).count { it == mode }; if (n > 0) add(mode, minOf(n, 3).toFloat(), now) }
    }

    /** A named place, or one that more speaks for than for any other. */
    fun where(now: Long): Mode? = named(now) ?: ranked(now).let { r -> r.firstOrNull()?.takeIf { it.second >= ENOUGH && it.second >= 1.5 * (r.getOrNull(1)?.second ?: 0.0) }?.first }

    /** Two places that as much speaks for. */
    fun doubt(now: Long): Pair<Mode, Mode>? = if (where(now) != null) null else ranked(now).let { r -> if (r.size > 1 && r[1].second >= 0.7) r[0].first to r[1].first else null }

    /** She asks once and is not a bother: the next time after half an hour. */
    fun mayAsk(now: Long) = where(now) == null && now - askedAt >= HOLD_MS
    fun asked(now: Long) { askedAt = now }

    private fun ranked(now: Long) = all.filter { now - it.at < HOLD_MS }.groupBy { it.mode }.map { (mode, list) -> mode to list.sumOf { it.weight * 0.5.pow((now - it.at).toDouble() / HALF_MS) } }.sortedByDescending { it.second }

    private companion object {
        const val HOLD_MS = 30 * 60_000L
        const val HALF_MS = 15 * 60_000L
        const val ENOUGH = 1.8
        const val MOST = 40
        val WORDS = listOf(
            Mode.SHOP to "магазин|супермаркет|ценник|скидк|сколько (это |он |она |оно )?стоит|какая цена|(^| )цену( |$)|(^| )полк[аеиу]( |$)|на кассе",
            Mode.FLEA to "барахолк|блошин|(^| )рын(ок|к)|базар|антиквар|старинн|винтаж|клейм|подержан|картин|(^| )монет",
            Mode.MUSEUM to "музе|галере|выставк|экспонат|картин|скульптур|художник|экскурс|дворец|дворц|(^| )зам(ок|к)",
            Mode.WALK to "улиц|(^| )гуля|прогул|площад|памятник|здани|собор|церк|крепост|развалин",
            Mode.MENU to "(^| )меню|блюд|официант|ресторан|(^| )кафе( |$)|порци").map { (mode, cue) -> mode to Regex(cue) }
    }
}
