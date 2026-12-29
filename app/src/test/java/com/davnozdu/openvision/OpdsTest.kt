package com.davnozdu.openvision

import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class OpdsTest {
    private val epub = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> for (n in listOf("mimetype", "META-INF/container.xml")) { z.putNextEntry(ZipEntry(n)); z.write(1); z.closeEntry() } } }.toByteArray()
    private fun entry(title: String, author: String, links: String) = "<entry><title>$title</title><author><name>$author</name></author>$links</entry>"
    private fun feed(inside: String) = "<?xml version='1.0' encoding='utf-8'?><feed xmlns='http://www.w3.org/2005/Atom'>$inside</feed>".toByteArray()
    private fun acquire(href: String, type: String = "application/epub+zip", rel: String = "http://opds-spec.org/acquisition") = "<link rel='$rel' type='$type' href='$href'/>"

    @Test fun aBookIsFoundAndDownloaded() {
        val asked = mutableListOf<String>()
        val strangers = mutableListOf<String?>()
        val other = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x -> strangers += x.requestHeaders.getFirst("Authorization"); x.sendResponseHeaders(200, epub.size.toLong()); x.responseBody.use { it.write(epub) } }; start() }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x ->
            asked += x.requestURI.toString()
            var code = 200
            val body = when {
                x.requestHeaders.getFirst("Authorization") != "Basic " + java.util.Base64.getEncoder().encodeToString("я:пароль".toByteArray()) -> { code = 401; ByteArray(0) }
                x.requestURI.path == "/opds" -> feed("<link rel='search' type='application/opensearchdescription+xml' href='osd.xml'/>")
                x.requestURI.path == "/osd.xml" -> "<OpenSearchDescription xmlns='http://a9.com/-/spec/opensearch/1.1/'><Url type='text/html' template='/html?q={searchTerms}'/><Url type='application/atom+xml' template='/find?q={searchTerms}&amp;p={startPage?}'/></OpenSearchDescription>".toByteArray()
                x.requestURI.path == "/find" -> feed(entry("Книги", "", "<link type='application/atom+xml;profile=opds-catalog' href='/books'/>") + entry("Авторы", "", "<link type='application/atom+xml' href='/authors'/>"))
                x.requestURI.path == "/books" -> feed(entry("О романе «Идиот»", "Критик", acquire("/x.epub")) + entry("Идиот", "Фёдор Достоевский", acquire("/i.fb2", "application/fb2+zip") + acquire("/away.epub")) +
                    entry("Идиот. Платно", "Достоевский", acquire("/buy", rel = "http://opds-spec.org/acquisition/buy")))
                x.requestURI.path == "/away.epub" -> { code = 302; x.responseHeaders.add("Location", "http://127.0.0.1:${other.address.port}/i.epub"); ByteArray(0) }
                x.requestURI.path == "/x.epub" -> "<html>Войдите</html>".toByteArray()
                else -> { code = 404; ByteArray(0) }
            }
            x.sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong()); if (body.isNotEmpty()) x.responseBody.use { it.write(body) } else x.close()
        }
        server.start()
        val folder = File(System.getProperty("java.io.tmpdir"), "opds${System.nanoTime()}")
        try {
            val mine = Opds.Catalog("http://127.0.0.1:${server.address.port}/opds", "я", "пароль")
            val found = Opds.find(mine, "идиота достоевского")
            assertEquals("Идиот", found.first().title)
            assertTrue(found.first().epub)
            assertTrue(found.none { "Платно" in it.title })
            assertTrue(asked.any { it.startsWith("/find?q=%D0%B8") && it.endsWith("&p=") })
            val file = Opds.download(found.first(), folder)
            assertEquals("Фёдор Достоевский - Идиот.epub", file.name)
            assertEquals("the password stays with its own catalogue", listOf<String?>(null), strangers)
            assertThrows(IOException::class.java) { Opds.download(Opds.Book("x", "", "http://127.0.0.1:${server.address.port}/x.epub", true, mine), folder) }
            assertThrows(IOException::class.java) { Opds.template(mine.copy(password = "нет")) }
        } finally { server.stop(0); other.stop(0); folder.deleteRecursively() }
    }

    @Test fun addressesAndNames() {
        assertEquals("https://books.local/opds", Opds.address(" books.local/opds "))
        assertEquals("http://192.168.1.5:8083/opds", Opds.address("http://192.168.1.5:8083/opds"))
        for (bad in listOf("", "мои книги", "ftp://a/b", "file:///sdcard")) assertEquals(bad, "", Opds.address(bad))
        assertEquals("http://a/s?q=%D1%8F%20%26&p=", Opds.fill("http://a/s?q={searchTerms}&p={startPage?}", "я &"))
        assertEquals(listOf(Opds.Catalog("https://a", "б", "в\"")), Opds.list(Opds.json(listOf(Opds.Catalog("https://a", "б", "в\"")))))
        assertEquals("А - Б В.epub", Opds.name(Opds.Book("Б/В", "А, Г", "", true, Opds.Catalog("")), "epub"))
        assertNull(Opds.kind("<html>".toByteArray()))
    }

    @Test fun endingsDoNotCount() {
        for ((asked, name) in listOf("анну каренину" to "Анна Каренина", "гранатовый браслет куприна" to "Гранатовый браслет Куприн А. И.", "щелкунчика" to "Щелкунчик и Мышиный король", "метро 2033" to "Метро 2033")) assertTrue(asked, Opds.score(asked, name) >= .6)
        for ((asked, name) in listOf("метро 2033" to "Метро 2034 роман", "война и мир" to "Каштанка", "дом" to "Домовой")) assertTrue(asked, Opds.score(asked, name) < .75)
    }
}
