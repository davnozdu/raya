package com.davnozdu.openvision.text

/** Another assistant called by name and by nothing else: «позови Джемини», «чат». The spellings are what the recogniser really writes, in five
 * voices: «Джеминь», «Джиминай», «Джимми», «Гемень», «в джиме», «чат-жипити», «чат G5», «чат от GPT». */
enum class AssistantName(private val names: String) {
    GEMINI("дж[еиэы]м+[еиы]н[а-яё]{0,2}|джимм?[иеу]|джемм?[иеу]|[гх][еиэ]м[еи]н[а-яё]{0,2}|gemin[iy]|jemin[iy]|gemm?[iy]"),
    CHATGPT("(?:чат[ауеом]{0,2}|чад|чак|chat)[\\s-]*(?:от |с )?(?:gpt|гпт|гэпэтэ|[дж]{1,2}[иы][\\s-]*п[иы][\\s-]*т[иы]|g ?5|g|gp|pt)|чатгпт|chatgpt|гпт|gpt");

    /** Another assistant and what it is to be asked; empty when it is the question asked before. */
    data class Order(val whom: AssistantName, val question: String)

    companion object {
        fun of(utterance: String): AssistantName? {
            val text = Regex("[\\p{L}]+").findAll(utterance.lowercase()).joinToString(" ") { it.value }
            if (Regex("^((позови|вызови|открой|запусти|включи|дай) )?чата?$").matches(text)) return CHATGPT
            return entries.firstOrNull { Regex("^((позови|вызови|открой|запусти|включи|дай) )?(${it.names})$").matches(text) }
        }

        private const val GAP = "[\\s,.!?:;…—-]+"
        private const val START = "^\\s*(?:(?:рая|ну|а|тогда|давай|пожалуйста)$GAP)*"
        /** «Спроси» comes out as «проси», «спросил» and even «спасибо». */
        private const val ASK = "(?:с?прос(?:и|ить|ил|ила|им)|спасибо|узнай|уточни|поинтересуйся)$GAP(?:(?:это|об этом|про это)$GAP)?"
        private const val REST = "(?![а-яёa-z])[\\s,.!?:;…—-]*"
        private val question = entries.associateWith { Regex("$START$ASK(?:(?:у|в)$GAP)?(?:${it.names}${if (it == CHATGPT) "|(?<=у )чата" else ""})$REST", RegexOption.IGNORE_CASE) }
        private val same = entries.associateWith { Regex("$START(?:передай|передать|отправь|отправить|перешли|задай|скинь)$GAP(?:(?:это|этот|же|самый|мой|последний|вопрос|его|для|в|к)$GAP)*(?:${it.names})(?:$GAP(?:это|этот|вопрос|мой|его))*[\\s,.!?…]*$", RegexOption.IGNORE_CASE) }
        private val before = setOf("", "это", "об этом", "не об этом", "про это", "этот вопрос", "этот же вопрос", "то же самое")

        /** «Спроси у Джемини, где Прага», «передай это Джемини»; null when it is about something else. */
        fun order(utterance: String): Order? {
            entries.firstOrNull { same.getValue(it).containsMatchIn(utterance) }?.let { return Order(it, "") }
            for (one in entries) {
                val rest = question.getValue(one).find(utterance)?.let { utterance.substring(it.range.last + 1).trim() } ?: continue
                return Order(one, if (ModelAnswer.plain(rest) in before) "" else rest.replaceFirstChar { it.uppercaseChar() })
            }
            return null
        }

        /** The question to hand on from [asked], all that was asked in this talk: «а в Брно?» says nothing without the one before it. */
        fun whole(asked: List<String>): String {
            val last = asked.lastOrNull { it.isNotBlank() } ?: return ""
            val before = asked.dropLastWhile { it != last }.dropLast(1).lastOrNull { it.isNotBlank() }
            return if (before != null && Regex("^\\s*(а|и|ну|но)\\s", RegexOption.IGNORE_CASE).containsMatchIn(last)) "$before\n$last" else last
        }
    }
}
