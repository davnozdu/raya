package com.davnozdu.openvision

import com.davnozdu.openvision.speech.Loud
import com.davnozdu.openvision.text.Talk
import com.davnozdu.openvision.text.VoiceCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A talk with somebody who speaks another language. */
class TalkTest {
    @Test fun `the translator is switched on for a language`() {
        for (said in listOf("Включи переводчик с чешского", "Включи чешский переводчик.", "Рая, переводи с чешского!", "Переводи разговор с чешского языка на русский", "Включи перевод на чешский"))
            assertEquals(said, VoiceCommand.TRANSLATOR_ON, VoiceCommand.of(said))
        for (said in listOf("Переведи на чешский: добрый день", "Как по-чешски спасибо?", "Переводи деньги маме", "Включи чешское радио")) assertNull(said, VoiceCommand.of(said))
        assertEquals("cs", Talk.named("Переводи с чешского"))
        assertEquals("uk", Talk.named("Включи украинский переводчик"))
        assertNull(Talk.named("Включи переводчик"))
    }

    @Test fun `the language of a phrase is seen by its words`() {
        assertEquals("ru", Talk.language("Добрый день, когда вы придёте?", "cs"))
        assertEquals("uk", Talk.language("Дякую, до зустрічі", "cs"))
        assertEquals("cs", Talk.language("Dobrý den, přijdu zítra.", "cs"))
        assertEquals("en", Talk.language("Hello, I will be there in ten minutes.", "cs"))
        // A number or a name says nothing: the other one goes on in his language.
        assertEquals("cs", Talk.language("Novák.", "cs"))
        assertEquals("чешский", Talk.into("cs"))
        assertEquals("украинский", Talk.into("uk"))
    }

    /** How often a phrase was over; [parts]: loudness and for how many pieces of 80 ms. */
    private fun phrases(vararg parts: Pair<Int, Int>): Int {
        val loud = Loud()
        return parts.sumOf { (level, times) -> (1..times).count { loud.accept(level, 80) } }
    }

    @Test fun `the end of a phrase is noticed without words`() {
        assertEquals(1, phrases(60 to 20, 2_000 to 20, 60 to 30))
        // A breath in the middle does not cut it, and a knock is no phrase.
        assertEquals(1, phrases(60 to 20, 2_000 to 10, 60 to 6, 2_000 to 10, 60 to 30))
        assertEquals(0, phrases(60 to 20, 5_000 to 2, 60 to 30))
        assertEquals(2, phrases(60 to 20, 2_000 to 10, 60 to 20, 2_000 to 10, 60 to 20))
        // In a noisy street the noise is the silence.
        assertEquals(1, phrases(700 to 40, 6_000 to 20, 700 to 30))
        // It has begun at once, and it is long.
        assertEquals(1, phrases(60 to 3, 2_000 to 250, 60 to 30))
        val loud = Loud()
        repeat(10) { loud.accept(60, 80) }
        assertFalse(loud.speaking)
        repeat(5) { loud.accept(2_000, 80) }
        assertTrue(loud.speaking)
    }
}
