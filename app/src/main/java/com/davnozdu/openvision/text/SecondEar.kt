package com.davnozdu.openvision.text

/** A finished phrase is heard twice: at once while it is said, and more exactly when it is over. Tells when the second time is worth it,
 * and which of the two texts to believe. */
object SecondEar {
    /** «Стоп», «который час», «сделай фото»: understood whole already. */
    fun needless(text: String): Boolean = Keyword.of(Misheard.mend(text)) == null && LocalCommand.graceMs(text) <= 300

    /** The exact text, unless something is lost in it that the first one had: the call, the keyword, the command or half of the words. */
    fun choose(first: String, second: String?, wake: WakePhrase): String {
        if (second.isNullOrBlank()) return first
        val before = count(first)
        if (before >= 4 && count(second) * 2 < before) return first
        val one = Misheard.mend(first); val two = Misheard.mend(second)
        val called = wake.strip(one)
        if (called != null && wake.strip(two) == null) return first
        val said = called ?: one; val exact = wake.strip(two) ?: two
        if (Keyword.of(said)?.word != Keyword.of(exact)?.word) return if (Keyword.of(said) != null) first else second
        return if (known(said) && !known(exact)) first else second
    }

    private fun known(text: String) = VoiceCommand.of(text) != null || LocalCommand.of(text) != null
    private fun count(text: String) = ModelAnswer.plain(text).split(' ').count { it.isNotEmpty() }
}
