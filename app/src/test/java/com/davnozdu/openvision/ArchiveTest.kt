package com.davnozdu.openvision

import com.davnozdu.openvision.text.ArchiveQuery
import com.davnozdu.openvision.text.AskPrompt
import com.davnozdu.openvision.text.Tongue
import org.junit.Assert.*
import org.junit.Test

class ArchiveTest {
    private fun words(text: String) = ArchiveQuery.of(text).words
    private fun numbers(text: String) = ArchiveQuery.of(text).numbers

    @Test fun aWordIsFoundInAnyOfItsCases() {
        for (word in listOf("квартира", "квартиру", "квартиры", "Квартире", "квартирами", "квартир")) assertEquals(word, "квартир", ArchiveQuery.stem(word))
        for (word in listOf("счёт", "Счет", "счета", "счетов", "счётом")) assertEquals(word, "счет", ArchiveQuery.stem(word))
        for (word in listOf("оплатить", "оплатил", "оплата", "оплату")) assertEquals(word, "оплат", ArchiveQuery.stem(word))
        for (word in listOf("smlouva", "smlouvu", "Smlouvy")) assertEquals(word, "smlouv", ArchiveQuery.stem(word))
    }

    @Test fun shortWordsAreLeftAlone() {
        assertEquals("рая", ArchiveQuery.stem("Рая"))
        assertEquals("дом", ArchiveQuery.stem("дом"))
        assertEquals("билет", ArchiveQuery.stem("билет"))
        assertEquals("\"счет*\" \"квартир*\"", words("счёт за квартиру"))
        assertEquals("\"на*\"", words("на"))
    }

    @Test fun numbersAreFoundHoweverTheyAreSpaced() {
        for (phone in listOf("777123456", "777 123 456", "+420 777 123 456", "+420777123456", "(777) 123-456")) assertEquals(phone, listOf("777123456"), numbers(phone))
        assertEquals(listOf("12000"), numbers("12 000"))
        assertEquals(listOf("12000"), numbers("12000"))
        assertEquals(emptyList<String>(), numbers("2026"))
        assertEquals("\"2026*\"", words("2026"))
        assertEquals("\"иван*\"", words("Иван 777 123 456"))
        assertEquals(listOf("777123456"), numbers("Иван 777 123 456"))
    }

    @Test fun nothingOfTheQueryReachesTheSyntaxOfTheIndex() {
        assertEquals("\"цен*\" \"near*\"", words("цена\" NEAR* ("))
        assertEquals("", words("\"*()"))
    }

    @Test fun theLanguageIsThatOfMostLetters() {
        assertEquals("ru", Tongue.of("Письмо пришло от Dopravní podnik, ответить нужно до пятницы."))
        assertEquals("cs", Tongue.of("Dobrý den, zítra přijdu."))
        assertEquals("en", Tongue.of("See you tomorrow."))
        assertEquals("cs", Tongue.of("Ano, v pondeli.", before = "Přijdete zítra?"))
        assertNull(Tongue.of("12:30"))
    }

    @Test fun aReplySaysWhatItsOwnerWants() {
        assertTrue(AskPrompt.reply("  приду в пять ").endsWith("Что в нём сказать: приду в пять"))
        assertEquals(AskPrompt.reply(""), AskPrompt.reply(" \n"))
        assertFalse("Что в нём сказать" in AskPrompt.reply(""))
    }

    @Test fun aLongTalkIsCutToWhatTheServerTakes() {
        val sealed = { s: String -> s.toByteArray().size * 4 / 3 + 40 }
        val long = "Я — привет\n".repeat(20_000)
        val cut = ArchiveSync.shorten(long, 100_000, sealed)
        assertTrue(long.startsWith(cut))
        assertTrue(sealed(cut) in 80_000..100_000)
        assertEquals("коротко", ArchiveSync.shorten("коротко", 100_000, sealed))
    }

    @Test fun aDeletedTalkDoesNotComeBack() {
        val now = System.currentTimeMillis()
        assertFalse(Forgotten.has(now + 5))
        Forgotten.add(now + 5)
        assertTrue(Forgotten.has(now + 5))
        assertFalse(Forgotten.has(now + 6))
        Forgotten.all(now + 10)
        assertTrue(Forgotten.has(now + 6))
        assertFalse(Forgotten.has(now + 11))
    }
}
