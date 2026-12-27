package com.davnozdu.openvision

import com.davnozdu.openvision.llm.Responses
import com.davnozdu.openvision.sight.Steady
import com.davnozdu.openvision.sight.Zone
import com.davnozdu.openvision.text.Appraisal
import com.davnozdu.openvision.text.Bargain
import com.davnozdu.openvision.text.Deal
import com.davnozdu.openvision.text.Land
import com.davnozdu.openvision.text.Market
import com.davnozdu.openvision.text.Mode
import com.davnozdu.openvision.text.Money
import com.davnozdu.openvision.tools.Zbozi
import java.nio.ByteBuffer
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoutTest {
    private fun look(seed: Int, brighter: Int = 0) = IntArray(Steady.SIDE * Steady.SIDE) { (it * seed) % 97 + brighter }

    @Test fun aHandThatRestsIsToldOnce() {
        val s = Steady()
        assertFalse(s.feed(look(7), 0, true))
        assertFalse(s.feed(look(7), 100, true))
        assertTrue(s.feed(look(7), 300, true))
        assertFalse(s.feed(look(7), 900, true))
        // The camera has made it brighter: the same thing.
        assertFalse(s.feed(look(7, 20), 1000, true)); assertFalse(s.feed(look(7, 20), 1400, true))
        assertFalse(s.feed(look(31), 1500, true)); assertFalse(s.feed(look(31), 1600, true))
        assertTrue(s.feed(look(31), 1800, true))
    }

    @Test fun nothingIsAskedOfABlurredPicture() {
        val s = Steady()
        for (t in 0L..1000L step 100) assertFalse(s.feed(look(7), t, false))
        assertTrue(s.feed(look(7), 1100, true))
        s.again()
        assertTrue(s.feed(look(7), 1200, true))
        s.again(); s.taken()
        assertFalse(s.feed(look(7), 1300, true))
    }

    @Test fun theFrameLiesInTheMiddle() {
        // The sensor lies on its side: across the screen is its height.
        assertEquals(Zone(279, 101, 279 + 1362, 101 + 1238), Steady.frame(1920, 1440, true))
        val z = Steady.frame(1440, 1920, false)
        assertEquals(1238, z.width); assertEquals(1362, z.height)
        val dots = ByteBuffer.allocate(64 * 48 * 4)
        for (y in 0 until 48) for (x in 0 until 64) for (c in 0..2) dots.put((y * 64 + x) * 4 + c, (if (x < 32) 10 else 200).toByte())
        val grid = Steady.grid(dots, 64 * 4, 4, Zone(0, 0, 64, 48))
        assertEquals(10, grid.first()); assertEquals(200, grid.last())
    }

    private val crowns = Money.of("CZK")
    private val euros = Money.of("EUR")

    @Test fun priceOnTheTag() {
        assertEquals(129900, crowns.tag("Sluchátka\n1 299 Kč"))
        assertEquals(4490, crowns.tag("44,90 Kč"))
        assertEquals(129900, crowns.tag("1.299,-"))
        // For a kilogram is no price of the thing, for a piece it is; two prices: it is not clear which.
        assertEquals(4490, crowns.tag("44,90 Kč\n112,25 Kč/kg"))
        assertEquals(4490, crowns.tag("44,90 Kč/ks"))
        assertNull(crowns.tag("999 Kč\n1 299 Kč"))
        assertNull(crowns.tag("Model 5000"))
        assertEquals(199, euros.tag("Kaffee 500 g\n1,99 €\n3,98 €/kg"))
        assertEquals(129950, euros.tag("€ 1.299,50"))
        assertNull(euros.tag("44,90 Kč"))
        // Not every «kr» is money.
        assertNull(Money.of("SEK").tag("12 kräftor")); assertEquals(1200, Money.of("SEK").tag("12 kr"))
    }

    @Test fun moneyInWords() {
        assertEquals("21 крона, 22 кроны, 11 крон, 112 крон, 45 крон", listOf(2100, 2200, 1100, 11200, 4490).joinToString { crowns.say(it) })
        assertEquals("2 евро 49, 99 центов, 5 евро, 130 евро", listOf(249, 99, 500, 12990).joinToString { euros.say(it) })
        assertEquals("от 300 до 800 крон", crowns.range(30000, 80000)); assertEquals("примерно 342 кроны", crowns.range(34200, 34200))
        assertEquals(listOf(120000, 160000), Money.amounts("1 200-1 600 Kč")); assertEquals(listOf(30000, 80000), Money.amounts("300–800"))
    }

    @Test fun whetherAPriceIsFair() {
        val m = Market("Sony", 679000, 545500, "Obchod", "Zboží.cz", "", 30)
        fun judge(tag: Int?, of: Market = m) = Bargain.judge(tag, of, crowns)
        assertEquals(Deal.USUAL, judge(690000).deal)
        assertTrue(judge(690000).text, "Дешевле есть за 5455 крон: Obchod" in judge(690000).text)
        assertEquals(Deal.DEAR, judge(900000).deal)
        assertTrue("на 2210 крон" in judge(900000).text)
        assertEquals(Deal.GOOD, judge(540000).deal)
        assertFalse("Дешевле" in judge(540000).text)
        // Too cheap to be the same thing.
        assertEquals(Deal.UNKNOWN, judge(69000).deal)
        assertEquals("Обычно 6790 крон, дешевле всего 5455 крон: Obchod.", judge(null).text)
        assertTrue(judge(null, m.copy(offers = 1)).text.startsWith("Данных мало"))
        assertTrue("за 5455 крон: Originalky.cz." in judge(690000, m.copy(shop = "Originalky.cz s.r.o.")).text)
        assertTrue(": Alza.cz." in judge(690000, m.copy(shop = "Alza.cz a.s.")).text)
        // In euros the cents decide.
        assertEquals("Дороже обычного на 50 центов.", Bargain.judge(249, Market("Kaffee", 199, 199, "", "", ""), euros).text.substringBefore(" Дешевле"))
    }

    @Test fun eachPlaceHasItsOwnOrders() {
        val german = Land.of("de")!!
        for (mode in Mode.entries) {
            assertTrue(mode.name, "Германия" in mode.orders(german)); assertFalse(mode.name, "крон" in mode.orders(german))
            assertTrue(mode.question.isNotEmpty());
        }
        assertTrue("kleinanzeigen.de" in Mode.FLEA.orders(german))
        assertTrue("Прага, музей" in Mode.MUSEUM.orders(Land.HOME, "Прага, музей")); assertFalse("Телефон сейчас" in Mode.MUSEUM.orders(Land.HOME))
        assertTrue(Mode.FLEA.glance(german).isNotEmpty()); assertEquals("", Mode.TALK.glance(german))
        for (mode in listOf(Mode.WALK, Mode.MUSEUM)) assertTrue(mode.name, "Цену билета" in mode.orders(german))
        // Of a menu only the advice is heard.
        assertEquals("Возьмите гуляш", Mode.MENU.aloud("\nВозьмите гуляш\nСуп, 80")); assertEquals("а\nб", Mode.MUSEUM.aloud("а\nб"))
        assertEquals(Mode.AUTO, Mode.of("что-то старое")); assertNull(Land.of("XX"))
    }

    @Test fun threeLinesOfTheAi() {
        val seen = Bargain.seen("Наушники Сони, примерно 7 000 крон.\nSony WH-1000XM5\n6 990")
        assertEquals("Sony WH-1000XM5", seen.name); assertEquals(699000, seen.tag)
        val none = Bargain.seen("1. Похоже, старая ваза\n2. -\n3. -")
        assertEquals("Похоже, старая ваза", none.said); assertEquals("", none.name); assertNull(none.tag)
        assertEquals("", Bargain.seen("Наушники").name)
    }

    @Test fun aLineOfTheSearch() {
        val m = Bargain.market("Sony", "Heureka.cz", "6 790 | 5 455 Kč | [Alza](https://alza.cz/x) | https://www.zbozi.cz/vyrobek/sony-wh-1000xm5/")!!
        assertEquals(679000, m.usual); assertEquals(545500, m.low); assertEquals("Alza", m.shop); assertEquals("https://www.zbozi.cz/vyrobek/sony-wh-1000xm5/", m.url)
        assertEquals("sony-wh-1000xm5", Zbozi.named("см. https://www.zbozi.cz/vyrobek/sony-wh-1000xm5/"))
        // The lowest is the price of a case.
        assertNull(Bargain.market("Sony", "", "9 370 | 690 | elviapro | -")!!.low)
        assertNull(Bargain.market("Sony", "", "- | - | - | -"))
        assertNull(Bargain.market("Sony", "", "Ничего не нашлось"))
    }

    @Test fun namesForTheAddress() {
        assertEquals("sony-wh-1000xm6", Bargain.slug("Sony WH-1000XM6"))
        assertEquals("kavovar-de-longhi-ecam-22-110", Bargain.slug("Kávovar De'Longhi ECAM 22.110"))
        assertEquals(listOf("SONY WH-1000XM6"), Bargain.labels(listOf("SONY", "WH-1000XM6", "Made in Malaysia"), crowns))
        assertEquals(emptyList<String>(), Bargain.labels(listOf("Majonéza", "250 ml", "44,90 Kč"), crowns))
    }

    private fun page(data: String) = "<html><script id=\"__NEXT_DATA__\" type=\"application/json\">{\"props\":{\"pageProps\":{\"data\":$data}}}</script></html>"

    @Test fun aPageOfZbozi() {
        val m = Zbozi.page(page("""{"name":"Sony WH-1000XM6","minPrice":69000,"medianPrice":937000,"maxPrice":1199900,"offers":{"offersCount":30,"items":[
            {"price":69000,"shop":{"name":"elviapro.cz"}},{"price":819300,"shop":{"name":"Sony Center"}},{"price":899900,"shop":{"name":"DATART"}}]}}"""), "u")!!
        assertEquals(937000, m.usual); assertEquals(819300, m.low); assertEquals("Sony Center", m.shop); assertEquals(30, m.offers)
        assertNull(Zbozi.page(page("{}"), "u"))
        assertNull(Zbozi.page("<html></html>", "u"))
    }

    private val answer = """
        ЧТО: Кофейная пара Розенталь, узор Помпадур, Германия, 1947
        ЦЕНА: 1 200-1 600 Kč
        УВЕРЕННОСТЬ: средняя, клеймо видно не полностью
        ВАЖНО: Покажите клеймо снизу
        О ВЕЩИ: Сделана в Зельбе.
        Сколы снижают цену вдвое.
        ПРИМЕР: 1 600 Kč, продано 22. 10. 2026, такая же пара, [livebid.cz](https://livebid.cz/x)
        ПРИМЕР: 2 000 Kč, просят, похожая, [bazos.cz](https://bazos.cz/y)
        ПРИМЕР: 900 Kč, продано, без адреса
    """.trimIndent()

    @Test fun whatAnOldThingIsWorth() {
        val a = Appraisal.of(answer)!!
        assertEquals(120000, a.low); assertEquals(160000, a.high); assertEquals(3, a.examples.size); assertEquals(1, a.sold)
        assertEquals("Сделана в Зельбе. Сколы снижают цену вдвое.", a.about)
        assertEquals(Deal.DEAR, a.verdict(300000, crowns).deal); assertEquals(Deal.GOOD, a.verdict(50000, crowns).deal); assertEquals(Deal.USUAL, a.verdict(150000, crowns).deal)
        assertEquals("Кофейная пара Розенталь, узор Помпадур, Германия, 1947. Такие стоят от 1200 до 1600 крон. Покажите клеймо снизу.", a.aloud(null, crowns))
    }

    @Test fun nothingFoundIsSaidSo() {
        val a = Appraisal.of("**ЧТО:** Ваза\n**ЦЕНА:** -\nУВЕРЕННОСТЬ: низкая, клейма нет")!!
        assertEquals("Ваза", a.what); assertNull(a.low)
        assertTrue(a.aloud(null, crowns), a.aloud(null, crowns).startsWith("Узнала неуверенно. Ваза. За сколько такие продают, найти не удалось."))
        // Only asked for, not sold: a guess, and it is called so.
        assertTrue("прикидка" in Appraisal.of("ЦЕНА: 300-500\nПРИМЕР: 500 Kč, не продано, [x](https://x.cz)")!!.verdict(null, crowns).text)
        // Sources are for the eyes, and once is enough.
        val cited = Appraisal.of("ЧТО: Ваза ([a.cz](https://a.cz/1))\nПРИМЕР: 500 Kč, продано, [a.cz](https://a.cz/1). ([a.cz](https://a.cz/1))")!!
        assertEquals("Ваза", cited.what); assertEquals("500 Kč, продано, [a.cz](https://a.cz/1).", cited.examples.single())
        assertNull(Appraisal.of(""))
        assertNull(Appraisal.of("Сейчас поищу"))
    }

    @Test fun theSearchKeepsToItsSites() {
        val tools = JSONArray("""[{"type":"function","function":{"name":"web_search"}}]""")
        val search = Responses.request("m", emptyList(), tools, sites = listOf("zbozi.cz")).getJSONArray("tools").getJSONObject(0)
        assertEquals("web_search", search.getString("type"))
        assertEquals("zbozi.cz", search.getJSONObject("filters").getJSONArray("allowed_domains").getString(0))
        val plain = Responses.request("m", emptyList(), tools).getJSONArray("tools")
        // An empty group of functions is refused.
        assertEquals(1, plain.length()); assertFalse(plain.getJSONObject(0).has("filters"))
    }
}
