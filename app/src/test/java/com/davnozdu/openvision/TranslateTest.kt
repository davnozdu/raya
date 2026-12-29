package com.davnozdu.openvision

import com.davnozdu.openvision.translate.Figures
import com.davnozdu.openvision.translate.Glossary
import com.davnozdu.openvision.translate.Lang
import com.davnozdu.openvision.translate.Manner
import com.davnozdu.openvision.translate.Phrases
import com.davnozdu.openvision.translate.Pieces
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslateTest {
    @Test fun `tells the language by letters and by everyday words`() {
        mapOf(
            "Привет! Как дела?" to Lang.RU, "ок, буду в 15" to Lang.RU,
            "Dnes zavřeno z technických důvodů" to Lang.CS, "Ahoj, jak se máš?" to Lang.CS,
            // Many write Czech on a phone without its marks.
            "Dobry den, posilam vam fakturu za najem" to Lang.CS, "uz jsem doma" to Lang.CS,
            "Let me know when you are around" to Lang.EN, "Please wait here" to Lang.EN,
            "Bitte ziehen Sie eine Nummer" to Lang.DE, "Kann Spuren von Nüssen enthalten" to Lang.DE,
            "Buiten bereik van kinderen bewaren" to Lang.NL, "Ik kom niet, het is te laat" to Lang.NL,
        ).forEach { (text, lang) -> assertEquals(text, lang, Lang.guess(text)) }
    }

    @Test fun `does not guess where it cannot know`() {
        for (text in listOf("", "15:30", "😅", "OK", "Dziękuję, żółty kot", "Я їду додому і скоро буду")) assertNull(text, Lang.guess(text))
    }

    @Test fun `a text in Russian goes into the language of the country, any other into Russian`() {
        assertEquals(Lang.CS, Lang.across(Lang.RU, "CZ"))
        assertEquals(Lang.DE, Lang.across(Lang.RU, "AT"))
        assertEquals(Lang.EN, Lang.across(Lang.RU, "ES"))
        assertEquals(Lang.RU, Lang.across(Lang.CS, "CZ"))
    }

    @Test fun `puts a text together again exactly as it was`() {
        val long = List(12) { "Это предложение номер $it, и в нём достаточно слов, чтобы занять место." }.joinToString(" ")
        for (text in listOf("Одна строка", "  С отступом \n\n- второе\n\n", long, "я".repeat(2000), "слово ".repeat(400), "", "\n"))
            assertEquals(text, Pieces.of(text).joinToString("") { it.text + it.after })
    }

    @Test fun `keeps short texts whole and cuts long ones between sentences`() {
        assertEquals(1, Pieces.of("Привет! Как дела? Я скоро буду.").size)
        val long = List(12) { "Это предложение номер $it, и в нём достаточно слов, чтобы занять место." }.joinToString(" ")
        val pieces = Pieces.of(long)
        assertTrue(pieces.size > 1)
        assertTrue(pieces.all { it.text.length <= Pieces.MOST && it.text.endsWith(".") })
        assertTrue(Pieces.of("слово ".repeat(400)).all { it.text.length <= Pieces.LONGEST })
    }

    @Test fun `what was cut already stays while the text goes on being written`() {
        val long = List(12) { "Это предложение номер $it, и в нём достаточно слов, чтобы занять место." }.joinToString(" ")
        val before = Pieces.of(long).dropLast(1).map { it.text }
        assertEquals(before, Pieces.of("$long И ещё одно.").map { it.text }.take(before.size))
    }

    @Test fun `has nothing to translate in numbers, faces and links`() {
        for (text in listOf("482 913", "😅", "https://example.com/a?b=1", "—")) assertFalse(text, Pieces.wordy(text))
        for (text in listOf("PIN: 482913", "да", "https://example.com посмотри")) assertTrue(text, Pieces.wordy(text))
    }

    @Test fun `notices a number that was lost or changed`() {
        assertTrue(Figures.differ("Byt za 18 500 Kč", "Квартира за 15 800 крон"))
        assertTrue(Figures.differ("Sejdeme se v 9:15", "Встретимся в 9 часов"))
        assertTrue(Figures.differ("Cena 189 Kč", "Цена 189 ккал"))
        assertTrue(Figures.differ("Это стоит 20 €", "Stojí to 20 korun"))
    }

    @Test fun `lets the same number be written in another way`() {
        assertFalse(Figures.differ("Byt za 18 500 Kč", "Квартира за 18\u00A0500 крон"))
        assertFalse(Figures.differ("It costs 1,500 dollars", "Это стоит 1500 долларов"))
        assertFalse(Figures.differ("Přijďte 3.5. ve 14:30", "Приходите 3 мая в 14:30"))
        assertFalse(Figures.differ("The meeting is at 3 pm", "Встреча в 15:00"))
        assertFalse(Figures.differ("Cena 189 Kč", "Цена 189 крон"))
        assertFalse(Figures.differ("Přijdu za dvacet minut", "Приду через 20 минут"))
    }

    @Test fun `hears whether it is «вы» or «ты»`() {
        for (text in listOf("Вы придёте завтра?", "Можете перезвонить?", "Пришлите мне счёт, пожалуйста", "Спасибо вам", "Где ваша квартира?", "Подскажите адрес", "Что вы посоветуете?"))
            assertEquals(text, Manner.POLITE, Manner.of(text))
        for (text in listOf("Ты где?", "Можешь перезвонить?", "Пришли мне счёт", "Спасибо тебе", "Где твоя квартира?", "Скинь номер", "Когда придёшь?"))
            assertEquals(text, Manner.FAMILIAR, Manner.of(text))
        for (text in listOf("Я буду через 15 минут", "Гости уже пришли", "Лишь бы не дождь", "Номер есть в интернете", "Билет на планете", "Вы где? Ты где?", "Мы в кабинете", "Выход слева", "Цена есть на сайте", "Он был в защите", "Машина в кредите"))
            assertNull(text, Manner.of(text))
        assertEquals(Manner.FAMILIAR, Manner.of("Посмотри номер на сайте"))
    }

    @Test fun `tells the model of it only where it errs`() {
        assertTrue("into Czech, addressing the reader formally (vykání). Note" in Lang.ask("Вы где?", Lang.RU, Lang.CS, Manner.POLITE))
        assertTrue("into German, addressing the reader informally (du). Note" in Lang.ask("Ты где?", Lang.RU, Lang.DE, Manner.FAMILIAR))
        assertTrue("into English. Note" in Lang.ask("Вы где?", Lang.RU, Lang.EN, Manner.POLITE))
    }

    @Test fun everydayWordsAreExplainedToTheModel() {
        assertEquals("Refer to the translation below:\nперевёл → poslal jsem\n\n", Glossary.hint("Перевёл тебе 1500 крон.", Lang.CS))
        assertEquals("Refer to the translation below:\nкв. → apt.\n\n", Glossary.hint("Нова 15, кв. 7", Lang.EN))
        assertTrue("byt\n\nTranslate the following Russian text into Czech. Note" in Lang.ask("Нова 15, кв. 7", Lang.RU, Lang.CS))
        for (said in listOf("Перевёл книгу на чешский.", "Хочу скинуть вес.", "Мастер спорта живёт рядом.", "Удобно сидеть?", "Кинь мяч!", "Человек пришёл.")) assertEquals(said, "", Glossary.hint(said, Lang.CS))
        // Where there is nothing to say in this language.
        assertEquals("", Glossary.hint("Перевёл 1500 крон", Lang.NL))
        assertEquals("", Glossary.hint("Буду через полчаса", Lang.CS))
    }

    private val phrases = Phrases(File("src/main/assets/phrases.tsv").readLines())

    @Test fun `knows the frequent signs without a model`() {
        assertEquals("Аварийный выход", phrases.find("NOUZOVÝ VÝCHOD!", Lang.CS))
        assertEquals("Аварийный выход", phrases.find("unikovy vychod", Lang.CS))
        assertEquals("Выход", phrases.find("Ausgang", Lang.DE))
        assertNull(phrases.find("Ausgang", Lang.CS))
        assertNull(phrases.find("Nouzový východ je vlevo", Lang.CS))
        assertNull(phrases.find("!", Lang.CS))
    }

    @Test fun `asks the model in the words it was tried with`() {
        assertEquals("Translate the following Czech text into Russian. Note that you should **only output the translated result without any " +
            "additional explanation**:\n\nPolévka dne", Lang.ask("Polévka dne", Lang.CS, Lang.RU))
    }
}
