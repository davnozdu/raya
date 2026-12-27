package com.davnozdu.openvision.tools

import com.davnozdu.openvision.llm.LlmClient
import com.davnozdu.openvision.llm.LlmException
import com.davnozdu.openvision.text.Bargain
import com.davnozdu.openvision.text.Market
import java.io.IOException
import org.json.JSONException
import org.json.JSONObject

/** The page of one thing on Zboží.cz: the usual price and the offers of the shops. Its search is closed to programs by its robots.txt and is
 * not used; the pages of things are open. */
object Zbozi {
    private const val SITE = "https://www.zbozi.cz"
    private val thing = Regex("https?://(?:www\\.)?zbozi\\.cz/vyrobek/([a-z0-9-]+)")

    /** The name in an address that a search has found. */
    fun named(url: String): String? = thing.find(url)?.groupValues?.get(1)

    /** Null when there is no such page, or nothing on it to go by. */
    suspend fun product(slug: String): Market? {
        if (slug.length < 3) return null
        return try {
            LlmClient.request("$SITE/vyrobek/$slug/", "text/html", null, { code, _ -> LlmException("Zboží ответило $code") }, connectMs = 3_000, readMs = 5_000, header = "Accept") { c ->
                page(c.inputStream.bufferedReader().use { it.readText() }, "$SITE/vyrobek/$slug/")
            }
        } catch (_: IOException) { null } catch (_: JSONException) { null }
    }

    fun page(html: String, url: String): Market? {
        val mark = html.indexOf("id=\"__NEXT_DATA__\"")
        if (mark < 0) return null
        val from = html.indexOf('>', mark) + 1
        val to = html.indexOf("</script>", from)
        if (from <= 0 || to < 0) return null
        val data = JSONObject(html.substring(from, to)).optJSONObject("props")?.optJSONObject("pageProps")?.optJSONObject("data") ?: return null
        val usual = data.optInt("medianPrice") / 100
        if (usual <= 0) return null
        val offers = data.optJSONObject("offers")
        val items = offers?.optJSONArray("items")
        // A case for the headphones is offered among the headphones.
        val best = (0 until (items?.length() ?: 0)).mapNotNull { items!!.optJSONObject(it) }.filter { it.optInt("price") / 100 >= usual * Bargain.CHEAPEST }.minByOrNull { it.optInt("price") }
        val low = best?.let { it.optInt("price") / 100 } ?: (data.optInt("minPrice") / 100).takeIf { it >= usual * Bargain.CHEAPEST }
        return Market(data.optString("name"), usual, low, best?.optJSONObject("shop")?.optString("name").orEmpty(), "Zboží.cz", url, offers?.optInt("offersCount") ?: 0)
    }
}
