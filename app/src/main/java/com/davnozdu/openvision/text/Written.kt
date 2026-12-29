package com.davnozdu.openvision.text

/** «Ответь ему, что буду в пять», «напиши по-чешски…»: a text is wanted, which goes into the open field. Only the AI writes it, so the
 * small model is not asked: it would make an entry in the calendar of «буду в пять». */
object Written {
    private val asked = Regex("^(?:(?:рая|ну|а|и|теперь|пожалуйста|давай|можешь|просто) )*(?:ответь|ответьте|отпиши|напиши|допиши|впиши|вставь|вставить|напечатай|сформулируй|составь|перепиши)(?![а-я])")
    /** What is written elsewhere. */
    private val elsewhere = Regex("(?:^| )(?:заметк[а-я]*|в календар[а-я]*|напоминани[а-я]*|в список|в блокнот[а-я]*)(?![а-я])")

    fun wanted(phrase: String) = ModelAnswer.plain(phrase).let { asked.containsMatchIn(it) && !elsewhere.containsMatchIn(it) }
}
