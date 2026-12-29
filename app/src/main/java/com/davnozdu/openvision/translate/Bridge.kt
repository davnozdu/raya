package com.davnozdu.openvision.translate

/** The words between [TranslatorService] and those it works for, docs/translator-bridge.md. The keyboard has a copy of them: change both together. */
object Bridge {
    const val VERSION = 1
    /** Asked. Every message has the messenger for the answers in replyTo. */
    const val HELLO = 1
    const val TRANSLATE = 2
    const val CANCEL = 3
    /** Answered; arg1 is the number that came with the request. */
    const val STATE = 11
    const val PART = 12
    const val DONE = 13
    const val FAILED = 14

    const val WARM = "warm"
    const val READY = "ready"
    const val LANGUAGES = "languages"
    const val TEXT = "text"
    const val FROM = "from"
    const val HINT = "hint"
    const val TO = "to"
    const val PARTS = "parts"
    const val DOUBT = "doubt"
    const val UNIT = "unit"
    const val WHY = "why"

    /** What stands in [WHY]. */
    const val NO_MODEL = "model"
    const val NO_LANGUAGE = "language"
    const val TOO_LONG = "long"
    const val BROKEN = "broken"
    const val MOST = 12_000
}
