package com.davnozdu.openvision.text

import com.davnozdu.openvision.translate.Lang

/** The languages of a talk that is translated. */
object Talk {
    private val STEMS = listOf("чешск" to "cs", "английск" to "en", "украинск" to "uk", "немецк" to "de", "нидерландск" to "nl", "голландск" to "nl")
    private val FROM = mapOf("cs" to "чешского", "en" to "английского", "uk" to "украинского", "de" to "немецкого", "nl" to "нидерландского")

    /** «Переводи с чешского» → cs; null: no language was named. */
    fun named(order: String): String? = order.lowercase().let { low -> STEMS.firstOrNull { it.first in low }?.second }

    fun from(language: String) = FROM[language] ?: "английского"
    /** Into what the owner's words are translated. */
    fun into(language: String) = if (language == "uk") "украинский" else Lang.of(language)?.into ?: "английский"

    /** In which language it was said, by its letters and words; [other]: that of the one opposite, when a short phrase does not tell. */
    fun language(text: String, other: String): String {
        val low = text.lowercase()
        if (low.count { it in 'а'..'я' || it in "ёіїєґ" } * 2 >= low.count(Char::isLetter)) return if (low.any { it in "іїєґ" }) "uk" else "ru"
        return Lang.guess(text)?.code ?: other
    }
}
