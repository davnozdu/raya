package com.davnozdu.openvision.translate

/** Everyday words of a Russian who lives abroad that the model takes for others: «перевёл 1500 крон» was «přeložil», a residence permit «trvalý pobyt»,
 * change «odevzdání». It is told of them before the text, and only when they are there: every line was tried with the model itself. */
object Glossary {
    private const val MONEY = "(?=.*(?:\\d ?(?:крон|евро|€|\\$|₽|руб|тыс|kč|czk|eur)|деньг|денег|сумм|оплат|счёт|счет|карту|аренд|залог|задат))"

    /** What stands in the text; then in Czech, English and German. Empty: there the model knows it. */
    private val LINES = """
перев[её]л$MONEY|poslal jsem|transferred|überwiesen
перевела$MONEY|poslala jsem|transferred|überwiesen
мы перевели$MONEY|poslali jsme|we transferred|wir haben überwiesen
перевели$MONEY|poslali|transferred|überwiesen
переведу$MONEY|pošlu|will transfer|überweise
перевед[её]м$MONEY|pošleme|will transfer|überweisen
переведите$MONEY|pošlete|transfer|überweisen Sie
переведи$MONEY|pošli|transfer|überweise
перевести$MONEY|poslat|transfer|überweisen
(?:скинь|кинь(?= (?:мне|нам|ссылк|фото|адрес|номер|геолокац|на)))|pošli|send|schick
(?:скиньте|киньте(?= (?:мне|нам|ссылк|фото|адрес|номер|геолокац|на)))|pošlete|send|schicken Sie
скину|pošlu|will send|schicke
скинул|poslal jsem|sent|geschickt
скинула|poslala jsem|sent|geschickt
вам(?: будет)? удобно|hodí se vám|does it suit you|passt es Ihnen
мне(?: будет)? удобно(?= (?:в|во|завтра|сегодня|после|утром|вечером|дн[её]м|к|с) )|hodí se mi|it suits me|es passt mir
тебе(?: будет)? удобно|hodí se ti|does it suit you|passt es dir
кв\.(?= ?\d)|byt|apt.|Wohnung
на больничном|na nemocenské|on sick leave|krankgeschrieben
(?:внж|вид на жительство|вида на жительство)|povolení k pobytu|residence permit|Aufenthaltserlaubnis
пмж|trvalý pobyt|permanent residence|Daueraufenthalt
прописк[ауие]|přihlášení k pobytu|registration of residence|Anmeldung des Wohnsitzes
домофон[ае]?|domácí zvonek|intercom|Klingelanlage
(?:в )?рассрочк[ауие]|na splátky|payment in instalments|Ratenzahlung
мастер[ау]?(?= (?:прид|при[её]д|приш|позвон|будет|починит|не ))|opravář|repairman|Handwerker
записать(?:ся)?(?: меня)?(?= к (?:врачу|доктору|стоматологу|зубному|парикмахеру|мастеру))|objednat se|make an appointment|einen Termin machen
задержусь на|zpozdím se o|will be late by|
задержимся на|zpozdíme se o|will be late by|
задержится на|zpozdí se o|will be late by|
полчаса|||eine halbe Stunde
на связи|k zastižení|available|erreichbar
не дозвонился|se nedovolal|could not get through by phone|telefonisch nicht erreichen
не дозвонил(?:ась|ись)||could not get through by phone|telefonisch nicht erreichen
съезжа(?:ю|ем|ет)|vystěhovat se|move out|ausziehen
сдач[ауи](?= не нужна|$|[ ,.?!]*(?:с|у|нет|есть|остав))|drobné nazpět|change|Wechselgeld
чек[аи]?|účtenka|receipt|Kassenbon
коммуналк[ауие]|poplatky za energie a služby|utilities|Nebenkosten
созвонимся|zavoláme si|let's have a call|telefonieren wir
договорились|domluveno|it's a deal|abgemacht
""".trim().lines().map { line -> line.split('|').let { cells -> Regex("(?<![а-яё])(?:" + cells.dropLast(3).joinToString("|") + ")(?![а-яё])") to cells.takeLast(3) } }

    /** What is said to the model before its task; empty: nothing. */
    fun hint(text: String, to: Lang): String {
        val at = when (to) { Lang.CS -> 0; Lang.EN -> 1; Lang.DE -> 2; else -> return "" }
        val low = text.lowercase()
        val found = LINES.mapNotNull { (word, said) -> said[at].takeIf { it.isNotEmpty() }?.let { word.find(low) }?.let { "${it.value} → ${said[at]}" } }.take(MOST)
        return if (found.isEmpty()) "" else "Refer to the translation below:\n${found.joinToString("\n")}\n\n"
    }

    private const val MOST = 6
}
