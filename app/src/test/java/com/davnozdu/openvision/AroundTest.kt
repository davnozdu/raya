package com.davnozdu.openvision

import com.davnozdu.openvision.text.Around
import com.davnozdu.openvision.text.Facts
import com.davnozdu.openvision.text.Hours
import com.davnozdu.openvision.text.ModelAnswer
import com.davnozdu.openvision.text.Site
import com.davnozdu.openvision.text.Want
import java.time.LocalDateTime
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AroundTest {
    /** A Sunday. */
    private val noon = LocalDateTime.of(2026, 12, 27, 12, 0)

    @Test fun hoursAreRead() {
        assertEquals("открыто до 17:00", Hours.now("Mo-Su 10:00-17:00", noon))
        assertEquals("открыто до 18:00", Hours.now("Tu-We,Fr-Su 10:00-18:00; Th 10:00-20:00", noon))
        assertEquals("открыто до 20:00", Hours.now("Tu-We,Fr-Su 10:00-18:00; Th 10:00-20:00", noon.minusDays(3)))
        assertEquals("сегодня закрыто", Hours.now("Mo-Sa 11:00-18:00", noon))
        assertEquals("открыто до 18:00", Hours.now("May-Sep 10:00-19:00; Oct-Apr 10:00-18:00", noon))
        assertEquals("закрыто, откроется в 18:00", Hours.now("Mo-Su 18:00-00:05", noon))
        assertEquals("открыто до 0:05", Hours.now("Mo-Su 18:00-00:05", noon.withHour(23)))
        assertEquals("открыто до 2:00", Hours.now("Sa 18:00-02:00", noon.withHour(1)))
        assertEquals("закрыто, откроется в 13:00", Hours.now("PH,Mo-Su 10:00-12:00,13:00-17:00", noon))
        assertEquals("уже закрыто", Hours.now("Mo-Su 10:00-17:00", noon.withHour(20)))
        assertEquals("сегодня закрыто", Hours.now("Mo-Su 09:00-17:00; Dec 24-26 off; Su off", noon))
        assertEquals("сегодня закрыто", Hours.now("Mo-Su 09:00-17:00; Dec 24-26 off", noon.minusDays(1)))
        assertEquals("закрыто, откроется в 18:00", Hours.now("Su-Th 18:00-02:00, Fr-Sa 18:00-05:00; PH off", noon))
        assertEquals("открыто до 0:00", Hours.now("Su-Th 11:00-23:00, Fr,Sa 11:00-24:00", noon.minusDays(1)))
        assertEquals("открыто круглосуточно", Hours.now("24/7", noon))
    }

    @Test fun whatIsNotUnderstoodIsNotGuessed() {
        for (t in listOf("\"v zimě zavřeno\"", "sunrise-sunset", "Mo-Fr 10:00+", "", "2026 Dec 01-31 10:00-12:00")) assertNull(t, Hours.now(t, noon))
    }

    private fun element(id: Int, name: String, lat: Double, lon: Double, vararg tags: Pair<String, String>) =
        JSONObject().put("type", "way").put("id", id).put("center", JSONObject().put("lat", lat).put("lon", lon)).put("tags", JSONObject(mapOf("name" to name) + tags))

    private val map = Around.ofMap(JSONObject().put("elements", org.json.JSONArray(listOf(
        element(1, "Embryo", 50.0876, 14.4214, "tourism" to "artwork"),
        element(2, "Palác Kinských", 50.0880, 14.4218, "historic" to "palace", "tourism" to "gallery", "wikidata" to "Q1", "opening_hours" to "Tu-Su 10:00-18:00"),
        element(3, "Palác Kinských", 50.0880, 14.4219, "historic" to "building", "wikidata" to "Q1")))))
    private val wiki = Around.ofWiki(JSONObject("""{"query":{"pages":[{"title":"Дворец Кинских","length":9000,"description":"дворец в Праге","coordinates":[{"lat":50.088,"lon":14.4218}],"pageprops":{"wikibase_item":"Q1"}},
        {"title":"Прага","length":129000,"coordinates":[{"lat":50.0875,"lon":14.4213}],"pageprops":{"wikibase_item":"Q2"}},{"title":"Без места"}]}}"""), "ru")

    @Test fun theMapAndWikipediaMeanTheSame() {
        val a = Around.of(Want.SIGHTS, 50.0875, 14.4213, noon, map, listOf(wiki))
        assertEquals(listOf("Дворец Кинских", "Embryo"), a.sites.map { it.name })
        assertEquals("дворец", a.sites[0].kind); assertEquals("ru:Дворец Кинских", a.sites[0].wiki)
        val told = a.told(null, noon)
        assertTrue(told, "- Дворец Кинских (дворец в Праге); 70 м на северо-восток; открыто до 18:00" in told)
        // It is not on the map, but there is a page about it.
        assertTrue(told, "Прага" in told)
        assertTrue(a.shown(null, noon), "[Дворец Кинских](https://www.google.com/maps/dir/?api=1&travelmode=walking&destination=50.088,14.4218)" in a.shown(null, noon))
        assertTrue(a.told(32f, noon), "70 м впереди;" in a.told(32f, noon)); assertTrue("70 м сзади" in a.told(212f, noon)); assertTrue("70 м справа" in a.told(300f, noon)); assertTrue("70 м слева" in a.told(122f, noon))
        assertEquals("Дворец Кинских", a.candidates(32f).first { it.name != "Прага" }.name)
    }

    @Test fun theKitchenIsNamedInRussian() {
        val s = Around.ofMap(JSONObject().put("elements", org.json.JSONArray(listOf(element(1, "Navona", 50.0, 14.0, "amenity" to "restaurant", "cuisine" to "pizza;italian;xyz"), element(2, "U Lva", 50.0, 14.001, "amenity" to "pub", "cuisine" to "xyz")))))
        assertEquals(listOf("пицца, итальянская кухня", ""), s.map { it.about })
        val shown = Around.of(Want.FOOD, 50.0, 14.0, noon, s).shown(null, noon)
        assertTrue(shown, "): ресторан, пицца, итальянская кухня, прямо здесь\n" in shown); assertTrue(shown, "): пивная, 70 м на восток" in shown)
    }

    @Test fun whatIsOpenComesFirst() {
        fun cafe(name: String, lat: Double, hours: String) = Site(name, "кафе", lat, 14.4213, hours)
        val a = Around.of(Want.FOOD, 50.0875, 14.4213, noon, listOf(cafe("Закрытое", 50.0876, "Mo-Fr 10:00-18:00"), cafe("Дальнее", 50.0890, "Mo-Su 10:00-22:00"), cafe("Неизвестно", 50.0880, ""), cafe("Сеть", 50.0881, ""), cafe("Сеть", 50.0884, "")))
        assertEquals(listOf("Неизвестно", "Сеть", "Сеть", "Дальнее", "Закрытое"), a.sites.map { it.name })
        assertTrue("[amenity" in Around.query(Want.FOOD, 50.0, 14.0, 350)); assertTrue("(around:350,50.0,14.0)" in Around.query(Want.FOOD, 50.0, 14.0, 350))
    }

    @Test fun theQuestionSaysWhatIsWanted() {
        fun want(t: String) = if (Facts.AROUND in Facts.of(t)) Want.of(ModelAnswer.plain(t)) else null
        for ((t, w) in listOf("Куда здесь сходить?" to Want.SIGHTS, "Что интересного есть рядом?" to Want.SIGHTS, "Что здесь посмотреть?" to Want.SIGHTS, "Где тут поесть?" to Want.FOOD, "Где есть ресторан поблизости?" to Want.FOOD,
            "Есть рядом музей?" to Want.SIGHTS, "Где ближайший туалет?" to Want.TOILET, "Какие есть достопримечательности?" to Want.SIGHTS, "Где можно пообедать?" to Want.FOOD, "Что интересного в округе?" to Want.SIGHTS)) assertEquals(t, w, want(t))
        // Another place is meant, or none at all.
        for (t in listOf("Куда сходить в Токио?", "Расскажи интересную историю", "Где я?", "Какая погода рядом с домом?", "Сколько стоит ресторан построить?")) assertNull(t, want(t))
        assertFalse(Facts.PLACE in Facts.of("Что интересного рядом?"))
    }
}
