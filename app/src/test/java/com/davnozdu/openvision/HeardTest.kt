package com.davnozdu.openvision

import com.davnozdu.openvision.speech.UtteranceAssembler
import com.davnozdu.openvision.text.Hints
import com.davnozdu.openvision.text.OwnWords
import com.davnozdu.openvision.text.LocalCommand
import com.davnozdu.openvision.text.Misheard
import com.davnozdu.openvision.text.VoiceCommand
import com.davnozdu.openvision.text.WakePhrase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeardTest {
    private fun words(text: String) = text.split(' ').joinToString(",") { """{"text":"$it"}""" }
    private fun open(text: String) = """[{"type":"partial","open":[${words(text)}],"tail":[]}]"""
    private fun doubt(p: Double) = """[{"type":"eou","at":1,"p":$p}]"""
    private fun last(text: String) = """[{"type":"commit","words":[${words(text)}]},{"type":"partial","open":[],"tail":[]}]"""

    /** Somebody speaks for 400 ms at this level, and the words come with the end of it. */
    private fun said(text: String, level: Int = 1000) = UtteranceAssembler(LocalCommand::graceMs).also { a ->
        a.accept(null, 80, level / 20)
        repeat(4) { a.accept(null, 80, level) }
        a.accept(open(text), 80, level)
        repeat(5) { a.accept(null, 80, level / 20) }
    }

    @Test fun aWholeCommandIsNotHeldBack() {
        val a = said("Открой YouTube...")
        assertNull(a.accept(doubt(0.44), 80, 50))
        repeat(5) { assertNull(a.accept(null, 80, 60)); assertFalse(a.stuck) }
        a.accept(null, 80, 60)
        assertTrue(a.stuck)
        assertEquals("Открой YouTube.", a.close(last("Открой YouTube.")))
        assertEquals("", a.live)
        assertFalse(a.stuck)
    }

    @Test fun whoGoesOnIsNotCutShort() {
        for (level in listOf(1000, 30)) {
            val a = said("Сделай фото", level)
            a.accept(doubt(0.4), 80, level / 20)
            repeat(3) { a.accept(null, 80, level) }
            repeat(10) { a.accept(null, 80, level / 20) }
            assertFalse(a.stuck)
            a.accept(null, 80, level)
            a.accept(open("Сделай фото и скажи"), 80, level)
            repeat(14) { a.accept(null, 80, level / 20) }
            assertFalse(a.stuck)
        }
    }

    @Test fun peopleTalkingNearbyDoNotKeepTheQuestionOpen() {
        val a = said("Какая завтра погода")
        // Much quieter than the owner, and their words are heard all the time.
        repeat(9) { i -> a.accept(if (i % 3 == 0) open("Какая завтра погода и вот ещё $i") else null, 80, 200); assertFalse(a.stuck) }
        repeat(4) { a.accept(null, 80, 200) }
        assertTrue(a.stuck)
        assertEquals(18 * 80, a.tail)
    }

    @Test fun atAMeetingTheQuietOnesCountToo() {
        val a = said("Какая завтра погода")
        a.everyone = true
        repeat(20) { i -> a.accept(if (i % 6 == 0) open("Какая завтра погода и вот ещё $i") else null, 80, 200); assertFalse(a.stuck) }
        assertEquals(0, a.tail)
    }

    @Test fun theVoiceAfterAPauseKeepsThePhraseOpenBeforeItsWordsCome() {
        val a = said("Сколько метров")
        assertNull(a.accept("""[{"type":"eou","at":1,"p":0.9},{"type":"commit","words":[${words("Сколько метров")}]},{"type":"partial","open":[],"tail":[]}]""", 80, 50))
        repeat(4) { assertNull(a.accept(null, 80, 50)) }
        // The words of what is said now are here only a second later.
        repeat(12) { assertNull(a.accept(null, 80, 700)) }
        a.accept(open("длина этого моста"), 80, 700)
        assertEquals("Сколько метров длина этого моста", a.live)
        repeat(5) { assertNull(a.accept(null, 80, 50)) }
        assertNull(a.accept("""[{"type":"eou","at":1,"p":0.9},{"type":"commit","words":[${words("длина этого моста?")}]},{"type":"partial","open":[],"tail":[]}]""", 80, 50))
        repeat(5) { assertNull(a.accept(null, 80, 50)) }
        assertEquals("Сколько метров длина этого моста?", a.accept(null, 80, 50))
    }

    @Test fun aPlainCommandIsTakenAtOnce() {
        val a = said("Который час")
        assertEquals("Который час?", a.accept(last("Который час?"), 80, 50))
    }

    @Test fun aQuestionWaitsLongerAndAnUnfinishedOneLongest() {
        fun waits(text: String, p: Double): Int {
            val a = said(text)
            a.accept(doubt(p), 80, 50)
            for (i in 7..60) { a.accept(null, 80, 50); if (a.stuck) return i * 80 }
            return 0
        }
        assertEquals(1840, waits("Почему небо голубое", 0.45))
        assertEquals(2400, waits("Почему небо голубое", 0.1))
        assertEquals(1920, waits("Поставь таймер на", 0.45))
        assertEquals(960, waits("Рай, открой телеграм", 0.1))
    }

    @Test fun aNameMisheardIsTakenOff() {
        for (said in listOf("Рай, открой телеграм.", "Край открой телеграм.", "Пора открой телеграм.", "Вторая, открой телеграм.", "Покрой телеграм."))
            assertEquals(said, LocalCommand.OpenApp("telegram"), LocalCommand.of(Misheard.mend(said)))
        assertEquals(VoiceCommand.DICTATE_STOP, VoiceCommand.of(Misheard.mend("Топ-диктофон.")))
        assertEquals(VoiceCommand.LOUDER, VoiceCommand.of(Misheard.mend("Делаю погромче.")))
        assertEquals(LocalCommand.Photo(), LocalCommand.of(Misheard.mend("Фотографируй это.")))
        assertEquals("Напомни завтра в 9:00 купить молоко.", Misheard.mend("Напомни завтра в 9:0 купить молоко."))
        assertEquals("Какая погода?", WakePhrase(WakePhrase.DEFAULT).strip("Рай, какая погода?"))
    }

    /** Real phrases of 25 and 26 December 2026, and others of the same kind. */
    @Test fun plainWishesNeedNoAi() {
        fun of(said: String) = Misheard.mend(said).let { VoiceCommand.of(it) ?: LocalCommand.of(it) }
        for (t in listOf("Слушай, спасибо.", "Нет, спасибо.", "Спасибо большое.", "Понятно, спасибо.")) assertEquals(t, VoiceCommand.END, of(t))
        for (t in listOf("Стоп, давай.", "Раза стоп.")) assertEquals(t, VoiceCommand.STOP, of(t))
        for (t in listOf("Пока нет", "Нет", "Хорошо, давай", "Давай", "Спасибо, а какая погода?")) assertNull(t, VoiceCommand.of(t))
        for (t in listOf("YouTube.", "Включи YouTube", "Открыть ютуб")) assertEquals(t, LocalCommand.OpenApp("youtube"), of(t))
        for (t in listOf("Часы", "Музыка", "Карты")) assertNull(t, of(t))
        for (t in listOf("Пауза", "Поставь на паузу", "Останови музыку", "Выключи музыку")) assertEquals(t, LocalCommand.Media("pause"), of(t))
        for (t in listOf("Включи музыку", "Продолжи музыку", "Включить музыку")) assertEquals(t, LocalCommand.Media("play"), of(t))
        assertEquals(LocalCommand.Volume(50), of("Громкость 50"))
        assertEquals(LocalCommand.Volume(70), of("Поставь громкость на семьдесят процентов"))
        assertEquals(LocalCommand.Volume(100), of("Громкость на максимум"))
        assertNull(of("Громкость 500"))
        for (t in listOf("Сколько осталось на таймере?", "Сколько осталось времени на таймере", "Сколько времени осталось на таймере")) assertEquals(t, LocalCommand.ListReminders, of(t))
        assertEquals(LocalCommand.Remind(5, LocalCommand.TIMER), of("Поставить таймер на пять минут"))
        for (t in listOf("Сделай ходом.", "Сделай ф.")) assertEquals(t, LocalCommand.Photo(), of(t))
        for (t in listOf("Маме позвони", "Позвонить маме Чехия", "Мне нужно позвонить маме", "Перезвони маме")) assertTrue(t, of(t) is LocalCommand.Call)
        for (t in listOf("Как позвонить в полицию", "Мне позвонила мама", "Почему маме нельзя позвонить")) assertNull(t, of(t))
    }

    @Test fun aScrapBeforeACommandIsLeftOut() {
        assertEquals("Открой календарь.", Misheard.last("А ты? Открой календарь."))
        assertEquals("Открой ватсап.", Misheard.last("Хримета. Открой ватсап."))
        for (t in listOf("Напомни вечером. Открой телеграм.", "Запомни. Сделай фото.", "Не надо. Открой телеграм.", "Стоп. Открой телеграм.", "Мой друг. Позвони маме.", "Привет. Как дела?", "Я вчера сказал ему. Открой телеграм."))
            assertEquals(t, t, Misheard.last(t))
    }

    @Test fun aMeetingIsInTheAfternoon() {
        fun event(said: String) = (LocalCommand.of(said) as LocalCommand.Event).time.toString()
        assertEquals("15:00", event("Добавь в календарь встречу завтра в три часа"))
        assertEquals("15:00", event("Добавь в календарь встречу завтра в 3:00"))
        assertEquals("15:30", event("Добавь в календарь встречу завтра в полчетвёртого"))
        assertEquals("14:45", event("Добавь в календарь встречу завтра без пятнадцати три"))
        assertEquals("03:00", event("Добавь в календарь поезд завтра в три часа ночи"))
        assertEquals("05:00", event("Добавь в календарь поезд завтра в пять утра"))
        assertEquals("09:00", event("Добавь в календарь встречу завтра в девять"))
        assertEquals("16:00", (LocalCommand.of("Напомни завтра в четыре купить хлеб") as LocalCommand.RemindAt).time.toString())
        assertEquals("05:00", (LocalCommand.of("Поставь будильник на пять") as LocalCommand.Alarm).time.toString())
    }

    @Test fun ordinaryWordsStay() {
        for (said in listOf("Пора домой.", "Край стола отломался.", "Вторая машина стоит во дворе.", "Белое вино к рыбе?", "Открою дверь сам.", "Делаю уроки.", "Встреча в 9:05."))
            assertEquals(said, Misheard.mend(said))
    }

    @Test fun aNameIsLearnedAndForgotten() {
        fun of(said: String) = OwnWords.taught(said)?.let { (if (it.forget) "-" else "+") + it.word }
        assertEquals("+Кучера", of("Рая, запомни фамилию кучера."))
        assertEquals("+Градчаны", of("Запомни название: «Градчаны»"))
        assertEquals("+кадастр", of("добавь в словарь слово кадастр"))
        assertEquals("-Кучера", of("Забудь фамилию Кучера"))
        for (said in listOf("Запомни слово в слово, что он сказал", "Запомни: машина на третьем этаже", "Запомни имя", "Запомни имя сына Пётр", "Запомни имя человека, который мне вчера звонил", "Забудь"))
            assertEquals(said, null, of(said))
    }

    @Test fun whatTheKeyboardWasNotToldYetIsNotLost() {
        val taught = OwnWords(listOf("Прага")).with(OwnWords.Taught("Кучера", false)).with(OwnWords.Taught("прага", true))
        assertEquals(listOf("Кучера"), taught.all)
        assertEquals(listOf("Кучера"), taught.learn)
        assertEquals(listOf("прага"), taught.forget)
        // While the keyboard was answering one more was taught.
        val later = taught.with(OwnWords.Taught("Брно", false)).told(taught, listOf("Кучера", "Яна"))
        assertEquals(listOf("Кучера", "Яна", "Брно"), later.all)
        assertEquals(listOf("+Брно"), later.untold)
        assertEquals(emptyList<String>(), later.told(later, listOf("Яна")).untold)
    }

    @Test fun herOwnNameIsAmongTheHints() {
        val words = Hints.of("окей рая, джарвис").split(' ')
        assertTrue("Джарвис" in words)
        assertEquals(1, words.count { it == "Рая" })
        assertTrue(words.size <= 32)
    }
}
