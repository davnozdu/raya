package com.davnozdu.openvision.text

/** A kind of money. Prices are counted in hundredths everywhere: in euros the cents matter. [cents]: how they are called, null where nobody
 * uses them any more. [after] and [before]: how it is written behind a number and in front of it. */
data class Money(val code: String, val title: String, private val one: String, private val few: String, private val many: String,
    private val cents: String? = null, private val after: String = code, private val before: String? = null) {

    fun say(n: Int): String {
        if (cents == null || n >= 10_000 || n % 100 == 0) return whole((n + 50) / 100)
        return if (n < 100) "$n $cents" else "${whole(n / 100)} ${n % 100}"
    }

    /** «от 300 до 800 крон». */
    fun range(low: Int, high: Int) = if (low == high) "примерно ${say(low)}" else if (cents != null && low < 10_000 && (low % 100 != 0 || high % 100 != 0)) "от ${say(low)} до ${say(high)}"
        else "от ${(low + 50) / 100} до ${((high + 50) / 100).let { "$it ${if (it % 10 == 1 && it % 100 != 11) few else many}" }}"

    private fun whole(n: Int) = "$n " + when {
        n % 100 in 11..14 -> many
        n % 10 == 1 -> one
        n % 10 in 2..4 -> few
        else -> many
    }

    private val tag by lazy {
        val behind = "$NUMBER\\s{0,2}(?:$after|[.,][-–]{1,2})"
        Regex("(?<![\\d.,])(?:$behind${if (before == null) "" else "|(?:$before)\\s?$NUMBER"})$NOT_BY_WEIGHT", RegexOption.IGNORE_CASE)
    }

    fun isTag(text: String) = tag.containsMatchIn(text)

    /** The price that stands on a tag; null when there is none, or several and it is not clear which. A price for a kilogram does not count. */
    fun tag(text: String): Int? = tag.findAll(text).mapNotNull { m -> m.groupValues.drop(1).chunked(2).firstOrNull { it[0].isNotEmpty() }?.let { amount(it[0], it[1]) } }.distinct().singleOrNull()

    companion object {
        /** «1 299», «1.299,50», «44,90»; taken whole or not at all. */
        private const val NUMBER = "(?>(\\d{1,3}(?:[ \\u00a0\\u202f.,']\\d{3})+(?!\\d)|\\d{1,8})(?:[.,](\\d{2})(?!\\d))?)"
        private val number = Regex(NUMBER)
        /** «44,90 Kč/kg» is no price of the thing, «44,90 Kč/ks» is one: for a piece. */
        private const val NOT_BY_WEIGHT = "(?!\\p{L}|\\s*/(?!ks|kus|szt|stk|stck|stück|pc))"

        private fun amount(whole: String, part: String): Int? = ((whole.filter(Char::isDigit).toLongOrNull() ?: return null) * 100 + (part.toIntOrNull() ?: 0)).takeIf { it in 1..Int.MAX_VALUE }?.toInt()

        /** The numbers of a text as amounts of money: «5 455 Kč», «44,90», «300-800». */
        fun amounts(text: String): List<Int> = number.findAll(text).mapNotNull { amount(it.groupValues[1], it.groupValues[2]) }.toList()

        private val EURO = Money("EUR", "евро", "евро", "евро", "евро", "центов", "€|EUR|euro?", "€|EUR")
        private val KNOWN = listOf(EURO,
            Money("CZK", "чешские кроны", "крона", "кроны", "крон", null, "Kč|Kc|CZK"),
            Money("PLN", "польские злотые", "злотый", "злотых", "злотых", "грошей", "zł|zl|PLN"),
            Money("HUF", "венгерские форинты", "форинт", "форинта", "форинтов", null, "Ft|HUF"),
            Money("UAH", "украинские гривны", "гривна", "гривны", "гривен", null, "грн|₴|UAH"),
            Money("GBP", "британские фунты", "фунт", "фунта", "фунтов", "пенсов", "£|GBP", "£|GBP"),
            Money("CHF", "швейцарские франки", "франк", "франка", "франков", "сантимов", "CHF|Fr\\.?", "CHF|Fr\\.?"),
            Money("SEK", "шведские кроны", "крона", "кроны", "крон", null, "kr|SEK|:-"),
            Money("DKK", "датские кроны", "крона", "кроны", "крон", null, "kr|DKK"),
            Money("NOK", "норвежские кроны", "крона", "кроны", "крон", null, "kr|NOK"),
            Money("RON", "румынские леи", "лей", "лея", "леев", "баней", "lei|RON"),
            Money("TRY", "турецкие лиры", "лира", "лиры", "лир", null, "TL|₺|TRY", "₺"),
            Money("RSD", "сербские динары", "динар", "динара", "динаров", null, "din|RSD|дин"),
            Money("USD", "доллары", "доллар", "доллара", "долларов", "центов", "\\$|USD", "\\$|USD"))

        fun of(code: String) = KNOWN.firstOrNull { it.code == code } ?: Money(code, code, code, code, code)
    }
}

/** The country one is in, as far as prices go: [shops] compare the prices of shops, on [used] such things are sold second-hand or by auction. */
data class Land(val code: String, val name: String, val language: String, val money: Money, val shops: List<String> = emptyList(), val used: List<String> = emptyList()) {
    /** For the orders of the AI. */
    val told get() = "Страна: $name. Язык там: $language. Цены называй в валюте: ${money.title}."

    /** The Wikipedia that knows the small places here. */
    val wiki get() = WIKIS[code] ?: "en"

    companion object {
        private val WIKIS = mapOf("CZ" to "cs", "SK" to "sk", "DE" to "de", "AT" to "de", "CH" to "de", "PL" to "pl", "NL" to "nl", "BE" to "nl", "HU" to "hu", "UA" to "uk", "FR" to "fr", "IT" to "it", "ES" to "es",
            "PT" to "pt", "RO" to "ro", "BG" to "bg", "HR" to "hr", "SI" to "sl", "GR" to "el", "TR" to "tr", "SE" to "sv", "DK" to "da", "NO" to "no", "FI" to "fi")

        private fun land(code: String, name: String, language: String, money: String, shops: String, used: String = "") =
            Land(code, name, language, Money.of(money), shops.split(' ').filter { it.isNotEmpty() }, used.split(' ').filter { it.isNotEmpty() })

        /** Looked at on 2026-12-27: all of these sites are there. Another country is looked up without a list. */
        private val KNOWN = listOf(
            land("CZ", "Чехия", "чешский", "CZK", "zbozi.cz heureka.cz", "aukro.cz livebid.cz bazos.cz sbazar.cz"),
            land("SK", "Словакия", "словацкий", "EUR", "heureka.sk pricemania.sk", "aukro.sk bazos.sk"),
            land("DE", "Германия", "немецкий", "EUR", "idealo.de geizhals.de billiger.de", "kleinanzeigen.de ebay.de"),
            land("AT", "Австрия", "немецкий", "EUR", "geizhals.at idealo.at", "willhaben.at dorotheum.com"),
            land("CH", "Швейцария", "немецкий, французский и итальянский", "CHF", "toppreise.ch", "ricardo.ch"),
            land("PL", "Польша", "польский", "PLN", "ceneo.pl skapiec.pl", "allegro.pl olx.pl"),
            land("NL", "Нидерланды", "нидерландский", "EUR", "tweakers.net kieskeurig.nl", "marktplaats.nl catawiki.com"),
            land("BE", "Бельгия", "нидерландский и французский", "EUR", "vergelijk.be", "catawiki.com"),
            land("HU", "Венгрия", "венгерский", "HUF", "arukereso.hu", "vatera.hu jofogas.hu"),
            land("UA", "Украина", "украинский", "UAH", "hotline.ua", "olx.ua violity.com"),
            land("GB", "Великобритания", "английский", "GBP", "pricespy.co.uk idealo.co.uk", "ebay.co.uk the-saleroom.com"),
            land("FR", "Франция", "французский", "EUR", "idealo.fr ledenicheur.fr", "leboncoin.fr interencheres.com"),
            land("IT", "Италия", "итальянский", "EUR", "idealo.it trovaprezzi.it", "subito.it"),
            land("ES", "Испания", "испанский", "EUR", "idealo.es", "todocoleccion.net wallapop.com"),
            land("PT", "Португалия", "португальский", "EUR", "kuantokusta.pt"),
            land("RO", "Румыния", "румынский", "RON", "compari.ro"),
            land("BG", "Болгария", "болгарский", "EUR", "pazaruvaj.com"),
            land("HR", "Хорватия", "хорватский", "EUR", "nabava.net"),
            land("SI", "Словения", "словенский", "EUR", "ceneje.si"),
            land("GR", "Греция", "греческий", "EUR", "skroutz.gr"),
            land("TR", "Турция", "турецкий", "TRY", "akakce.com"),
            land("SE", "Швеция", "шведский", "SEK", "prisjakt.nu", "tradera.com"),
            land("DK", "Дания", "датский", "DKK", "pricerunner.dk", "dba.dk"),
            land("NO", "Норвегия", "норвежский", "NOK", "prisjakt.no", "finn.no"),
            land("FI", "Финляндия", "финский", "EUR", "hintaopas.fi", "tori.fi"))

        fun of(code: String): Land? = KNOWN.firstOrNull { it.code == code.uppercase() }
        val HOME = KNOWN.first()
    }
}
