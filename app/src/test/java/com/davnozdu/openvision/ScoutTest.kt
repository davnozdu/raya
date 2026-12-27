package com.davnozdu.openvision

import com.davnozdu.openvision.llm.Responses
import com.davnozdu.openvision.sight.Steady
import com.davnozdu.openvision.sight.Zone
import com.davnozdu.openvision.text.Appraisal
import com.davnozdu.openvision.text.Bargain
import com.davnozdu.openvision.text.Deal
import com.davnozdu.openvision.text.Market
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

    @Test fun priceOnTheTag() {
        assertEquals(1299, Bargain.tag("Sluchátka\n1 299 Kč"))
        assertEquals(45, Bargain.tag("44,90 Kč"))
        assertEquals(1299, Bargain.tag("1.299,-"))
        // For a kilogram is no price of the thing; two prices: it is not clear which.
        assertEquals(45, Bargain.tag("44,90 Kč\n112,25 Kč/kg"))
        assertNull(Bargain.tag("999 Kč\n1 299 Kč"))
        assertNull(Bargain.tag("Model 5000"))
    }

    @Test fun whetherAPriceIsFair() {
        val m = Market("Sony", 6790, 5455, "Obchod", "Zboží.cz", "", 30)
        assertEquals(Deal.USUAL, Bargain.judge(6900, m).deal)
        assertTrue(Bargain.judge(6900, m).text, "Дешевле есть за 5455 крон: Obchod" in Bargain.judge(6900, m).text)
        assertEquals(Deal.DEAR, Bargain.judge(9000, m).deal)
        assertTrue("на 2210 крон" in Bargain.judge(9000, m).text)
        assertEquals(Deal.GOOD, Bargain.judge(5400, m).deal)
        assertFalse("Дешевле" in Bargain.judge(5400, m).text)
        // Too cheap to be the same thing.
        assertEquals(Deal.UNKNOWN, Bargain.judge(690, m).deal)
        assertEquals("Обычно 6790 крон, дешевле всего 5455 крон: Obchod.", Bargain.judge(null, m).text)
        assertTrue(Bargain.judge(null, m.copy(offers = 1)).text.startsWith("Данных мало"))
        assertEquals("21 крона, 22 кроны, 11 крон, 112 крон", listOf(21, 22, 11, 112).joinToString { Bargain.crowns(it) })
    }

    @Test fun threeLinesOfTheAi() {
        val seen = Bargain.seen("Наушники Сони, примерно 7 000 крон.\nSony WH-1000XM5\n6 990")
        assertEquals("Sony WH-1000XM5", seen.name); assertEquals(6990, seen.tag)
        val none = Bargain.seen("1. Похоже, старая ваза\n2. -\n3. -")
        assertEquals("Похоже, старая ваза", none.said); assertEquals("", none.name); assertNull(none.tag)
        assertEquals("", Bargain.seen("Наушники").name)
    }

    @Test fun aLineOfTheSearch() {
        val m = Bargain.market("Sony", "Heureka.cz", "6 790 | 5 455 Kč | [Alza](https://alza.cz/x) | https://www.zbozi.cz/vyrobek/sony-wh-1000xm5/")!!
        assertEquals(6790, m.usual); assertEquals(5455, m.low); assertEquals("Alza", m.shop); assertEquals("https://www.zbozi.cz/vyrobek/sony-wh-1000xm5/", m.url)
        assertEquals("sony-wh-1000xm5", Zbozi.named("см. https://www.zbozi.cz/vyrobek/sony-wh-1000xm5/"))
        // The lowest is the price of a case.
        assertNull(Bargain.market("Sony", "", "9 370 | 690 | elviapro | -")!!.low)
        assertNull(Bargain.market("Sony", "", "- | - | - | -"))
        assertNull(Bargain.market("Sony", "", "Ничего не нашлось"))
    }

    @Test fun namesForTheAddress() {
        assertEquals("sony-wh-1000xm6", Bargain.slug("Sony WH-1000XM6"))
        assertEquals("kavovar-de-longhi-ecam-22-110", Bargain.slug("Kávovar De'Longhi ECAM 22.110"))
        assertEquals(listOf("SONY WH-1000XM6"), Bargain.labels(listOf("SONY", "WH-1000XM6", "Made in Malaysia")))
        assertEquals(emptyList<String>(), Bargain.labels(listOf("Majonéza", "250 ml", "44,90 Kč")))
    }

    private fun page(data: String) = "<html><script id=\"__NEXT_DATA__\" type=\"application/json\">{\"props\":{\"pageProps\":{\"data\":$data}}}</script></html>"

    @Test fun aPageOfZbozi() {
        val m = Zbozi.page(page("""{"name":"Sony WH-1000XM6","minPrice":69000,"medianPrice":937000,"maxPrice":1199900,"offers":{"offersCount":30,"items":[
            {"price":69000,"shop":{"name":"elviapro.cz"}},{"price":819300,"shop":{"name":"Sony Center"}},{"price":899900,"shop":{"name":"DATART"}}]}}"""), "u")!!
        assertEquals(9370, m.usual); assertEquals(8193, m.low); assertEquals("Sony Center", m.shop); assertEquals(30, m.offers)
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
        assertEquals(1200, a.low); assertEquals(1600, a.high); assertEquals(3, a.examples.size); assertEquals(1, a.sold)
        assertEquals("Сделана в Зельбе. Сколы снижают цену вдвое.", a.about)
        assertEquals(Deal.DEAR, a.verdict(3000).deal); assertEquals(Deal.GOOD, a.verdict(500).deal); assertEquals(Deal.USUAL, a.verdict(1500).deal)
        assertEquals("Кофейная пара Розенталь, узор Помпадур, Германия, 1947. Такие стоят от 1200 до 1600 крон. Покажите клеймо снизу.", a.aloud(null))
    }

    @Test fun nothingFoundIsSaidSo() {
        val a = Appraisal.of("**ЧТО:** Ваза\n**ЦЕНА:** -\nУВЕРЕННОСТЬ: низкая, клейма нет")!!
        assertEquals("Ваза", a.what); assertNull(a.low)
        assertTrue(a.aloud(null), a.aloud(null).startsWith("Узнала неуверенно. Ваза. За сколько такие продают, найти не удалось."))
        // Only asked for, not sold: a guess, and it is called so.
        assertTrue("прикидка" in Appraisal.of("ЦЕНА: 300-500\nПРИМЕР: 500 Kč, не продано, [x](https://x.cz)")!!.verdict(null).text)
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
