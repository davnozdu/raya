package com.davnozdu.openvision.text

import java.text.Normalizer
import kotlin.math.roundToInt

/** What a thing costs in the shops, in crowns. [offers]: from how many this is known, 0 when it was not told. */
data class Market(val name: String, val usual: Int?, val low: Int?, val shop: String, val from: String, val url: String, val offers: Int = 0)

/** What the AI made of a picture: aloud in Russian, the exact name for the shops, the price on the tag. */
data class Seen(val said: String, val name: String, val tag: Int?)

enum class Deal { GOOD, USUAL, DEAR, UNKNOWN }
data class Judgement(val deal: Deal, val text: String)

/** Whether a price is a fair one. Counted on the phone: an AI is not asked to do sums. */
object Bargain {
    /** Cheaper by less than this is not worth the way. */
    private const val WORTH = 0.93f

    fun judge(tag: Int?, m: Market): Judgement {
        val usual = m.usual ?: m.low ?: return Judgement(Deal.UNKNOWN, "Цен в магазинах не нашлось.")
        val low = m.low?.takeIf { it <= usual }
        val few = if (m.offers in 1..2) "Данных мало. " else ""
        val shop = m.shop.ifEmpty { m.from }
        if (tag == null) return Judgement(Deal.UNKNOWN, few + "Обычно ${crowns(usual)}" + if (low != null && low < usual * WORTH) ", дешевле всего ${crowns(low)}: $shop." else ".")
        val cheaper = if (low != null && low < tag * WORTH) " Дешевле есть за ${crowns(low)}: $shop." else ""
        return when {
            tag < usual * 0.4f -> Judgement(Deal.UNKNOWN, "Цена намного ниже обычной, ${crowns(usual)}. Проверьте, тот ли это товар и новый ли он.")
            tag <= (low ?: 0) * 1.02f || tag <= usual * 0.85f -> Judgement(Deal.GOOD, few + "Хорошая цена. Обычно ${crowns(usual)}.$cheaper")
            tag <= usual * 1.08f -> Judgement(Deal.USUAL, few + "Цена обычная.$cheaper")
            else -> Judgement(Deal.DEAR, few + "Дороже обычного на ${crowns(tag - usual)}.$cheaper")
        }
    }

    fun crowns(n: Int): String = "$n " + when {
        n % 100 in 11..14 -> "крон"
        n % 10 == 1 -> "крона"
        n % 10 in 2..4 -> "кроны"
        else -> "крон"
    }

    private val price = Regex("(?<![\\d.,])(\\d{1,3}(?:[ \\u00a0\\u202f.]\\d{3})+|\\d{1,6})(?:[.,](\\d{2}|-{1,2}|–))?\\s*(?:Kč|Kc|CZK|,-)(?!\\s*/)", RegexOption.IGNORE_CASE)

    /** The price that stands on a tag; null when there is none, or several and it is not clear which. A price for a kilogram does not count. */
    fun tag(text: String): Int? = price.findAll(text).mapNotNull { number(it.groupValues[1], it.groupValues[2]) }.distinct().singleOrNull()

    private fun number(whole: String, part: String): Int? {
        val n = whole.filter(Char::isDigit).toIntOrNull() ?: return null
        return (n + (part.toIntOrNull() ?: 0) / 100f).roundToInt().takeIf { it > 0 }
    }

    /** A number of crowns as an AI writes it: «5 455 Kč», «44,90». */
    fun number(text: String): Int? = Regex("(\\d{1,3}(?:[ \\u00a0\\u202f.]\\d{3})+|\\d+)(?:[.,](\\d{1,2})(?!\\d))?").find(text)?.let { number(it.groupValues[1], it.groupValues[2].padEnd(2, '0')) }

    /** The answer about a picture, three lines, as far as it has come. */
    fun seen(text: String): Seen {
        val lines = text.lines().map { it.trim().replace(Regex("^(?:[-*•]\\s+|\\d[.):]\\s+)"), "").replace("**", "").trim() }.filter { it.isNotEmpty() }
        val name = lines.getOrElse(1) { "" }.trim('"', '«', '»', '.', ' ')
        return Seen(lines.getOrElse(0) { "" }, if (name.none(Char::isLetterOrDigit)) "" else name, lines.getOrNull(2)?.let { number(it) })
    }

    /** One line of a search: usual | lowest | shop | address. */
    fun market(name: String, from: String, answer: String): Market? {
        val line = answer.lines().firstOrNull { it.count { c -> c == '|' } >= 2 } ?: return null
        val part = line.trim().trim('|').split('|').map { it.trim() }
        val usual = number(part[0]); val low = part.getOrNull(1)?.let { number(it) }
        if (usual == null && low == null) return null
        val address = Regex("https?://[^\\s|)\\]>]+")
        val url = (part.drop(3) + part.drop(2)).firstNotNullOfOrNull { address.find(it)?.value }.orEmpty()
        val shop = part.getOrElse(2) { "" }.let { s -> Regex("\\[([^\\]]*)]").find(s)?.groupValues?.get(1) ?: address.replace(s, "") }.trim().let { if (it.none(Char::isLetterOrDigit)) "" else it }
        return Market(name, usual, low?.takeIf { usual == null || it >= usual * CHEAPEST }, shop, from, url)
    }

    /** Below this part of the usual price it is a case or a spare part, not the thing itself. */
    const val CHEAPEST = 0.5f

    /** The address of a thing on Zboží.cz is its name: «Sony WH-1000XM5» → «sony-wh-1000xm5». */
    fun slug(name: String) = Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]+"), "-").trim('-')

    private val model = Regex("(?=[\\w-]*\\d)(?=[\\w-]*[A-Za-z])[A-Za-z0-9][\\w-]{3,}")

    /** Names that the label itself may give, before any AI: the maker and the model on one line, or on two that follow each other. Only with a
     * model like «WH-1000XM5», which cannot mean something else. */
    fun labels(lines: List<String>): List<String> {
        val clean = lines.map { it.trim() }.filter { it.isNotEmpty() && it.length <= 60 && !price.containsMatchIn(it) }
        val out = mutableListOf<String>()
        for ((i, line) in clean.withIndex()) {
            if (!model.containsMatchIn(line)) continue
            if (' ' in line) out += line
            clean.getOrNull(i - 1)?.let { if (it.count { c -> c == ' ' } <= 1 && it.all { c -> c.isLetter() || c == ' ' || c == '-' }) out += "$it $line" }
        }
        return out.distinctBy(::slug).take(2)
    }
}
