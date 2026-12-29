package com.davnozdu.openvision

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.json.JSONArray
import org.json.JSONObject

/** Catalogues of books by the OPDS standard. There are none of ours: the owner writes in the addresses of theirs. */
object Opds {
    data class Catalog(val address: String, val login: String = "", val password: String = "")
    data class Book(val title: String, val author: String, val url: String, val epub: Boolean, val catalog: Catalog)
    class Entry(val title: String, val author: String, val books: List<Link>, val more: String?)
    class Link(val url: String, val epub: Boolean)
    class Feed(val entries: List<Entry>, val search: String?, val description: String?)

    private const val FEED = 4 * 1024 * 1024
    private const val BOOK = 100 * 1024 * 1024

    fun list(json: String): List<Catalog> = runCatching { JSONArray(json).let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map { Catalog(it.getString("a"), it.optString("l"), it.optString("p")) } } }.getOrDefault(emptyList())
    fun json(all: List<Catalog>) = JSONArray().also { a -> all.forEach { a.put(JSONObject().put("a", it.address).put("l", it.login).put("p", it.password)) } }.toString()

    /** What is typed in: without a scheme it is https. Empty when it is no address. */
    fun address(typed: String): String {
        val said = typed.trim().replace(Regex("^opds://", RegexOption.IGNORE_CASE), "https://")
        if (said.isEmpty() || said.any { it.isWhitespace() }) return ""
        val whole = if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(said)) said else if ("://" in said) return "" else "https://$said"
        return try { if (URL(whole.replace(TERMS, "x")).host.isNullOrEmpty()) "" else whole } catch (_: java.net.MalformedURLException) { "" }
    }

    /** How a catalogue is asked: its address with «{searchTerms}». Throws with words for the owner. */
    fun template(catalog: Catalog): String {
        if (TERMS in catalog.address) return catalog.address
        val feed = feed(catalog, catalog.address)
        feed.search?.let { return it }
        val described = feed.description ?: throw IOException("Каталог открылся, но поиска по названию в нём нет")
        val root = parse(get(catalog, described, FEED))
        return all(root, "Url").filter { "atom+xml" in it.getAttribute("type") }.map { it.getAttribute("template") }.firstOrNull { TERMS in it }
            ?.let { join(described, it) } ?: throw IOException("Каталог открылся, но поиска по названию в нём нет")
    }

    /** The books that answer to [query], the best first. */
    fun find(catalog: Catalog, query: String, wanted: String = query): List<Book> {
        val found = mutableListOf<Book>()
        val seen = mutableSetOf<String>()
        var left = 8
        fun look(url: String, depth: Int) {
            if (left-- <= 0 || !seen.add(url)) return
            val feed = feed(catalog, url)
            for (e in feed.entries) e.books.minByOrNull { !it.epub }?.let { found += Book(e.title, e.author, it.url, it.epub, catalog) }
            // Some answer with shelves («by title», «by author»), or with a page for each book.
            if (depth < 2) feed.entries.filter { it.books.isEmpty() && it.more != null }
                .map { it to score(wanted, it.title + " " + it.author) }.filter { (e, s) -> s >= ENOUGH || SHELF.containsMatchIn(e.title) }
                .sortedByDescending { it.second }.take(3).forEach { (e, _) -> try { look(e.more!!, depth + 1) } catch (e: IOException) { if (found.isEmpty() && depth == 0) throw e } }
        }
        look(fill(template(catalog), query), 0)
        return rank(wanted, found)
    }

    fun rank(wanted: String, books: List<Book>) = books.map { it to score(wanted, it.title + " " + it.author) }.filter { it.second >= ENOUGH }
        // «Идиот» before «Комментарий к роману Идиот».
        .sortedWith(compareByDescending<Pair<Book, Double>> { it.second }.thenByDescending { score(it.first.title, wanted) }.thenBy { it.first.title.length })
        .map { it.first }.distinctBy { plain(it.title) + "|" + plain(it.author) }

    fun fill(template: String, query: String) = template.replace(TERMS, URLEncoder.encode(query, "UTF-8").replace("+", "%20")).replace(Regex("\\{[^}]*\\}"), "")

    /** The share of what was asked for that is in [name]; endings do not count. */
    fun score(asked: String, name: String): Double {
        val have = words(name).toMutableList()
        val all = words(asked)
        val length = all.sumOf { it.length }
        if (length == 0) return 0.0
        return all.sumOf { w -> val i = have.indexOfFirst { same(w, it) }; if (i < 0) 0 else { have.removeAt(i); w.length } }.toDouble() / length
    }

    private fun plain(s: String) = s.lowercase().replace('ё', 'е')
    private fun words(s: String) = Regex("[\\p{L}\\p{N}]+").findAll(plain(s)).map { it.value }.filter { it.length > 1 || it[0].isDigit() }.toList()
    private fun same(a: String, b: String): Boolean {
        if (a == b) return true
        val short = minOf(a.length, b.length)
        if (a[0].isDigit() || b[0].isDigit() || short < 3 || maxOf(a.length, b.length) - short > 3) return false
        val need = maxOf(3, short - if (short >= 7) 3 else if (short >= 5) 2 else 1)
        return a.take(need) == b.take(need)
    }

    fun feed(catalog: Catalog, url: String): Feed = read(get(catalog, url, FEED), url)

    fun read(body: ByteArray, base: String): Feed {
        val root = parse(body)
        if (root.localName != "feed") throw IOException("По этому адресу не каталог OPDS")
        var search: String? = null
        var description: String? = null
        for (l in kids(root, "link")) if (l.getAttribute("rel") == "search") {
            val href = l.getAttribute("href")
            if (TERMS in href) search = search ?: join(base, href) else if ("opensearchdescription" in l.getAttribute("type")) description = join(base, href)
        }
        val entries = kids(root, "entry").map { e ->
            val links = kids(e, "link")
            // Only what is given away: not what is sold or lent.
            val books = links.filter { it.getAttribute("rel").let { r -> r == ACQUIRE || r == "$ACQUIRE/open-access" } }.mapNotNull { l ->
                val type = l.getAttribute("type").lowercase()
                val epub = "epub" in type
                if (epub || "fb2" in type || "fictionbook" in type) Link(join(base, l.getAttribute("href")), epub) else null
            }
            val more = links.firstOrNull { "atom+xml" in it.getAttribute("type") && it.getAttribute("rel").let { r -> r.isEmpty() || r == "subsection" || r == "alternate" } }?.let { join(base, it.getAttribute("href")) }
            Entry(text(kids(e, "title")), kids(e, "author").joinToString(", ") { text(kids(it, "name")) }
                // Some have the author here.
                .ifEmpty { text(kids(e, "content")).takeIf { it.length <= 60 }.orEmpty() }, books, more)
        }
        return Feed(entries, search, description)
    }

    /** The book itself, checked: a page that asks to sign in is no book. Returns the file with the right ending. */
    fun download(book: Book, folder: File): File {
        val body = get(book.catalog, book.url, BOOK)
        val end = kind(body) ?: throw IOException("Каталог прислал не книгу")
        folder.mkdirs()
        return File(folder, name(book, end)).also { it.writeBytes(body) }
    }

    fun name(book: Book, end: String) = listOf(book.author.substringBefore(","), book.title).filter { it.isNotBlank() }.joinToString(" - ")
        .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim(' ', '.').take(90).trim().ifEmpty { "Книга" } + ".$end"

    fun kind(body: ByteArray): String? {
        if (body.size > 4 && body[0] == 'P'.code.toByte() && body[1] == 'K'.code.toByte()) {
            val names = try { ZipInputStream(ByteArrayInputStream(body)).use { z -> generateSequence { z.nextEntry }.take(3000).map { it.name }.toList() } } catch (_: IOException) { return null }
            return if ("META-INF/container.xml" in names) "epub" else if (names.count { it.endsWith(".fb2", true) } == 1) "fb2.zip" else null
        }
        return if ("<FictionBook" in String(body, 0, minOf(body.size, 2000), Charsets.ISO_8859_1)) "fb2" else null
    }

    private fun get(catalog: Catalog, address: String, limit: Int): ByteArray {
        var url = URL(address)
        val home = URL(catalog.address.replace(TERMS, "x"))
        repeat(6) {
            if (url.protocol != "https" && url.protocol != "http") throw IOException("Странный адрес в каталоге")
            val c = url.openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 10_000
                c.readTimeout = 25_000
                c.instanceFollowRedirects = false
                c.setRequestProperty("User-Agent", "Raya-Android")
                c.setRequestProperty("Accept", "application/atom+xml, application/epub+zip, */*")
                // The password is for the owner's catalogue and for nobody it points to.
                if (catalog.login.isNotEmpty() && url.protocol == home.protocol && url.host.equals(home.host, true) && port(url) == port(home))
                    c.setRequestProperty("Authorization", "Basic " + java.util.Base64.getEncoder().encodeToString("${catalog.login}:${catalog.password}".toByteArray()))
                when (val code = c.responseCode) {
                    in 300..399 -> { url = URL(url, c.getHeaderField("Location") ?: throw IOException("Каталог ответил $code")); return@repeat }
                    401, 403 -> throw IOException("Каталог не пускает: проверьте логин и пароль")
                    200 -> Unit
                    else -> throw IOException("Каталог ответил $code")
                }
                val out = java.io.ByteArrayOutputStream()
                c.inputStream.use { from ->
                    val part = ByteArray(32 * 1024)
                    while (true) { val n = from.read(part); if (n < 0) break; out.write(part, 0, n); if (out.size() > limit) throw IOException("Каталог прислал слишком большой файл") }
                }
                return out.toByteArray()
            } catch (_: java.net.UnknownHostException) { throw IOException("Каталог не найден: проверьте адрес и сеть")
            } catch (_: java.net.SocketTimeoutException) { throw IOException("Каталог не отвечает") } finally { c.disconnect() }
        }
        throw IOException("Каталог водит по кругу")
    }

    private fun port(u: URL) = if (u.port < 0) u.defaultPort else u.port

    private fun parse(body: ByteArray): Element = try {
        val f = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true; isExpandEntityReferences = false }
        for ((name, on) in listOf("http://xml.org/sax/features/external-general-entities" to false, "http://apache.org/xml/features/nonvalidating/load-external-dtd" to false)) try { f.setFeature(name, on) } catch (_: Exception) {}
        f.newDocumentBuilder().apply { setErrorHandler(null) }.parse(ByteArrayInputStream(body)).documentElement
    } catch (e: org.xml.sax.SAXException) { throw IOException("По этому адресу не каталог OPDS", e) }

    private fun kids(e: Element, name: String) = (0 until e.childNodes.length).map { e.childNodes.item(it) }.filter { it.nodeType == Node.ELEMENT_NODE && it.localName == name }.map { it as Element }
    private fun all(e: Element, name: String) = e.getElementsByTagNameNS("*", name).let { l -> (0 until l.length).map { l.item(it) as Element } }
    private fun text(e: List<Element>) = e.firstOrNull()?.textContent.orEmpty().replace(Regex("\\s+"), " ").trim()

    /** A template has braces, which no address may have. */
    private fun join(base: String, href: String): String {
        val safe = href.trim().replace("{", "%7B").replace("}", "%7D").replace(" ", "%20")
        return try { URI(base.replace("{", "%7B").replace("}", "%7D")).resolve(safe).toString() } catch (_: IllegalArgumentException) { URL(URL(base), href).toString() }.replace("%7B", "{").replace("%7D", "}")
    }

    private const val TERMS = "{searchTerms}"
    private const val ACQUIRE = "http://opds-spec.org/acquisition"
    private const val ENOUGH = .6
    private val SHELF = Regex("книг|назван|произведен|\\bbooks?\\b|\\btitles?\\b", RegexOption.IGNORE_CASE)
}
