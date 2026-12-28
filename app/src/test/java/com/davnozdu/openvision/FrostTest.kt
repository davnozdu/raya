package com.davnozdu.openvision

import com.davnozdu.openvision.text.Frost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrostTest {
    @Test fun heavyQuestionsAreNotLeftToTheAi() {
        for (said in listOf("а когда папа вернётся", "где моя мама", "папа живой", "папа на войне", "дедушка умер"))
            assertTrue(said, Frost.fixed(said)!!.contains("не стану придумывать"))
    }

    @Test fun heIsNobodyOfTheFamily() {
        for (said in listOf("это ты папа", "ты мой папа", "папа, привет", "папа как дела", "пап, я скучаю", "а ты мама"))
            assertTrue(said, Frost.fixed(said)!!.startsWith("Нет, я Дед Мороз"))
    }

    @Test fun ordinaryTalkGoesToTheAi() {
        for (said in listOf("мы с папой наряжали ёлку", "мама испекла пирог", "расскажи сказку про лису", "у меня живёт кот", "папа живёт с нами", "я хочу машинку"))
            assertNull(said, Frost.fixed(said))
    }

    @Test fun theChildIsNamedOnlyWhenTheNameIsGiven() {
        assertEquals("Здравствуй, Маша! Это Дед Мороз. С Новым годом!", Frost.hello(Frost.Child(" Маша ")))
        assertEquals("Здравствуй! Это Дед Мороз. С Новым годом!", Frost.hello(Frost.Child()))
        assertFalse(Frost.prompt(Frost.Child()).contains("зовут"))
        assertTrue(Frost.prompt(Frost.Child("Маша", 5)).contains("Возраст, лет: 5"))
    }

    @Test fun theFamilysOwnTaleIsKnownByItsTitle() {
        assertTrue(Frost.shared("про лисичку и волка", "Лисичка-сестричка и серый волк") > 0)
        assertEquals(0, Frost.shared("сказку про машинку", "Сказка о рыбаке и рыбке"))
        assertEquals(0, Frost.shared("", "Колобок"))
    }

    @Test fun theTaleIsAnOrderOfItsOwn() {
        assertEquals(Frost.TALE, Frost.TOOLS.getJSONObject(0).getJSONObject("function").getString("name"))
        assertNotNull(Frost.tale(Frost.Child(), "").takeIf { "о зимнем лесе" in it })
    }
}
