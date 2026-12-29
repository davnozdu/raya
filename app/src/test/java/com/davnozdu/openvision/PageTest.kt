package com.davnozdu.openvision

import com.davnozdu.openvision.text.PageNode
import com.davnozdu.openvision.text.PageText
import com.davnozdu.openvision.tools.WebPage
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
}
