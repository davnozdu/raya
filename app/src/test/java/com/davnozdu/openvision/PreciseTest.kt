package com.davnozdu.openvision

import com.davnozdu.openvision.speech.Guesses
import com.davnozdu.openvision.speech.Louder
import com.davnozdu.openvision.speech.Names
import com.davnozdu.openvision.speech.NativeAsr
import com.davnozdu.openvision.speech.PhraseSound
import com.davnozdu.openvision.speech.Quiet
import com.davnozdu.openvision.speech.Transducer
import com.davnozdu.openvision.speech.UtteranceAssembler
import com.davnozdu.openvision.text.SecondEar
import com.davnozdu.openvision.text.WakePhrase
import kotlin.math.exp
import kotlin.math.ln
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreciseTest {
    /** One token for every frame, then the blank. */
    private class Table(vararg val rows: FloatArray) : Transducer<Int> {
        override val frames = rows.size
        override val blank = rows[0].size - 1
        override fun predict(state: Int?, token: Int) = state?.plus(1) ?: 0
        override fun odds(frame: Int, state: Int) = rows[frame].copyOf().also { row ->
            if (state > frame) row[blank] = 20f
            val sum = ln(row.sumOf { exp(it.toDouble()) }).toFloat()
            for (i in row.indices) row[i] -= sum
        }
    }

    private val heard = Table(floatArrayOf(6f, 0f, 0f, 0f, 0f), floatArrayOf(0f, 5f, 4f, 0f, 0f))
    private val pieces = listOf(" ко", "мит", "ммит", " дом", "<blk>")

    @Test fun aNameThatIsLikelyIsPreferredToAnAlmostEqualWord() {
        assertArrayEquals(intArrayOf(0, 1), Guesses.search(heard, Names(emptyList(), emptyList(), pieces), 3))
        assertArrayEquals(intArrayOf(0, 2), Guesses.search(heard, Names(listOf("коммит"), emptyList(), pieces), 3))
        assertArrayEquals(intArrayOf(0, 1), Guesses.search(heard, Names(listOf("дом"), emptyList(), pieces), 3))
    }

    @Test fun aCommonNameNeedsMoreOfTheSoundThanAnOwnOne() {
        val pieces = listOf(" ко", "т", "ммитикс", "<blk>")
        fun table(term: Float) = Table(floatArrayOf(9f, 0f, 0f, 0f), floatArrayOf(0f, 9f, term, 0f))
        val common = Names(emptyList(), listOf("коммитикс"), pieces)
        assertArrayEquals(intArrayOf(0, 2), Guesses.search(table(7f), common, 3))
        assertArrayEquals(intArrayOf(0, 1), Guesses.search(table(4.5f), common, 3))
        assertArrayEquals(intArrayOf(0, 2), Guesses.search(table(4.5f), Names(listOf("коммитикс"), emptyList(), pieces), 3))
    }

    @Test fun piecesBecomeAText() {
        val words = Guesses.words("<unk> 0\n▁привет 1\n▁, 2\n▁« 3\nмир 4\n▁» 5\n<blk> 6\n")
        assertEquals("Привет, «мир»", Guesses.text(listOf(1, 0, 2, 3, 4, 5).map { words[it] }))
        assertEquals("", Guesses.text(emptyList()))
    }

    @Test fun plainCommandsAreNotHeardTwice() {
        for (said in listOf("Стоп.", "Который час?", "Сделай фото.", "Рая, открой телеграм.")) assertTrue(said, SecondEar.needless(said))
        for (said in listOf("Заметка купить молоко и хлеб", "Напомни завтра в девять позвонить врачу", "Почему небо голубое?")) assertFalse(said, SecondEar.needless(said))
    }

    @Test fun theExactTextWinsUnlessItLosesSomething() {
        val wake = WakePhrase(WakePhrase.DEFAULT)
        assertEquals("Почему небо голубое?", SecondEar.choose("Почему неба голубой", "Почему небо голубое?", wake))
        assertEquals("Рая, почему небо синее", SecondEar.choose("Рая, почему небо синее", "Почему небо синее?", wake))
        assertEquals("Заметка, купить хлеб", SecondEar.choose("Заметка, купить хлеб", "Отметка, купить хлеб.", wake))
        assertEquals("Одно два три четыре", SecondEar.choose("Одно два три четыре", "Одно.", wake))
        assertEquals("Как дела", SecondEar.choose("Как дела", null, wake))
        assertEquals("Как дела", SecondEar.choose("Как дела", " ", wake))
    }

    @Test fun theSoundBeginsALittleBeforeTheFirstWord() {
        val sound = PhraseSound(before = 4, most = 8)
        fun add(from: Int, speaking: Boolean) = sound.add(ShortArray(2) { (from + it).toShort() }, 2, speaking)
        for (i in 1..9 step 2) add(i, false)
        assertArrayEquals(shortArrayOf(7, 8, 9, 10), sound.all())
        add(11, true)
        assertArrayEquals(shortArrayOf(7, 8, 9, 10, 11, 12), sound.all())
        add(13, true); assertFalse(sound.tooLong)
        add(15, true); assertTrue(sound.tooLong)
        sound.next(); assertFalse(sound.tooLong)
        assertEquals(8, sound.all().size)
        sound.clear(); assertEquals(0, sound.all().size)
        val long = PhraseSound()
        repeat(100) { long.add(ShortArray(1280), 1280, true) }
        long.next()
        assertEquals(NativeAsr.RATE * 2 / 5, long.all().size)
    }

    @Test fun thePauseAfterThePhraseIsNoticed() {
        val a = UtteranceAssembler(700)
        a.accept(null, 80, 50)
        repeat(4) { a.accept(null, 80, 1000) }
        a.accept("""[{"type":"partial","open":[{"text":"Почему"}],"tail":[]}]""", 80, 1000)
        assertNull(a.resting)
        a.accept("""[{"type":"eou","at":1,"p":0.4}]""", 80, 50)
        assertNull(a.resting)
        a.accept(null, 80, 50)
        assertEquals("Почему", a.resting)
        a.accept(null, 80, 900)
        assertNull(a.resting)
        a.accept("""[{"type":"commit","words":[{"text":"Почему?"}]},{"type":"partial","open":[],"tail":[]}]""", 80, 50)
        assertNull(a.resting)
        a.accept(null, 80, 50)
        assertEquals("Почему?", a.resting)
    }

    @Test fun aPhraseThatWentOnIsHeardWithItsBeginning() {
        val sound = PhraseSound(before = 4, most = 40)
        fun add(from: Int, speaking: Boolean) = sound.add(ShortArray(2) { (from + it).toShort() }, 2, speaking)
        fun upTo(n: Int) = ShortArray(n) { (it + 1).toShort() }
        assertFalse(sound.joins)
        add(1, true); add(3, true); sound.next()
        assertTrue(sound.joins)
        add(5, true)
        assertArrayEquals(upTo(6), sound.joined())
        sound.next(both = true)
        add(7, true)
        assertArrayEquals(upTo(8), sound.joined())
        // In silence only the last moments are kept: the pause between the halves gets shorter.
        add(9, false)
        assertArrayEquals(upTo(10), sound.joined())
        add(11, false)
        assertArrayEquals(upTo(6) + shortArrayOf(9, 10, 11, 12), sound.joined())
        sound.part()
        assertFalse(sound.joins)
        // What others said after the owner had fallen silent is left out, half a second stays.
        val long = PhraseSound()
        repeat(20) { long.add(ShortArray(1600), 1600, true) }
        assertEquals(32000, long.all(400).size)
        assertEquals(32000 - 8000, long.all(1000).size)
        assertEquals(0, long.all(9000).size)
    }

    @Test fun wordsOnTheScreenAreCorrectedWhileSomebodySpeaks() {
        assertEquals("Ты правильно проверяешь.", SecondEar.corrected("Ты правильно проверяешь.", "Ты правильно поменяешь", "Ты правильно поменяешь"))
        assertEquals("Ты правильно проверяешь и видишь", SecondEar.corrected("Ты правильно проверяешь.", "Ты правильно поменяешь", "Ты правильно поменяешь и видишь"))
        // The exact one is a word ahead.
        assertEquals("Сколько метров длина этого", SecondEar.corrected("Сколько метров длина этого?", "Сколько метров добавили", "Сколько метров длина этого").trimEnd('?'))
    }

    @Test fun aVoiceIsToldFromTheNoiseHoweverQuietItIs() {
        for ((voice, noise) in listOf(4000 to 200, 30 to 3)) {
            val quiet = Quiet()
            repeat(5) { quiet.accept(noise, 80) }
            assertEquals(0, quiet.voiced); assertEquals(400, quiet.ms)
            repeat(3) { quiet.accept(voice, 80) }
            assertEquals(240, quiet.voiced); assertEquals(0, quiet.ms)
            repeat(2) { quiet.accept(noise, 80) }
            assertEquals(160, quiet.ms)
            quiet.next(); assertEquals(0, quiet.voiced)
        }
    }

    @Test fun quietSpeechIsMadeLouderAndLoudSpeechIsNot() {
        assertArrayEquals(shortArrayOf(800, -800), Louder().of(shortArrayOf(100, -100), 2))
        assertArrayEquals(shortArrayOf(20000, -20000), Louder().of(shortArrayOf(20000, -20000), 2))
        val louder = Louder()
        louder.of(shortArrayOf(100, -100), 2)
        assertArrayEquals(shortArrayOf(20000, 20000), louder.of(shortArrayOf(20000, 20000), 2))
    }
}
