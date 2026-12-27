package com.davnozdu.openvision.text

import java.time.LocalDateTime
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import org.json.JSONObject

/** What one may look for on a walk. [filters]: how the map names it; [near] and [far]: metres, the second when there is hardly anything nearer. */
enum class Want(val title: String, cue: String, val filters: List<String>, val near: Int = 500, val far: Int = 2500) {
    FOOD("Где поесть", "ресторан|кафе|(^| )бар( |$)|пивн|поесть|покушать|перекус|пообед|поужин|позавтрак|кофе|еда |закусочн|столов", listOf("[amenity~\"^(restaurant|cafe|pub|bar|biergarten|fast_food|ice_cream)$\"][name]"), 350, 2000),
    PHARMACY("Аптеки", "аптек", listOf("[amenity=pharmacy]")),
    GROCERY("Продукты", "магазин|продукт|супермаркет|булочн", listOf("[shop~\"^(supermarket|convenience|bakery)$\"]")),
    CASH("Банкоматы", "банкомат|снять (деньг|налич)", listOf("[amenity=atm]")),
    TOILET("Туалеты", "туалет", listOf("[amenity=toilets]")),
    STOP("Транспорт", "остановк|метро|вокзал|станци|трамва", listOf("[railway~\"^(station|halt|tram_stop|subway_entrance)$\"][name]", "[highway=bus_stop][name]")),
    /** What one stands in or in front of; nobody asks for it, it only helps to guess the place. */
    HERE("Где я", "(?!)", listOf("[shop][name]", "[tourism~\"^(museum|gallery|attraction)$\"][name]", "[historic~\"^(castle|palace|monastery|ruins|fort|archaeological_site)$\"][name]", "[amenity~\"^(restaurant|cafe|pub|marketplace)$\"][name]"), 60, 60),
    SIGHTS("Куда сходить", "достопримечат|посмотр|интересн|сходить|посетить|зайти|погуля|музе|замок|замк|дворец|развалин|памятник", listOf(
        "[tourism~\"^(attraction|museum|gallery|viewpoint|artwork|zoo|aquarium|theme_park)$\"][name]", "[historic][historic!~\"^(boundary_stone|milestone|wayside_cross|wayside_shrine)$\"][name]",
        "[amenity~\"^(theatre|place_of_worship)$\"][name][wikidata]", "[leisure~\"^(park|garden)$\"][name]"), 700, 3000);

    private val cue = Regex(cue)

    companion object {
        /** [phrase] as [ModelAnswer.plain] gives it. */
        fun of(phrase: String) = entries.firstOrNull { it.cue.containsMatchIn(phrase) }
        /** What there are buttons for. */
        val asked get() = entries.filter { it != HERE }.sortedBy { it != SIGHTS }
        fun named(name: String) = entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: SIGHTS
    }
}

/** A place on the map. [item]: its number in Wikidata, by which the map and Wikipedia mean the same; [weight]: how much it is worth a visit;
 * [wiki]: its page, as «ru:Пражские куранты». */
data class Site(val name: String, val kind: String, val lat: Double, val lon: Double, val hours: String = "", val about: String = "", val weight: Int = 0, val item: String = "", val address: String = "", val wiki: String = "")

/** What is near a point: the map of OpenStreetMap with its opening hours, and the pages of Wikipedia that belong to it. */
data class Around(val lat: Double, val lon: Double, val sites: List<Site>, val pages: List<Site> = emptyList()) {
    private fun metres(s: Site) = metres(lat, lon, s.lat, s.lon)

    /** [facing]: where the camera looks, in degrees from the north; null when nobody knows. */
    private fun way(s: Site, facing: Float?): String {
        val to = bearing(lat, lon, s.lat, s.lon)
        if (metres(s) < 15) return "прямо здесь"
        val far = metres(s).let { if (it < 1000) "${(it / 10.0).roundToInt() * 10} м" else "%.1f км".format(it / 1000.0).replace('.', ',') }
        if (facing == null) return "$far на ${WINDS[((to + 22.5) / 45).toInt() % 8]}"
        val turn = ((to - facing) % 360 + 540) % 360 - 180
        return "$far " + when { abs(turn) <= 30 -> "впереди"; abs(turn) <= 75 -> if (turn > 0) "впереди справа" else "впереди слева"; abs(turn) <= 120 -> if (turn > 0) "справа" else "слева"; else -> "сзади" }
    }

    private fun open(s: Site, now: LocalDateTime) = if (s.hours.isEmpty()) "" else Hours.now(s.hours, now) ?: "часы: ${s.hours.take(60)}"

    /** «Музей в Праге» says that it is a museum. */
    private fun what(s: Site, about: String) = if (about.isEmpty() || s.kind.take(4) in about.lowercase()) about.ifEmpty { s.kind } else "${s.kind}, $about"

    /** For the AI, with all that is known. */
    fun told(facing: Float?, now: LocalDateTime, most: Int = 16): String {
        fun line(s: Site) = "- " + listOf(s.name + " (${what(s, s.about)})", way(s, facing), open(s, now), s.address).filter { it.isNotEmpty() }.joinToString("; ")
        val known = sites.mapNotNull { it.item.ifEmpty { null } }.toSet()
        val more = pages.filter { it.item !in known && metres(it) < 300 }.sortedBy(::metres).take(6)
        return (sites.take(most) + more).joinToString("\n", transform = ::line)
    }

    /** What the camera may be looking at, and has a page of its own: the near ones, and rather those ahead. */
    fun candidates(facing: Float?, most: Int = 6): List<Site> = (sites + pages).filter { it.wiki.isNotEmpty() && metres(it) < 500 }.distinctBy { it.item.ifEmpty { it.name } }.sortedBy { s ->
        val turn = if (facing == null) 0.0 else abs(((bearing(lat, lon, s.lat, s.lon) - facing) % 360 + 540) % 360 - 180)
        (metres(s) + 20) * (if (turn > 75) 3 else 1)
    }.take(most)

    /** The place that the nearest thing on the map speaks for, when it is really near. */
    fun place(): Mode? = sites.minByOrNull(::metres)?.takeIf { metres(it) < 35 }?.let { s -> when (s.kind) {
        "магазин", "супермаркет", "магазин у дома", "булочная" -> Mode.SHOP
        "рынок" -> Mode.FLEA
        "музей", "галерея", "замок", "дворец", "монастырь" -> Mode.MUSEUM
        "развалины", "раскопки", "крепость", "достопримечательность" -> Mode.WALK
        "ресторан", "кафе", "пивная" -> Mode.MENU
        else -> null
    } }

    /** For the screen: a touch on the name shows the way on foot. */
    fun shown(facing: Float?, now: LocalDateTime, most: Int = 12) = sites.take(most).joinToString("\n") { s ->
        "• [${s.name.replace(Regex("[\\[\\]]"), "")}](https://www.google.com/maps/dir/?api=1&travelmode=walking&destination=${s.lat},${s.lon}): " +
            listOf(what(s, s.about.takeIf { a -> a.any { it in 'а'..'я' } }.orEmpty()), way(s, facing), open(s, now)).filter { it.isNotEmpty() }.joinToString(", ")
    }

    companion object {
        private val WINDS = listOf("север", "северо-восток", "восток", "юго-восток", "юг", "юго-запад", "запад", "северо-запад")
        /** What the map calls it, in Russian, and how much it draws one there. */
        private val KINDS = mapOf("castle" to ("замок" to 9), "palace" to ("дворец" to 9), "monastery" to ("монастырь" to 7), "museum" to ("музей" to 7), "ruins" to ("развалины" to 7), "archaeological_site" to ("раскопки" to 6),
            "attraction" to ("достопримечательность" to 6), "viewpoint" to ("смотровая площадка" to 6), "gallery" to ("галерея" to 5), "zoo" to ("зоопарк" to 6), "aquarium" to ("аквариум" to 5), "theme_park" to ("парк развлечений" to 5),
            "city_gate" to ("городские ворота" to 5), "fort" to ("крепость" to 7), "tower" to ("башня" to 5), "church" to ("церковь" to 4), "place_of_worship" to ("храм" to 4), "monument" to ("памятник" to 4), "theatre" to ("театр" to 3),
            "park" to ("парк" to 3), "garden" to ("сад" to 3), "building" to ("историческое здание" to 2), "manor" to ("усадьба" to 5), "memorial" to ("памятный знак" to 1), "artwork" to ("скульптура" to 1),
            "restaurant" to ("ресторан" to 0), "cafe" to ("кафе" to 0), "pub" to ("пивная" to 0), "bar" to ("бар" to 0), "biergarten" to ("пивной сад" to 0), "fast_food" to ("закусочная" to 0), "ice_cream" to ("мороженое" to 0),
            "pharmacy" to ("аптека" to 0), "supermarket" to ("супермаркет" to 0), "convenience" to ("магазин у дома" to 0), "bakery" to ("булочная" to 0), "atm" to ("банкомат" to 0), "toilets" to ("туалет" to 0),
            "marketplace" to ("рынок" to 0), "station" to ("станция" to 0), "halt" to ("платформа" to 0), "tram_stop" to ("трамвай" to 0), "subway_entrance" to ("метро" to 0), "bus_stop" to ("автобус" to 0))

        private val CUISINES = mapOf("czech" to "чешская кухня", "regional" to "местная кухня", "local" to "местная кухня", "slovak" to "словацкая кухня", "german" to "немецкая кухня", "austrian" to "австрийская кухня", "polish" to "польская кухня",
            "ukrainian" to "украинская кухня", "russian" to "русская кухня", "georgian" to "грузинская кухня", "italian" to "итальянская кухня", "pizza" to "пицца", "pasta" to "паста", "french" to "французская кухня", "spanish" to "испанская кухня",
            "greek" to "греческая кухня", "turkish" to "турецкая кухня", "kebab" to "кебаб", "arab" to "арабская кухня", "lebanese" to "ливанская кухня", "indian" to "индийская кухня", "nepalese" to "непальская кухня", "chinese" to "китайская кухня",
            "vietnamese" to "вьетнамская кухня", "thai" to "тайская кухня", "japanese" to "японская кухня", "sushi" to "суши", "ramen" to "рамен", "korean" to "корейская кухня", "asian" to "азиатская кухня", "mexican" to "мексиканская кухня",
            "american" to "американская кухня", "burger" to "бургеры", "steak_house" to "стейки", "barbecue" to "мясо на гриле", "grill" to "гриль", "chicken" to "курица", "fish" to "рыба", "seafood" to "морепродукты", "sandwich" to "сэндвичи", "salad" to "салаты",
            "soup" to "супы", "vegetarian" to "вегетарианское", "vegan" to "веганское", "international" to "разная кухня", "breakfast" to "завтраки", "coffee_shop" to "кофейня", "coffee" to "кофе", "tea" to "чай", "cake" to "торты", "dessert" to "десерты",
            "pastry" to "выпечка", "ice_cream" to "мороженое", "wine" to "вино", "beer" to "пиво", "bistro" to "бистро", "dutch" to "голландская кухня", "hungarian" to "венгерская кухня", "mediterranean" to "средиземноморская кухня")

        /** The question to the map, in its own language. */
        fun query(want: Want, lat: Double, lon: Double, radius: Int) = "[out:json][timeout:8];(" + want.filters.joinToString("") { "nwr(around:$radius,$lat,$lon)$it;" } + ");out tags center 400;"

        fun ofMap(json: JSONObject): List<Site> = json.optJSONArray("elements").let { all -> (0 until (all?.length() ?: 0)).mapNotNull { all!!.optJSONObject(it) } }.mapNotNull { e ->
            val tags = e.optJSONObject("tags") ?: return@mapNotNull null
            val at = if (e.has("lat")) e else e.optJSONObject("center") ?: return@mapNotNull null
            val raw = listOf("historic", "tourism", "amenity", "shop", "leisure", "railway", "highway").map { tags.optString(it) }.filter { it in KINDS }.maxByOrNull { KINDS.getValue(it).second }
            val (kind, weight) = KINDS[raw] ?: if (tags.has("shop")) "магазин" to 0 else "историческое место" to 1
            val item = tags.optString("wikidata")
            Site(tags.optString("name:ru").ifEmpty { tags.optString("name") }.ifEmpty { tags.optString("operator") }.ifEmpty { kind }, kind, at.optDouble("lat"), at.optDouble("lon"), tags.optString("opening_hours"),
                tags.optString("cuisine").split(';').mapNotNull { CUISINES[it.trim()] }.distinct().take(3).joinToString(", "), weight + if (item.isEmpty()) 0 else 3, item, listOf(tags.optString("addr:street"), tags.optString("addr:housenumber")).filter { it.isNotEmpty() }.joinToString(" "), tags.optString("wikipedia"))
        }

        fun ofWiki(json: JSONObject, language: String): List<Site> = json.optJSONObject("query")?.optJSONArray("pages").let { all -> (0 until (all?.length() ?: 0)).mapNotNull { all!!.optJSONObject(it) } }.mapNotNull { p ->
            val at = p.optJSONArray("coordinates")?.optJSONObject(0) ?: return@mapNotNull null
            Site(p.optString("title"), "есть в Википедии", at.optDouble("lat"), at.optDouble("lon"), about = p.optString("description"), weight = minOf(10, p.optInt("length") / 5000), item = p.optJSONObject("pageprops")?.optString("wikibase_item").orEmpty(), wiki = "$language:${p.optString("title")}")
        }

        /** [wikis]: the Russian one first, its names are the ones that are read out. */
        fun of(want: Want, lat: Double, lon: Double, now: LocalDateTime, map: List<Site>, wikis: List<List<Site>> = emptyList()): Around {
            val pages = wikis.flatten().distinctBy { it.item.ifEmpty { it.name } }
            val byItem = pages.filter { it.item.isNotEmpty() }.associateBy { it.item }
            val russian = wikis.firstOrNull().orEmpty().mapTo(mutableSetOf()) { it.item }
            val sites = map.map { s -> byItem[s.item]?.let { p -> s.copy(name = if (p.item in russian) p.name else s.name, about = p.about.ifEmpty { s.about }, weight = s.weight + p.weight, wiki = p.wiki) } ?: s }
                .ifEmpty { if (want == Want.SIGHTS) pages else emptyList() }
            fun far(s: Site) = metres(lat, lon, s.lat, s.lon)
            val sorted = if (want == Want.SIGHTS) sites.sortedByDescending { it.weight / (1 + far(it) / 400.0) }
                else sites.sortedBy { far(it) + if (it.hours.isNotEmpty() && Hours.now(it.hours, now)?.startsWith("открыто") == false) 5000 else 0 }
            // One and the same is drawn on the map several times: the building, its gate, its name.
            val once = when (want) { Want.SIGHTS -> sorted.distinctBy { it.item.ifEmpty { it.name } }.distinctBy { it.name }; Want.STOP -> sorted.distinctBy { it.name }; else -> sorted }
            return Around(lat, lon, once, pages)
        }

        fun metres(lat: Double, lon: Double, toLat: Double, toLon: Double) = hypot((toLat - lat) * 111_320, (toLon - lon) * 111_320 * cos(lat * PI / 180))
        fun bearing(lat: Double, lon: Double, toLat: Double, toLon: Double) = (atan2((toLon - lon) * cos(lat * PI / 180), toLat - lat) * 180 / PI + 360) % 360
    }
}
