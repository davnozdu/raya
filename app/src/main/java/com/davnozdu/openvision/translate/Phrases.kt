package com.davnozdu.openvision.translate

import java.text.Normalizer

/** Frequent signs, assets/phrases.tsv: answered at once, and the very ones that the model gets wrong. Case, marks and punctuation do not matter. */
class Phrases(lines: List<String>) {
    private val known = HashMap<Pair<Lang, String>, String>()

    init {
        for (line in lines) {
            if (line.isBlank() || line.startsWith("#")) continue
            val cells = line.split('\t')
            for ((i, lang) in ORDER.withIndex()) for (sign in cells.getOrNull(i + 1).orEmpty().split('|')) plain(sign).let { if (it.isNotEmpty()) known.putIfAbsent(lang to it, cells[0]) }
        }
    }

    /** In Russian; null: the model has to be asked. */
    fun find(text: String, from: Lang): String? = known[from to plain(text)]

    private companion object {
        val ORDER = listOf(Lang.EN, Lang.CS, Lang.DE, Lang.NL)
        val MARKS = Regex("\\p{M}+")
        val OTHER = Regex("[^\\p{L}\\p{N}]+")
        fun plain(text: String) = OTHER.replace(MARKS.replace(Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD), ""), " ").trim()
    }
}
