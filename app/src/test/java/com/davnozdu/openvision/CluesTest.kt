package com.davnozdu.openvision

import com.davnozdu.openvision.text.Clues
import com.davnozdu.openvision.text.Land
import com.davnozdu.openvision.text.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CluesTest {
    private val minute = 60_000L

    @Test fun thePlaceIsSaidPlainly() {
        for ((phrase, mode) in listOf("Я в магазине, посмотри, сколько стоит товар" to Mode.SHOP, "я на рынке" to Mode.FLEA, "Мы сейчас на барахолке" to Mode.FLEA, "Я в музее" to Mode.MUSEUM,
            "я сейчас в старом дворце" to Mode.MUSEUM, "Я на улице" to Mode.WALK, "Гуляем по городу" to Mode.WALK, "Я гуляю" to Mode.WALK, "сижу в кафе, переведи меню" to Mode.MENU, "Зашли в торговый центр" to Mode.SHOP,
            "Режим музея" to Mode.MUSEUM, "включи режим барахолка" to Mode.FLEA, "режим авто" to Mode.AUTO, "Я уже дома" to Mode.AUTO)) assertEquals(phrase, mode, Mode.said(phrase))
        for (phrase in listOf("Хочу в ресторан", "Я хочу в музей", "я был в музее", "Завтра я в музее", "Напомни, когда я в магазине", "Я не в магазине", "сколько стоит билет в музей", "Что передо мной", "я на парковке"))
            assertNull(phrase, Mode.said(phrase))
        assertEquals(Mode.SHOP, Mode.answered("В магазине")); assertEquals(Mode.FLEA, Mode.answered("рынок")); assertEquals(Mode.WALK, Mode.answered("Гуляю")); assertNull(Mode.answered("не скажу"))
    }

    @Test fun nothingButThePlace() {
        for (phrase in listOf("Я в музее", "Рая, я сейчас на рынке", "Режим музея", "я гуляю")) assertTrue(phrase, Mode.only(phrase))
        for (phrase in listOf("Я в магазине, посмотри цену", "я в музее, что это за картина")) assertFalse(phrase, Mode.only(phrase))
        assertTrue(Mode.looks("Я в магазине, посмотри, сколько стоит")); assertTrue(Mode.looks("что это?")); assertFalse(Mode.looks("Я в музее"))
    }

    @Test fun aPlaceHoldsForHalfAnHour() {
        val c = Clues()
        c.name(Mode.FLEA, 0)
        // A market does not become a museum within five minutes.
        c.hear("что это за картина", 5 * minute)
        assertEquals(Mode.FLEA, c.where(6 * minute))
        assertNull(c.named(40 * minute))
        // Whoever goes on talking about it is still there.
        c.name(Mode.SHOP, 0); c.hear("а тут какая скидка", 25 * minute)
        assertEquals(Mode.SHOP, c.named(50 * minute)); assertNull(c.named(56 * minute))
        c.name(null, 60 * minute); assertNull(c.where(60 * minute))
    }

    @Test fun wordsAddUp() {
        val c = Clues()
        c.hear("Сколько стоит этот майонез", 0); assertNull(c.where(0))
        c.hear("а в магазине дешевле?", minute); assertEquals(Mode.SHOP, c.where(minute))
        assertNull(c.where(45 * minute))
        // Of another time, or the way to it.
        val d = Clues()
        for (phrase in listOf("завтра пойду в музей", "где ближайший музей", "я был в музее вчера")) d.hear(phrase, 0)
        assertNull(d.where(0)); assertNull(d.doubt(0))
        d.add(Mode.TALK, 9f, 0); assertNull(d.where(0))
    }

    @Test fun sheAsksOnce() {
        val c = Clues()
        assertTrue(c.mayAsk(0))
        // A picture is seen in a museum and on a market alike.
        c.hear("посмотри картину", 0)
        assertEquals(setOf(Mode.FLEA, Mode.MUSEUM), c.doubt(0)!!.toList().toSet())
        assertTrue(c.mayAsk(0)); c.asked(0)
        assertFalse(c.mayAsk(29 * minute)); assertTrue(c.mayAsk(31 * minute))
        c.name(Mode.MUSEUM, 31 * minute); assertFalse(c.mayAsk(32 * minute))
    }

    @Test fun oneQuestionForAll() {
        assertEquals(null to "", Mode.sorted("ТОВ"))
        assertEquals(Mode.SHOP to "Наушники\n-", Mode.sorted("ТОВАР\nНаушники\n-"))
        assertEquals(Mode.WALK to "Храм", Mode.sorted("\nместо.\nХрам"))
        // It has forgotten to say what kind.
        assertEquals(Mode.TALK, Mode.sorted("Это чашка\n-\n-").first)
        val order = Mode.auto(Land.HOME, Mode.MUSEUM, "- Замок")
        assertTrue("в музее" in order && "- Замок" in order); assertFalse("Судя по" in Mode.auto(Land.HOME, null, ""))
    }
}
