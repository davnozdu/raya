package com.davnozdu.openvision.tools

import com.davnozdu.openvision.text.PageText
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.dankito.readability4j.Readability4J
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor

/** The text of an article by its link, found the way the reader view of Firefox does it. The page is taken apart on the phone, and nothing in it is carried out. */
object WebPage {
    private const val MOST_BYTES = 4 * 1024 * 1024
    private const val PATIENCE_NS = 25_000_000_000L
    private const val AGENT = "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Mobile Safari/537.36"
    private val links = Regex("https?://[^\\s<>\"]+", RegexOption.IGNORE_CASE)

    /** The link in [text] when there is little besides it: browsers share «Title https://…», but in a long text a link is only mentioned. */
    fun link(text: String): String? {
        val found = links.findAll(text).toList().singleOrNull()?.value?.trimEnd('.', ',', ';', '!', '»', ')') ?: return null
        return found.takeIf { text.length - found.length <= 300 && good(it) }
    }

    /** What the browser shows as its address: without «https://», or only the name of the site, which leads to no article. */
    fun address(shown: String): String? {
        val text = shown.trim()
        if (text.any { it.isWhitespace() || it == '…' }) return null
        val whole = if (text.startsWith("http://") || text.startsWith("https://")) text else "https://$text"
        return whole.takeIf { good(it) && '.' in URI(it).host && (URI(it).path.orEmpty().length > 1 || URI(it).query != null) }
    }

    /** Where a page is by the links in it, for a browser that shows only the site: a link to a place in the page itself, «#notes», has the whole address before that.
     * [shown]: the site, if it is known. Of several pages that are pointed into none is the one, unless most links say so. */
    fun own(links: List<String>, shown: String): String? {
        val site = shown.trim().removePrefix("https://").removePrefix("http://").substringBefore('/').removePrefix("www.")
        val pages = links.filter { '#' in it }.mapNotNull { address(it.substringBefore('#')) }.filter { site.isEmpty() || URI(it).host.removePrefix("www.") == site }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
        return pages.firstOrNull()?.takeIf { pages.size == 1 || it.value > pages[1].value }?.key
    }

    /** [article] is what [seen] on the screen is the beginning of, and not some other page. */
    fun same(seen: String, article: String): Boolean {
        fun bare(text: String) = text.lowercase().filter(Char::isLetterOrDigit)
        val lines = seen.lines().map(::bare).filter { it.length >= 30 }
        val whole = bare(article)
        return lines.isEmpty() || lines.any { it.take(60) in whole }
    }

    /** What was on the screen, or the article that it is the beginning of when it is too little to be all. [link]: where it was. */
    suspend fun whole(seen: String, link: String?): String {
        if (link == null || seen.length >= PageText.ENOUGH * 3) return seen
        val article = article(link)
        return if (article.length > seen.length && same(seen, article)) article else seen
    }

    private fun good(link: String) = try { URI(link).let { (it.scheme == "http" || it.scheme == "https") && !it.host.isNullOrEmpty() && it.userInfo == null } } catch (_: java.net.URISyntaxException) { false }

    suspend fun article(link: String): String = withContext(Dispatchers.IO) {
        val until = System.nanoTime() + PATIENCE_NS
        var url = URL(link)
        repeat(6) {
            ensureActive()
            if (!good(url.toString()) || !abroad(url.host)) throw IOException("not a page of the internet")
            val c = url.openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 7_000; c.readTimeout = 8_000
                c.setRequestProperty("User-Agent", AGENT)
                c.setRequestProperty("Accept", "text/html,application/xhtml+xml")
                val code = c.responseCode
                if (code in 301..303 || code == 307 || code == 308) {
                    url = URL(url, c.getHeaderField("Location") ?: throw IOException("nowhere to go"))
                    return@repeat
                }
                if (code !in 200..299) throw IOException("HTTP $code")
                if (c.contentType?.contains("html") != true) throw IOException("not a page: ${c.contentType}")
                val bytes = c.inputStream.use { input ->
                    val out = ByteArrayOutputStream(); val part = ByteArray(16_384)
                    while (true) {
                        ensureActive()
                        val n = input.read(part)
                        if (n < 0) break
                        out.write(part, 0, n)
                        if (out.size() > MOST_BYTES || System.nanoTime() > until) throw IOException("the page is too big or too slow")
                    }
                    out.toByteArray()
                }
                val charset = Regex("charset=[\"']?([\\w-]+)", RegexOption.IGNORE_CASE).find(c.contentType)?.groupValues?.get(1)
                return@withContext text(Jsoup.parse(bytes.inputStream(), charset, url.toString()).outerHtml(), url.toString())
            } finally { c.disconnect() }
        }
        throw IOException("sent from page to page")
    }

    /** A link from another app must not lead into the network at home. */
    private fun abroad(host: String) = InetAddress.getAllByName(host).none { it.isLoopbackAddress || it.isAnyLocalAddress || it.isLinkLocalAddress || it.isSiteLocalAddress || it.isMulticastAddress }

    fun text(html: String, url: String): String {
        val found = Readability4J(url, html).parse()
        val body = found.articleContent?.let(::plain).orEmpty()
        val title = found.title.orEmpty().trim()
        if (body.length < 80) throw IOException("no article there")
        return if (title.isEmpty() || body.startsWith(title)) body else "$title\n$body"
    }

    private val blocks = setOf("p", "div", "section", "article", "blockquote", "ul", "ol", "li", "h1", "h2", "h3", "h4", "h5", "h6", "pre", "table", "tr", "figure", "figcaption", "br", "hr")
    private val dumb = "script, style, noscript, nav, button, iframe, svg, sup.reference, .mw-editsection, .navbox, .reflist, [hidden], [aria-hidden=true]"

    private fun plain(root: Element): String {
        root.select(dumb).remove()
        val out = StringBuilder()
        NodeTraversor.traverse(object : NodeVisitor {
            override fun head(node: Node, depth: Int) { if (node is TextNode) out.append(node.text()) else if (node is Element && node.normalName() in blocks) out.append('\n') else if (node is Element && node.normalName() == "td") out.append(' ') }
            override fun tail(node: Node, depth: Int) { if (node is Element && node.normalName() in blocks) out.append('\n') }
        }, root)
        return out.lines().map { it.replace(Regex("[\\s\u00a0]+"), " ").trim() }.filter { it.isNotEmpty() }.joinToString("\n")
    }
}
