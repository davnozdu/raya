package com.davnozdu.openvision

import com.davnozdu.openvision.text.Glance
import com.davnozdu.openvision.text.PageNode
import com.davnozdu.openvision.text.PageText
import com.davnozdu.openvision.text.PanelWords
import com.davnozdu.openvision.text.OnScreen
import com.davnozdu.openvision.tools.WebPage
import com.davnozdu.openvision.ui.Dock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageTest {
    private fun of(role: String, vararg children: PageNode) = PageNode(role, "", children.toList())
    private fun say(role: String, text: String) = PageNode(role, text)
    private val long = List(12) { "Абзац номер $it рассказывает о том, как в старом доме на набережной снова зажгли окна." }
    private fun story(text: List<String>) = text.map { of("paragraph", say("staticText", it)) }.toTypedArray()

    @Test fun theWholeArticleIsTakenWithoutTheMenuAroundIt() {
        val page = of("web", of("banner", say("link", "Войти")), of("navigation", say("link", "Главная"), say("link", "Погода")),
            of("main", of("article", say("heading", "Окна"), *story(long)), of("article", say("staticText", "Комментарий читателя"))),
            of("complementary", say("link", "Читайте также")), of("contentInfo", say("staticText", "Все права защищены")))
        assertEquals((listOf("Окна") + long).joinToString("\n"), PageText.of(page))
    }

    @Test fun aLinkInTheMiddleDoesNotTearTheSentence() {
        val page = of("web", of("paragraph", say("staticText", "Музей"), say("link", "Кампа"), say("staticText", ", как всегда, открыт до"), say("strong", "шести"), say("staticText", ".")))
        assertEquals("Музей Кампа, как всегда, открыт до шести.", PageText.of(page))
    }

    @Test fun aPieceInTheMiddleOfASentenceDoesNotTearIt() {
        val page = of("web", of("paragraph", say("strong", "Ка́рлов мост"), say("staticText", "(от"), say("link", "чеш."), of("genericContainer", say("staticText", "Karlův most")), say("staticText", ") — средневековый мост в Праге")),
            of("listItem", say("listMarker", "•"), of("genericContainer", of("genericContainer", say("staticText", "Страна: США")))))
        assertEquals("Ка́рлов мост (от чеш. Karlův most) — средневековый мост в Праге\n• Страна: США", PageText.of(page))
        // A box beside the words has lines of its own.
        val box = of("web", of("genericContainer", say("staticText", "Погода"), of("genericContainer", of("paragraph", say("staticText", "Дождь")), of("paragraph", say("staticText", "Ветер")))))
        assertEquals("Погода\nДождь\nВетер", PageText.of(box))
    }

    @Test fun theTitleStandsFirstAndPicturesAreNotRead() {
        val page = of("web", of("article", say("staticText", "19:34, 18 декабря 2026"), say("image", "Белый щенок на лужайке."), say("heading", "Окна"), *story(long), say("heading", "Ещё")))
        assertEquals((listOf("Окна", "19:34, 18 декабря 2026") + long + "Ещё").joinToString("\n"), PageText.of(page))
    }

    @Test fun aGlanceShowsTheTitleAndWhereTheTextBegins() {
        val seen = Glance.of((listOf("Окна", "19:34, 18 декабря 2026", "Время чтения", "3 мин") + long).joinToString("\n"))
        assertEquals("Окна", seen.title)
        assertEquals(long.take(4), seen.start)
        assertEquals("19:34, 18 декабря 2026", seen.rest.first())
        assertTrue(seen.more)
        // Of a talk nothing is left out, and it has no title.
        val talk = Glance.of("Иван\nПривет\n\nБуду в пять")
        assertEquals("", talk.title)
        assertEquals(listOf("Иван", "Привет", "Буду в пять"), talk.start)
        assertFalse(talk.more)
        assertTrue(Glance.of("а".repeat(5_000)).more)
        assertEquals(emptyList<String>(), Glance.of(" \n ").start)
    }

    @Test fun theLinksOfAPageTellWhereItIs() {
        val inside = listOf("https://ru.example.org/wiki/most#cite_1", "https://ru.example.org/wiki/most#cite_2", "https://ru.example.org/wiki/praha#dejiny", "https://ru.example.org/wiki/praha")
        assertEquals("https://ru.example.org/wiki/most", WebPage.own(inside, "ru.example.org"))
        assertEquals("https://www.example.org/a", WebPage.own(listOf("https://www.example.org/a#top"), "example.org"))
        // A list of news points once into each of them, and another site is not this page.
        assertNull(WebPage.own(listOf("https://example.org/a#comments", "https://example.org/b#comments"), "example.org"))
        assertNull(WebPage.own(listOf("https://other.org/a#top"), "example.org"))
        assertNull(WebPage.own(emptyList(), "example.org"))
    }

    @Test fun anArticleTakesThePlaceOfWhatIsSeenOnlyWhenItIsTheSame() {
        val seen = "Окна\n" + long[0]
        assertTrue(WebPage.same(seen, long.joinToString("\n")))
        assertFalse(WebPage.same(seen, "Совсем другая страница о погоде и о дорогах, в которой нет ничего из того, что видно."))
        assertTrue(WebPage.same("Окна", "Что угодно"))
    }

    @Test fun theButtonStaysAtTheEdgeWhereItWasPut() {
        val dock = Dock(right = true, height = 420)
        assertEquals(1000 - 60 to 840 - 30, dock.corner(60, 60, 1000, 2000))
        dock.drop(300, 1500, 1000, 2000)
        assertFalse(dock.right)
        assertEquals(0 to 1500 - 30, dock.corner(60, 60, 1000, 2000))
        // Never under the bars of Android, and at the same height when the phone is turned.
        dock.drop(900, 1999, 1000, 2000)
        assertEquals(920, dock.height)
        assertEquals(1980 to 910, dock.corner(20, 20, 2000, 1000))
    }

    @Test fun aPushOverTheEdgePutsTheButtonAwayAndAPullBringsItBack() {
        val right = Dock(true, 500); val left = Dock(false, 500)
        assertTrue(right.away(40f, 10f, 30)); assertTrue(left.away(-40f, 10f, 30))
        // Along the edge or into the screen it is only moved.
        assertFalse(right.away(40f, 90f, 30)); assertFalse(right.away(-40f, 0f, 30)); assertFalse(right.away(20f, 0f, 30))
        assertTrue(right.back(-40f, 30)); assertFalse(right.back(40f, 30)); assertTrue(left.back(40f, 30))
    }

    @Test fun ofAnAppThatSaysNothingAboutItsPiecesEveryLineCounts() {
        assertEquals("Иван\nПривет\nБуду в пять", PageText.of(of("", say("", "Иван"), of("", say("", "Привет"), say("", "Буду в пять")), say("", "Привет"))))
        // A short notice in an «article» does not push out the rest of the page.
        assertTrue("Цена" in PageText.of(of("web", of("article", say("staticText", "Новость")), of("paragraph", say("staticText", "Цена 200")))))
    }

    @Test fun aPageOfTheInternetIsReadLikeInTheReaderView() {
        val html = "<html><head><title>Окна</title></head><body><nav><a href='/'>Главная</a></nav><div class='sidebar'><a href='/x'>Читайте также</a></div>" +
            "<article><h1>Окна</h1>" + long.joinToString("") { "<p>$it Рядом стоял <a href='/m'>музей</a>, и в нём было тихо.</p>" } + "</article><footer>Все права защищены</footer><script>alert(1)</script></body></html>"
        val text = WebPage.text(html, "https://example.org/okna")
        for (p in long) assertTrue(p, "$p Рядом стоял музей, и в нём было тихо." in text)
        assertTrue(text.startsWith("Окна"))
        for (other in listOf("Главная", "Читайте также", "alert", "Все права")) assertFalse(other, other in text)
    }

    @Test fun aLinkIsOpenedOnlyWhenItIsWhatWasSent() {
        assertEquals("https://example.org/a?b=1", WebPage.link("Окна https://example.org/a?b=1"))
        assertNull(WebPage.link("Без ссылки"))
        assertNull(WebPage.link("https://a.cz/1 и https://b.cz/2"))
        assertNull(WebPage.link("https://user:secret@example.org/a"))
        assertNull(WebPage.link(long.joinToString(" ") + " https://example.org/a"))
    }

    @Test fun theBarOfTheBrowserTellsWhereThePageIs() {
        assertEquals("https://example.org/okna", WebPage.address("example.org/okna"))
        assertEquals("https://example.org/okna", WebPage.address("https://example.org/okna"))
        assertNull(WebPage.address("example.org"))
        assertNull(WebPage.address("Поиск или адрес"))
    }

    @Test fun calledFromTheKeyboardSheKnowsWhenTheScreenIsMeant() {
        for (t in listOf("О чём эта статья?", "Рая, о чём тут пишут?", "Что он ответил?", "Перескажи коротко", "В чём суть этого текста", "Что на экране?", "Прочитай экран",
            "Переведи это сообщение", "Что здесь написано?", "Объясни этот договор", "Проверь письмо", "Ответь на это сообщение, что приду")) assertTrue(t, OnScreen.asked(t))
        for (t in listOf("Какая завтра погода?", "Кто такой Карел Чапек?", "Сколько будет семь на восемь", "Напомни через час позвонить маме", "Как по-чешски спасибо?", "Что такое ипотека?",
            "Найди рецепт гуляша", "Напиши, что я опоздаю")) assertFalse(t, OnScreen.asked(t))
    }

    @Test fun aPageOfStrangersGetsNoToolThatReachesFurther() {
        for (t in listOf("call", "find_contact", "read_sms", "read_notifications", "read_calendar", "recent_calls", "open_app", "phone_command", "take_photo", "where_am_i", "read_screen")) assertFalse(t, OnScreen.safe(t))
        for (t in listOf("web_search", "calculate", "add_note", "insert_text")) assertTrue(t, OnScreen.safe(t))
    }

    @Test fun theSourcesOfAnAnswerDoNotGoIntoAMessage() {
        assertEquals("Завтра дождь.", PanelWords.useful("Завтра дождь.\n(chmi.cz)\nВ Google: (погода Прага)"))
        assertEquals("Завтра дождь.", PanelWords.useful("Завтра дождь.\nВ Google: (погода Прага)"))
        assertEquals("Приду (наверное)", PanelWords.useful("Приду (наверное)"))
        assertEquals("Адрес:\nЯна Палаха 3", PanelWords.useful("Адрес:\nЯна Палаха 3"))
    }
}
