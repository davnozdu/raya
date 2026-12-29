package com.davnozdu.openvision.text

/** What is asked of the archive, in the words of its index, which knows neither cases nor «ё». */
class ArchiveQuery private constructor(
    /** For MATCH: the beginnings of the words. Empty: none were asked for. */ val words: String,
    /** Digits that stand in the text, however they are spaced there. */ val numbers: List<String>,
) {
    companion object {
        /** Shorter numbers are words like any other. */
        private const val LONG = 5
        /** A telephone number without its country: people write it with and without. */
        private const val PHONE = 9
        private val number = Regex("\\+?\\d(?:[ \u00A0\u202F()-]*\\d)+")
        private val word = Regex("[\\p{L}\\p{N}]+")
        private val spaces = listOf(" ", "\u00A0", "\u202F", "-", "(", ")")
        /** From the longest to the shortest, each with the letters that must be left before it. */
        private val endings = (listOf("иями", "ями", "ами", "иях", "ого", "его", "ому", "ему", "ыми", "ими", "ях", "ах", "ая", "яя", "ое", "ее", "ые", "ие", "ый", "ий", "ой", "ую", "юю", "ою", "ею",
            "ом", "ем", "ам", "ям", "ов", "ев", "ей", "ия", "ию", "ии", "ала", "али", "ало", "ал").map { it to 4 } +
            listOf("ить", "ать", "ять", "еть", "ила", "или", "ило", "ил").map { it to 3 } +
            listOf("а", "я", "о", "е", "ы", "и", "у", "ю", "ь", "й").map { it to 3 }).sortedByDescending { it.first.length }

        fun of(text: String): ArchiveQuery {
            val numbers = mutableListOf<String>()
            val rest = number.replace(text) { m ->
                val digits = m.value.filter(Char::isDigit)
                if (digits.length < LONG) m.value else { numbers += digits.takeLast(PHONE); " " }
            }
            val all = word.findAll(rest).map { it.value.take(80) }.toList()
            // «в», «на» and «за» stand in every talk.
            val words = all.filter { it.length > 2 }.ifEmpty { all }.take(12)
            return ArchiveQuery(words.joinToString(" ") { "\"${stem(it)}*\"" }, numbers)
        }

        /** What a word keeps in all its cases: «квартира» and «квартиру» both begin with «квартир». */
        fun stem(word: String): String {
            val w = word.lowercase().replace('ё', 'е')
            if (w.any { it in 'а'..'я' }) return endings.firstOrNull { (end, left) -> w.length - end.length >= left && w.endsWith(end) }?.let { w.dropLast(it.first.length) } ?: w
            return if (w.length > 4 && w.last() in "aeiouyáéíóúůý") w.dropLast(1) else w
        }

        /** SQL: [column] as the index keeps it. */
        fun plain(column: String) = "replace(replace($column,'ё','е'),'Ё','Е')"
        /** SQL: [column] without what stands between the digits of a number. */
        fun squeezed(column: String) = spaces.fold(column) { sql, c -> "replace($sql,'$c','')" }
    }
}
