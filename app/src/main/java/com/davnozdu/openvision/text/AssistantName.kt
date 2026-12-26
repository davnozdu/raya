package com.davnozdu.openvision.text

/** Another assistant called by name and by nothing else: «позови Джемини», «чат». The spellings are what the recogniser really writes. */
enum class AssistantName(private val names: String) {
    GEMINI("джемини|джимини|джимине|джемени|джеминай|гемини|gemini"),
    CHATGPT("чат|чата|чат ?gpt|чат ?гпт|чат джипити|чак ?gpt|chat ?gpt");

    companion object {
        fun of(utterance: String): AssistantName? {
            val text = Regex("[\\p{L}]+").findAll(utterance.lowercase()).joinToString(" ") { it.value }
            return entries.firstOrNull { Regex("^((позови|вызови|открой|запусти|включи|дай) )?(${it.names})$").matches(text) }
        }

        private const val GAP = "[\\s,.!?:;…—-]+"
        private val question = Regex("^\\s*(?:(?:рая|ну|а|тогда|давай)$GAP)*(?:спроси|спросить|узнай|уточни|поинтересуйся)$GAP(?:(?:это|об этом|про это)$GAP)?(?:у$GAP)?(?:${GEMINI.names})(?![а-яёa-z])[\\s,.!?:;…—-]*", RegexOption.IGNORE_CASE)
        private val same = Regex("^\\s*(?:(?:рая|ну|а|тогда|давай)$GAP)*(?:передай|передать|отправь|перешли|задай|скинь)$GAP(?:(?:это|этот|этот же|мой|вопрос|его|для)$GAP)*(?:${GEMINI.names})(?:$GAP(?:это|этот|вопрос|мой|его))*[\\s,.!?…]*$", RegexOption.IGNORE_CASE)

        /** What Gemini is to be asked: «спроси у Джемини, где Прага»; empty when it is the question asked before; null when it is about something else. */
        fun forGemini(utterance: String): String? {
            if (same.containsMatchIn(utterance)) return ""
            val rest = question.find(utterance)?.let { utterance.substring(it.range.last + 1).trim() } ?: return null
            return if (ModelAnswer.plain(rest) in setOf("", "это", "об этом", "этот вопрос", "то же самое")) "" else rest.replaceFirstChar { it.uppercaseChar() }
        }

        /** The question to hand on from [asked], all that was asked in this talk: «а в Брно?» says nothing without the one before it. */
        fun whole(asked: List<String>): String {
            val last = asked.lastOrNull { it.isNotBlank() } ?: return ""
            val before = asked.dropLastWhile { it != last }.dropLast(1).lastOrNull { it.isNotBlank() }
            return if (before != null && Regex("^\\s*(а|и|ну|но)\\s", RegexOption.IGNORE_CASE).containsMatchIn(last)) "$before\n$last" else last
        }
    }
}
