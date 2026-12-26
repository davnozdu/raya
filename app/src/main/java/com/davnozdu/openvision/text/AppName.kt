package com.davnozdu.openvision.text

/** Finds an app by the name that its owner says: «дискорд» is Discord, «домашнюю бухгалтерию» is nobody's. */
object AppName {
    private val letters = "абвгдежзийклмнопрстуфхцчшщъыьэюя".toList().zip(listOf("a", "b", "v", "g", "d", "e", "j", "z", "i", "i", "k", "l", "m", "n", "o", "p", "r", "s", "t", "u", "f",
        "h", "c", "ch", "sh", "sh", "", "i", "", "e", "u", "ia")).toMap()

    /** Both spellings of a name come to the same letters. */
    internal fun key(name: String) = ModelAnswer.plain(name).replace(" ", "").map { letters[it] ?: it.toString() }.joinToString("")
        .replace("ck", "k").replace("ph", "f").replace("w", "v").replace(Regex("c(?!h)"), "k").replace('y', 'i').replace(Regex("(.)\\1"), "$1")

    /** What is said, and mis-heard, for names that do not read as they are written. */
    private val aliases = listOf("Telegram" to "тел[еи]гр?ам+|телега|тг", "WhatsApp" to "в[ао][тц]+с?[ау]п+|уот?сап+|вот?сап+|васап", "YouTube" to "ю ?[тд]ь?[юу][бп]|you tube|[уи]?т[уюи]б",
        "YouTube Music" to "(ю ?ть?[юу]б|youtube) (мьюзик|музыка|music)", "Instagram" to "инст[ао]гр?ам+|инст[ау]", "Facebook" to "ф[еэ]йсбу[кг]", "Messenger" to "мес+енджер", "Discord" to "дис?корд",
        "Steam" to "стим", "Chrome" to "хром|гугл хром", "Netflix" to "н[еэ]тфл[иэ]кс", "Claude" to "кло[дт]|клау[дт]|клоуд", "DeepSeek" to "дип ?си[кг]", "Kimi" to "кими", "Grok" to "грок", "Copilot" to "копилот",
        "Perplexity" to "перпл[еэ]ксити", "TikTok" to "тик ?ток", "Reddit" to "ред+ит", "Plex" to "пл[еэ]кс", "Kodi" to "коди", "Booking" to "букинг", "Uber" to "убер", "Bolt" to "болт", "Revolut" to "револю[тд]",
        "PayPal" to "п[еэ]й ?п[аеэ]?л+", "AliExpress" to "али ?экспрес+", "Amazon" to "амазон", "Apple Music" to "[эе]пл? (мьюзик|музыка|music)", "Google Maps" to "гугл (мапс|карты|maps)", "Google Photos" to "гугл (фото|фотки|photo)",
        "Google Drive" to "гугл (драйв|диск)", "Google Translate" to "гугл (переводчик|транслейт)", "Google Home" to "гугл хо[уа]м", "Google Keep" to "гугл кип", "Gmail" to "дж[иеэ]м[еэ](йл|ю)|гмейл", "MacroDroid" to "макро ?дроид", "Home Assistant" to "хо[уа]м ас+ист[еэа]нт|хас",
        "Zoom" to "зум", "Skype" to "скайп", "Twitter" to "твит+ер", "LinkedIn" to "линк[еи] ?д ?[иы]н", "Signal" to "сигнал", "GitHub" to "гит ?ха[бп]", "Spotify" to "сп[оа]тиф[аи]й?", "Pocket Casts" to "покет каст[сы]?",
        "Play Store" to "плей ?(маркет|стор)|гугл плей", "Google Play" to "плей ?(маркет|стор)|гугл плей", "Fitbit" to "фитбит", "Garmin Connect" to "гармин", "Shazam" to "шазам", "VLC" to "ви ?эл ?си", "Termux" to "термукс", "Tuya" to "туя", "Smart Life" to "смарт лайф",
        "Ryanair" to "ра[йи]ан ?[эе]йр?", "FlixBus" to "фликс ?бас", "Proton Mail" to "протон ме[ий]л", "Proton VPN" to "протон ви ?пи ?эн|протон vpn", "Proton Pass" to "протон пас+", "SmartTube" to "смарт ?ть?[юу]б", "Hearthstone" to "х[аеё]рт?стоун", "Clash Royale" to "кл[еэ]ш ро[яй]ал[ье]?")
        .map { (label, said) -> key(label) to Regex("($said)(?:[ауые]|ом)?") }

    /** The letters of an English word as it sounds in Russian: «steam» and «стим». */
    private fun sound(key: String) = key.replace("ee", "i").replace("ea", "i").replace("oo", "u").replace("ou", "u").replace("x", "ks").replace("q", "k").replace("th", "t").replace("igh", "ai").replace("tion", "shn")
        .replace("sh", "s").replace("ch", "k").replace('h', 'k').replace('z', 's').replace('d', 't').replace('b', 'p').replace('g', 'k').replace('v', 'f').replace('o', 'a').replace('e', 'i').replace(Regex("(.)\\1"), "$1")

    private fun apart(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) { val next = IntArray(b.length + 1); next[0] = i
            for (j in 1..b.length) next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            row = next }
        return row[b.length]
    }

    /** The place of the app in [labels]; null when there is none, or it is not clear which. */
    fun find(name: String, labels: List<String>): Int? {
        // «Google фото» may be called «Фото» or «Google Фото» on the phone.
        val google = Regex("(^| )(гугл|google) ")
        if (google.containsMatchIn(ModelAnswer.plain(name))) for (other in listOf("google ", "")) {
            val wanted = key(ModelAnswer.plain(name).replace(google, other))
            labels.indices.filter { key(labels[it]) == wanted }.singleOrNull()?.let { return it }
        }
        val said = key(name)
        if (said.length < 2) return null
        val keys = labels.map(::key)
        keys.indices.filter { keys[it] == said }.let { if (it.isNotEmpty()) return it.singleOrNull() }
        val plain = ModelAnswer.plain(name).replace("google", "гугл")
        for ((label, spoken) in aliases) if (spoken.matches(plain)) {
            keys.indices.filter { keys[it] == label }.let { if (it.isNotEmpty()) return it.singleOrNull() }
            keys.indices.filter { keys[it].startsWith(label) }.singleOrNull()?.let { return it }
        }
        // «Открой Home» may be any of several: only the one that begins so.
        if (said.length < 4) return null
        keys.indices.filter { keys[it].startsWith(said) }.let { if (it.isNotEmpty()) return it.singleOrNull() }
        // By its sound: near to one name, and clearly farther from every other.
        val heard = sound(said)
        if (heard.length < 5) return null
        val far = keys.map { apart(heard, sound(it)) }
        val best = far.indices.minByOrNull { far[it] } ?: return null
        val next = far.filterIndexed { i, _ -> i != best }.minOrNull() ?: Int.MAX_VALUE
        return best.takeIf { far[best] <= heard.length / 5 && next - far[best] >= 2 }
    }
}
