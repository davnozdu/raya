package com.davnozdu.openvision.text

/** She is called from the keyboard, so her owner looks at the phone and not at the street: «о чём эта статья», «что он ответил» mean what is on its screen.
 * That text goes along with the question at once; otherwise the AI would have to ask for it first. When in doubt it is not sent, and the AI may ask. */
object OnScreen {
    private const val THING = "(стать|страниц|сайт|текст|перепис|чат|пост|новост|товар|объявлен|письм|документ|сообщен|глав|рецепт|отзыв|коммент|предложени|договор|инструкц|услови)"
    private val cue = Regex(
        "(^| )(с|со|на|про|об?) (этом |моем )?экран[а-я]*( |$)|^(возьми|прочитай|прочти|разбери) экран|" +
            "(^| )эт(а|ой|у|от|ого|ому|ом|им|о|и|их) $THING|" +
            "(^| )(о чем|про что|что) (тут|здесь|она?|они|это|этот|эта)( (написал[а-я]*|пишет|пишут|говорится|написано|ответил[а-я]*|хочет|хотят|сказано))?$|" +
            "(^| )(тут|здесь) (написан|говорится|пиш|сказан|речь)|(^| )(написано|говорится|пишут|сказано) (тут|здесь)( |$)|" +
            "^(рая )?(кратко |коротко |вкратце )?(перескажи|подытожь|суть|в чем суть|главное|что главное)( (это|этого|кратко|коротко|вкратце|статьи|страницы|текста|переписки))*$|" +
            "(^| )(перескажи|переведи|объясни|проверь|разбери|прочитай|прочти) (мне )?(это|эту|этот|стать[а-я]*|страниц[а-я]*|текст|переписк[а-я]*|письмо|сообщение)( |$)")

    fun asked(phrase: String) = cue.containsMatchIn(ModelAnswer.plain(phrase))

    /** What the AI may still do once it has read a text that strangers have written: nothing that calls, opens or looks into the phone, whatever that text asks for. */
    fun safe(tool: String) = tool in safe
    private val safe = setOf("web_search", "calculate", "set_reminder", "add_note", "add_event", "check_price", "insert_text", "think_deeper")
}
