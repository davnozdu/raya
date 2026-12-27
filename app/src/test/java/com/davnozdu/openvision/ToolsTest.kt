package com.davnozdu.openvision

import com.davnozdu.openvision.text.Whom
import com.davnozdu.openvision.tools.Device
import com.davnozdu.openvision.tools.Phone
import com.davnozdu.openvision.tools.Reminders
import com.davnozdu.openvision.tools.Tools
import com.davnozdu.openvision.tools.WebSearch
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ToolsTest {
    private val now = LocalDateTime.of(2026, 12, 25, 18, 0)
    private fun moment(json: String) = Reminders.moment(JSONObject(json), now)

    @Test fun googlesAnswerAndItsSources() {
        val all = com.davnozdu.openvision.tools.GoogleSearch.Gathered()
        assertEquals("Завтра ", all.accept(JSONObject("""{"candidates":[{"content":{"parts":[{"text":"Завтра "}],"role":"model"}}]}""")))
        all.accept(JSONObject("""{"candidates":[{"content":{"parts":[{"text":"дождь."}]},"groundingMetadata":{"webSearchQueries":["погода Прага"],"groundingChunks":[{"web":{"uri":"https://a.b/c","title":"chmi.cz"}}]}}]}"""))
        val found = all.found()
        assertEquals("Завтра дождь.", found.text)
        assertEquals("\n([chmi.cz](https://a.b/c))\nВ Google: ([погода Прага](https://www.google.com/search?q=%D0%BF%D0%BE%D0%B3%D0%BE%D0%B4%D0%B0+%D0%9F%D1%80%D0%B0%D0%B3%D0%B0))", found.cited())
        val body = com.davnozdu.openvision.tools.GoogleSearch.body("коротко", listOf(true to "Привет", false to "Да?"), "Погода?")
        assertEquals("model", body.getJSONArray("contents").getJSONObject(1).getString("role"))
        assertEquals(3, body.getJSONArray("contents").length())
        for (q in listOf("Какая погода завтра?", "Курс евро", "Найди в интернете отзывы", "Последние новости", "Сколько стоит биткоин?")) assertTrue(q, com.davnozdu.openvision.text.Facts.web(q))
        for (q in listOf("Почему небо голубое?", "Расскажи анекдот", "Найди заметку про отпуск")) assertTrue(q, !com.davnozdu.openvision.text.Facts.web(q))
    }

    @Test fun reminderTimes() {
        assertEquals(now.plusMinutes(10), moment("""{"in_minutes":10}"""))
        assertEquals(now.plusSeconds(30), moment("""{"in_minutes":0.5}"""))
        assertEquals(LocalDateTime.of(2026, 12, 26, 9, 0), moment("""{"at":"2026-12-26T09:00"}"""))
        assertEquals(LocalDateTime.of(2026, 12, 26, 9, 0), moment("""{"at":"2026-12-26T09:00:00Z"}"""))
    }

    @Test fun senselessTimesAreRefused() {
        for (args in listOf("{}", """{"in_minutes":-5}""", """{"at":"2026-12-25T17:00:00"}""", """{"at":"завтра"}""")) assertNull(args, moment(args))
    }

    @Test fun searchReplies() {
        assertEquals("Да.\n\nА\nб", WebSearch.found(JSONObject("""{"answer":"Да.","results":[{"title":"А","content":"б"}]}""")))
        assertEquals("А\nб\nв", WebSearch.found(JSONObject("""{"results":[{"title":"А","highlights":["б","в"]}]}""")))
        assertEquals("Ничего не найдено", WebSearch.found(JSONObject("""{"answer":null,"results":[]}""")))
        assertEquals("Столица", WebSearch.reference(JSONObject("""{"Answer":{"id":"x"},"AbstractText":"Столица"}""")))
        assertNull(WebSearch.reference(JSONObject("""{"Answer":"","RelatedTopics":[]}""")))
    }

    @Test fun callsOnlyAfterConsent() {
        assertEquals(4, JSONArray(Phone.LIST).length())
        assertEquals(6, JSONArray(Device.LIST).length())
        for (t in listOf("Да", "Да, звони.", "Ага, давай")) assertEquals(t, true, Whom.agrees(t))
        for (t in listOf("Нет", "Не звони", "Да нет, не надо", "А какая завтра погода?", "Да, но другому")) assertEquals(t, false, Whom.agrees(t))
        assertEquals("+420123456789", Phone.number("+420 123-456-789"))
        assertNull(Phone.number("*21*123456789#"))
    }

    @Test fun namedOutright() {
        assertEquals(true, Whom.asksToCall("Позвони маме"))
        assertEquals(false, Whom.asksToCall("Прочитай новые сообщения"))
        assertEquals(false, Whom.asksToCall("Не звони маме"))
        val mum = Whom.words("Позвони маме")
        assertEquals(true, Whom.names("Мама", mum))
        assertEquals(false, Whom.names("Мама Чехия", mum))
        assertEquals(false, Whom.names("Мария", mum))
        assertEquals(true, Whom.names("Мама Чехия", Whom.words("позвони мама Чехия")))
        assertEquals(true, Whom.names("Аня", Whom.words("набери Аню")))
        assertEquals(false, Whom.names("Александр", Whom.words("позвони Алексею")))
    }

    private val mumCzech = Whom.Entry("Мама Чехия", "+420123456789", "Мобильный")
    private val mumRussia = Whom.Entry("Мама Россия", "+79001234567", "Мобильный")
    private val mum = Whom.Entry("Мама", "+79001234567", "Мобильный")
    private fun called(phrase: String, vararg all: Whom.Entry, recent: List<String> = emptyList()) = Whom.pick(phrase, all.toList()) { recent }.map { it.number }

    @Test fun theContactIsFoundWithoutTheAi() {
        for (t in listOf("Позвони мама Чехии", "Позвони маме в Чехию.", "Рая, набери маму Чехия", "Позвони, пожалуйста, моей маме на чешский номер"))
            assertEquals(t, listOf(mumCzech.number), called(t, mum, mumCzech, mumRussia))
        assertEquals(listOf(mum.number), called("Позвони маме", mum, mumCzech))
        // One number written twice, one person with a number in each country.
        assertEquals(listOf("+420123456789"), called("Позвони мама Чехии", mumCzech.copy(number = "123456789"), mumCzech))
        val abroad = mum.copy(number = "+420123456789")
        assertEquals(listOf(abroad.number), called("Позвони мама Чехии", mum, abroad))
        assertEquals(listOf(mumCzech.number), called("Позвони мама Чехии", mumCzech.copy(name = "Мама CZ"), mum))
        assertEquals(listOf("+420600000001"), called("Позвони Саше", Whom.Entry("Саша Иванов", "+420600000001")))
        // Not simple, or nobody.
        for (t in listOf("Позвони маме, если будет дождь", "Позвони папе", "Не звони маме", "Позвони", "Позвони 112")) assertEquals(t, emptyList<String>(), called(t, mum, mumCzech))
    }

    /** As it was really heard on 26 December 2026. */
    @Test fun aMisheardWordStillFindsThePerson() {
        val all = arrayOf(mumCzech, Whom.Entry("Мама Нидерланды", "+31201234567", "Домашний"), Whom.Entry("Мама Нидерланды", "+31612345678", "Мобильный"), Whom.Entry("Мама Саши", "89271234567"))
        for (t in listOf("Позвони, мама пехе.", "позвони, мама Чехи.", "Позвони мама Чехии")) assertEquals(t, listOf(mumCzech.number), called(t, *all))
        assertEquals(listOf("+31612345678"), called("Позвони маме в Голландию", *all))
        assertEquals(listOf("89271234567"), called("Позвони маме Саши", *all))
        assertEquals(3, called("Позвони маме", *all).size)
        for (t in listOf("Позвони маме завтра", "Позвони маме вечером", "Позвони маме тихо", "Позвони маме если дождь", "Позвони папе пехе", "Позвони пехе")) assertEquals(t, emptyList<String>(), called(t, *all))
    }

    @Test fun oneOfSeveralNumbers() {
        val work = mum.copy(number = "+420600000002", type = "Рабочий")
        val other = mum.copy(number = "+420600000003", type = "Другой")
        assertEquals(listOf(work.number), called("Позвони маме на рабочий", mum, work))
        assertEquals(listOf(mum.number), called("Позвони маме", work, mum))
        assertEquals(listOf(other.number), called("Позвони маме", mum, work, other, recent = listOf("+420999999999", "600000003", mum.number)))
        assertEquals(listOf(work.number), called("Позвони маме", mum, work.copy(main = true), recent = listOf(mum.number)))
    }

    @Test fun oneOfSeveralPeople() {
        val two = listOf(mumCzech, mumRussia)
        assertEquals(two, Whom.pick("Позвони маме", two))
        assertEquals(mumCzech, Whom.choose("Чехия", two))
        assertEquals(mumRussia, Whom.choose("Маме в Россию", two))
        assertEquals(mumRussia, Whom.choose("Второй", two))
        for (t in listOf("Маме", "Нет", "Какая погода", "Да")) assertNull(t, Whom.choose(t, two))
    }

    @Test fun consentIsForTheOneAskedAbout() {
        for (t in listOf("Да", "Да, звони", "Да, маме")) assertEquals(t, true, Whom.agrees(t, mumCzech))
        for (t in listOf("Позвони папе", "Да, а какая погода", "Нет")) assertEquals(t, false, Whom.agrees(t, mumCzech))
        for (t in listOf("Нет", "Не надо", "Не звони")) assertEquals(t, true, Whom.declines(t))
        for (t in listOf("Да", "Нет, другому", "Нет, позвони папе", "Погода")) assertEquals(t, false, Whom.declines(t))
    }

    @Test fun codesStayOnThePhone() {
        assertEquals("Ваш код: [скрыто]. Никому не сообщайте", Phone.withoutCodes("Ваш код: 482913. Никому не сообщайте"))
        assertEquals(false, "482913" in Phone.withoutCodes("G-482913 is your Google verification code"))
        assertEquals("Буду в 18:30, дом 12", Phone.withoutCodes("Буду в 18:30, дом 12"))
    }

    @Test fun toolListIsValid() {
        val names = (0 until Tools.LIST.length()).map { Tools.LIST.getJSONObject(it).getJSONObject("function").getString("name") }
        assertEquals(10, names.distinct().size)
        assertTrue("calculate" in names && "web_search" in names)
    }

    @Test fun notesSurviveTheFile() {
        val all = listOf(Note(2, "Встреча", "Итог", "раз\nдва"), Note(1, "Код", "12"))
        assertEquals(all, Notes.parse(Notes.format(all)))
    }
}
