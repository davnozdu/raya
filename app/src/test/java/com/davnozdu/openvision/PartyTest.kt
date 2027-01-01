package com.davnozdu.openvision

import com.davnozdu.openvision.text.HostPhrase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PartyTest {
    @Test fun whatIsSaidToTheHostIsFound() {
        for ((said, order) in mapOf(
            "Тамада, объяви тост" to "объяви тост", "Томада начинай вечер." to "начинай вечер", "Рая, тамада, включи музыку!" to "включи музыку",
            "Скажи Тамаде, пусть объявит тост" to "объявит тост", "попроси Тамаду включить музыку" to "включить музыку",
            "Передай Тамаде: помолчи" to "помолчи", "скажи тамаде чтобы он начал вечер" to "начал вечер", "Спроси у Тамады, кто следующий?" to "кто следующий?",
        )) assertEquals(said, order, HostPhrase.of(said))
    }

    @Test fun talkAboutTheHostIsNotForHim() {
        for (said in listOf("Открой Тамаду", "Кто такой тамада?", "Тамада — это кто?", "Наш тамада вчера пел", "Тамада", "Скажи маме, что приду", "Тамадам дарят цветы", ""))
            assertNull(said, HostPhrase.of(said))
    }
}
