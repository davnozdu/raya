package com.davnozdu.openvision

import com.davnozdu.openvision.text.AssistantName
import com.davnozdu.openvision.text.FollowUp
import com.davnozdu.openvision.text.Weight
import org.junit.Assert.assertEquals
import org.junit.Test

class WeightTest {
    @Test fun lightQuestionsAreAnsweredAtOnce() {
        for (q in listOf("Где находится Прага?", "Сколько там жителей?", "Кто написал «Войну и мир»?", "Какая завтра погода?", "Как сказать по-чешски спасибо?",
            "Когда построили Карлов мост?", "Что такое фотосинтез?", "Курс доллара", "Коротко сравни Прагу и Брно", "Как сделать фото?")) assertEquals(q, false, Weight.deep(q))
    }

    @Test fun hardQuestionsAreThoughtOver() {
        for (q in listOf("Сравни ипотеку и аренду", "Сделай анализ рынка редких монет", "Стоит ли покупать электромобиль?", "Что мне лучше выбрать, газ или насос?",
            "Объясни, почему упал рынок", "Найди и разбери исследования о кофе", "Какие плюсы и минусы у солнечных батарей?")) assertEquals(q, true, Weight.deep(q))
    }

    @Test fun whatFollowsAHardOneIsHardToo() {
        assertEquals(true, Weight.deep("А если взять подешевле?", true))
        assertEquals(false, Weight.deep("А если взять подешевле?", false))
        assertEquals(false, Weight.deep("Сколько это стоит?", true))
    }

    @Test fun aQuestionIsHandedToGemini() {
        fun asked(t: String) = AssistantName.order(t)
        val prague = AssistantName.Order(AssistantName.GEMINI, "Где находится Прага?")
        // As the recogniser really writes it.
        for (t in listOf("Спроси у Джемини, где находится Прага?", "Спроси у Джеминь, где находится Прага?", "Просил Джеминь, где находится Прага?", "Проси у Джиминай, где находится Прага?",
            "Спасибо Джиминай, где находится Прага?", "Спроси у Gemini, где находится Прага?", "Проси у гемень, где находится Прага?")) assertEquals(t, prague, asked(t))
        for (t in listOf("Спроси у Джемини", "Проси Джимми не об этом.", "Спроси Джимени об этом.", "Передай этот вопрос Джемине.", "Передай это, Джиминай.", "Отправь это в джиме.", "Отправь это Gemini", "Рая, передай Джемини этот вопрос"))
            assertEquals(t, AssistantName.Order(AssistantName.GEMINI, ""), asked(t))
        for (t in listOf("Проси у чат GPT, где Прага?", "Проси у чат-жипити, где Прага?", "Проси у чата ГПТ, где Прага?", "Спроси у чата, где Прага?")) assertEquals(t, AssistantName.Order(AssistantName.CHATGPT, "Где Прага?"), asked(t))
        for (t in listOf("Передай этот вопрос чат от GPT.", "Передай этот вопрос чату GPT.")) assertEquals(t, AssistantName.Order(AssistantName.CHATGPT, ""), asked(t))
        for (t in listOf("Что такое Джемини?", "Позови Джемини", "Спроси у мамы, где Прага", "Передай маме привет", "Отправь это в чат", "Спасибо, а где Прага?", "Спасибо")) assertEquals(t, null, asked(t))
        for (t in listOf("Позови Джимини.", "Позови Джиминай.", "Джеминь", "Открой Gemini")) assertEquals(t, AssistantName.GEMINI, AssistantName.of(t))
        for (t in listOf("Позови чат GPT.", "Позови чат G5.", "Чат-жипити")) assertEquals(t, AssistantName.CHATGPT, AssistantName.of(t))
        assertEquals("Какая погода в Праге?\nА в Брно?", AssistantName.whole(listOf("Какая погода в Праге?", "А в Брно?")))
        assertEquals("Где Прага?", AssistantName.whole(listOf("Включи свет", "Где Прага?")))
        assertEquals("", AssistantName.whole(emptyList()))
    }

    @Test fun theTalkEndsByAWord() {
        for (t in listOf("Спасибо", "Всё, спасибо", "Понятно, спасибо большое", "Нет, всё", "Стоп", "Больше ничего не надо", "Конец связи", "Хорошо")) assertEquals(t, true, FollowUp.closes(t))
        for (t in listOf("Не понял", "Это не всё", "Больше", "А почему?", "Это хорошо для здоровья?", "Не понятно")) assertEquals(t, false, FollowUp.closes(t))
    }

    @Test fun othersNearbyAreNotAnswered() {
        for (t in listOf("А сколько там жителей", "А в Брно?", "Расскажи подробнее", "Сделай фото")) assertEquals(t, true, FollowUp.meant(t))
        for (t in listOf("Мы вчера ходили в магазин", "Да я уже иду домой", "Возьми хлеб")) assertEquals(t, false, FollowUp.meant(t))
    }
}
