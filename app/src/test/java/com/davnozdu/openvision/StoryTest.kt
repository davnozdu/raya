package com.davnozdu.openvision

import com.davnozdu.openvision.speech.Skaz
import com.davnozdu.openvision.speech.Wav
import com.davnozdu.openvision.text.Frost
import com.davnozdu.openvision.text.Story
import com.davnozdu.openvision.text.Story.Wish
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryTest {
    @Test fun plainWishesNeedNoNetwork() {
        for (said in listOf("на сегодня хватит", "продолжим завтра", "я хочу спать", "всё, стоп")) assertEquals(said, Wish.ENOUGH, Story.wish(said))
        for (said in listOf("дальше", "продолжай", "а что было дальше", "читай дальше")) assertEquals(said, Wish.ON, Story.wish(said))
        assertEquals(Wish.OTHER, Story.wish("давай другую сказку"))
        assertEquals(Wish.NO, Story.wish("нет"))
        assertEquals(Wish.YES, Story.wish("да, давай"))
        for (said in listOf("почему волк злой", "кто такая баба яга", "почитай мне сказку про дракона", "покажи картинку", "не хватит")) assertNull(said, Story.wish(said))
    }

    @Test fun inAFreeTalkOnlyClearOrdersCount() {
        for (said in listOf("хорошо", "я устал в садике", "завтра пойдём на горку", "да", "нет", "пока не знаю", "как у тебя дела", "видел волка в зоопарке")) assertNull(said, Story.order(said))
        for (said in listOf("на сегодня хватит", "ну пока", "продолжим завтра", "спокойной ночи")) assertEquals(said, Wish.ENOUGH, Story.order(said))
        for (said in listOf("почитай", "давай почитаем", "прочитай сказку")) assertEquals(said, Wish.ON, Story.order(said))
        assertFalse(Story.reads("видел волка в зоопарке"))
        assertTrue(Story.prompt(Frost.Child(), Story.Lender.NOBODY, "", emptyList(), "", "", "Кот Барсик").contains("Кот Барсик"))
    }

    @Test fun aTaleIsPickedByItsTitle() {
        val titles = listOf("Лисичка-сестричка и серый волк", "Волк и семеро козлят", "Морозко")
        assertEquals(0, Story.pick("давай про лисичку и волка", titles))
        assertEquals(1, Story.pick("про семерых козлят", titles))
        // Both have a wolf.
        assertNull(Story.pick("про серых мышей и волков", listOf("Волк и лиса", "Волк и пёс")))
        assertNull(Story.pick("про машинку", titles))
    }

    @Test fun theTextIsReadWholeAndByWholeSentences() {
        val text = "Жили-были дед да баба. Была у них курочка Ряба! «Снеси мне яичко», — сказал дед. ".repeat(12) + "Конец\nВот " + "очень".repeat(90) + " длинно."
        var at = 0
        val parts = mutableListOf<String>()
        while (at < text.length) { val end = Story.piece(text, at); assertTrue(end > at); parts += text.substring(at, end); at = end }
        assertEquals(text, parts.joinToString(""))
        assertTrue(parts.first().trimEnd().last() in ".!?»")
        assertTrue(parts.all { it.length <= 330 })
    }

    @Test fun theBookIsNotTheOneWhoLentTheVoice() {
        val father = Story.Lender.FATHER
        assertTrue(Story.hello(Frost.Child("Маша"), father, true).contains("Я волшебная книга сказок. Папа поделился со мной своим голосом"))
        assertFalse(Story.hello(Frost.Child(), father, false).contains("Папа"))
        assertTrue(Story.fixed("папа, привет", father)!!.startsWith("Я книга"))
        assertEquals(Frost.GENTLE, Story.fixed("когда папа вернётся", father))
        assertNull(Story.fixed("почему волк злой", father))
        assertTrue(Story.prompt(Frost.Child(), father, "", emptyList(), "", "").contains("ты книга, а не этот человек"))
    }

    @Test fun thePlaceIsKept() {
        val dir = File.createTempFile("tales", "").apply { delete(); mkdirs() }
        try {
            val tales = Tales(dir)
            assertTrue(tales.all().isEmpty())
            val one = tales.add("Колобок", "Жил-был старик со старухой.\nВот и просит старик.")
            val two = tales.add("Морозко", "Живало-бывало.")
            tales.mark(one.id, 28, now = 5)
            tales.mark(two.id, two.length, now = 9)
            // The other one is finished.
            assertEquals("Колобок", Tales(dir).open()!!.title)
            assertEquals(28, Tales(dir).open()!!.at)
            assertEquals("Вот и просит старик.", tales.text(one.id).substring(28))
            assertEquals(one.id, tales.add("колобок", "Новый текст").id)
            assertNull(tales.open())
            tales.remove(two.id)
            assertEquals(1, tales.all().size)
        } finally { dir.deleteRecursively() }
    }

    @Test fun aBooksFileIsReadWithoutItsMarks() {
        val (title, text) = Story.plain("<?xml version=\"1.0\"?><FictionBook><description><book-title>Репка</book-title></description><body><p>Посадил дед репку.</p><p>Тянет &amp; потянет.</p></body></FictionBook>")
        assertEquals("Репка", title)
        assertEquals("Посадил дед репку.\nТянет & потянет.", text)
        assertNull(Story.plain("Просто текст").first)
    }

    @Test fun aFoundBookIsTakenOnlyWithAYes() {
        val talk = com.davnozdu.openvision.text.BookTalk
        for (t in listOf("Да", "Скачай", "Давай скачивай", "Да, эту", "Подходит")) assertEquals(t, true, talk.takes(t))
        for (t in listOf("Нет", "Не эту", "Не надо", "Не скачивай", "Другую")) assertEquals(t, false, talk.takes(t))
        assertNull(talk.takes("А кто автор?"))
    }

    @Test fun booksAreAskedForAloud() {
        fun of(s: String) = com.davnozdu.openvision.text.LocalCommand.of(s)
        fun read(s: String) = com.davnozdu.openvision.text.LocalCommand.ReadBook(s)
        for (t in listOf("Рая, почитай мне книгу Крауч-Энд", "Почитай Крауч-Энд", "Открой книгу «Крауч-Энд»", "Включи книгу Крауч-Энд, пожалуйста")) assertEquals(t, "крауч энд", (of(t) as com.davnozdu.openvision.text.LocalCommand.ReadBook).name.removeSuffix(" пожалуйста"))
        assertEquals(read("преступление и наказание"), of("Прочитай роман «Преступление и наказание»"))
        for (t in listOf("Продолжи читать", "Читай дальше", "Почитай мою книгу", "Продолжай читать книгу")) assertEquals(t, read(""), of(t))
        for (t in listOf("Давай обсудим книгу", "Поговорим о книге", "Хочу обсудить эту главу", "Давай поговорим о прочитанном")) assertEquals(t, com.davnozdu.openvision.text.LocalCommand.Discuss, of(t))
        for (t in listOf("Расскажи сказку", "Почитай сказку на ночь", "Рая, почитай ребёнку сказку")) assertEquals(t, com.davnozdu.openvision.text.LocalCommand.Tale, of(t))
        for (t in listOf("Прочитай, что здесь написано", "Почитай новости", "Прочитай меню", "Почитай мне стихи", "Прочитай новые сообщения", "Открой телеграм")) assertFalse(t, of(t).let { it is com.davnozdu.openvision.text.LocalCommand.ReadBook || it == com.davnozdu.openvision.text.LocalCommand.Tale })
    }

    @Test fun aTaleBecomesABookAndBack() {
        val (title, text) = Story.plain(Story.book("Кот & <пёс>", "Жил кот.\n\nПришёл «пёс» & сел.\u0001"))
        assertEquals("Кот & <пёс>", title)
        assertTrue(text, text.endsWith("Жил кот.\nПришёл «пёс» & сел."))
        assertEquals("Мороз & Ко", Story.title("<metadata><dc:title id=\"t\">Мороз &amp; Ко</dc:title></metadata>"))
        assertNull(Story.title("<metadata/>"))
        assertEquals(1, Story.letter(0, 500))
        assertEquals(250, Story.letter(50, 500))
        assertEquals(499, Story.letter(100, 500))
    }

    @Test fun aBookOfAnotherProgramKeepsItsFile() {
        val dir = File.createTempFile("tales", "").apply { delete(); mkdirs() }
        try {
            val book = Tales(dir).add("Щелкунчик", "", "content://books/1", epub = true)
            val same = Tales(dir).all().single()
            assertEquals(book, same)
            assertTrue(same.closed)
            assertFalse(same.done)
            Tales(dir).mark(book.id, 40)
            assertEquals(40, Tales(dir).open()!!.percent)
            Tales(dir).mark(book.id, 100)
            assertTrue(Tales(dir).all().single().done)
            assertFalse(Tales(dir).add("Щелкунчик", "Текст").closed)
            assertEquals("", Tales(dir).all().single().source)
        } finally { dir.deleteRecursively() }
    }

    @Test fun soundOfAnotherEngineIsTaken() {
        fun wav(rate: Int, channels: Int, samples: ShortArray, said: Int = samples.size * 2) = ByteBuffer.allocate(44 + samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + samples.size * 2); put("WAVEfmt ".toByteArray()); putInt(16); putShort(1); putShort(channels.toShort()); putInt(rate)
            putInt(rate * 2 * channels); putShort((2 * channels).toShort()); putShort(16); put("data".toByteArray()); putInt(said); samples.forEach { putShort(it) }
        }.array()
        assertEquals(200, Wav.mono(wav(24_000, 1, ShortArray(100) { 1000 }))!!.size)
        assertTrue(Wav.mono(wav(24_000, 1, ShortArray(100) { 1000 }))!!.all { it.toInt() == 1000 })
        assertEquals(listOf<Short>(200, 200), Wav.mono(wav(48_000, 2, shortArrayOf(100, 300, 100, 300)))!!.toList())
        assertEquals(50, Wav.mono(wav(48_000, 1, ShortArray(50), said = 0))!!.size)
        assertNull(Wav.mono(ByteArray(100)))
    }

    @Test fun voicesHaveNamesOfPeople() {
        assertEquals("Папа", Skaz.title("ru-supertonic-my_Папа_a1b2c3"))
        assertEquals("Alba", Skaz.title("ru-supertonic-alba"))
        assertTrue(Skaz.own("ru-supertonic-my_Папа_a1b2c3"))
        assertFalse(Skaz.own("ru-supertonic-alba"))
    }
}
