package com.davnozdu.openvision.tools

import android.util.Log
import com.davnozdu.openvision.Settings
import com.davnozdu.openvision.llm.LlmClient
import com.davnozdu.openvision.llm.LlmException
import com.davnozdu.openvision.text.Bargain
import com.davnozdu.openvision.text.Land
import com.davnozdu.openvision.text.Market
import java.io.IOException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** What a thing with an exact name costs in the shops of a country. In Czechia the page of Zboží.cz under that very name and a search on the
 * price sites go at the same time, and the first that finds something is taken. Google is asked only when they know nothing. */
class Prices(private val settings: Settings) {
    suspend fun of(name: String, land: Land): Market? = coroutineScope {
        val found = Channel<Market?>(2)
        launch { found.send(if (land.code == "CZ") Zbozi.product(Bargain.slug(name)) else null) }
        launch { found.send(withTimeoutOrNull(SEARCH_MS) { bySites(name, land) }) }
        val first = found.receive() ?: found.receive()
        coroutineContext.cancelChildren()
        first ?: withTimeoutOrNull(SEARCH_MS) { byGoogle(name, land) }
    }

    private suspend fun bySites(name: String, land: Land): Market? {
        val model = settings.seeker(land.shops) ?: return null
        val asked = listOf(LlmClient.message("system", order(land) + if (land.shops.isEmpty()) "" else " Ищи только на ${land.shops.joinToString(", ")}."), LlmClient.message("user", name))
        val answer = try { model.reply(asked, SEARCH) {}.content } catch (e: IOException) { Log.i(TAG, "no search: ${e.message}"); return null } catch (e: JSONException) { Log.i(TAG, "no search", e); return null }
        val market = Bargain.market(name, land.shops.joinToString(", ").ifEmpty { "поиск ChatGPT" }, answer)
        // The page itself is newer than what a search remembers of it.
        val live = Zbozi.named(answer)?.let { Zbozi.product(it) }
        if (market == null) Log.i(TAG, "the search found nothing")
        return live ?: market
    }

    private suspend fun byGoogle(name: String, land: Land): Market? {
        if (!settings.googleThere) return null
        return try {
            val found = GoogleSearch.ask(settings.googleKey, order(land), emptyList(), name) {}
            settings.health.well(Settings.GOOGLE)
            Bargain.market(name, "Google", found.text)?.let { m -> if (m.url.isNotEmpty()) m else m.copy(url = found.sources.firstOrNull()?.second.orEmpty()) }
        } catch (e: IOException) {
            Log.i(TAG, "Google did not look it up: ${e.message}")
            if (e is LlmException) settings.health.ill(Settings.GOOGLE, 60 * 60_000L, e.message.orEmpty())
            null
        }
    }

    companion object {
        private const val TAG = "Prices"
        private const val SEARCH_MS = 12_000L
        /** ChatGPT looks things up by itself where a search is among the tools. */
        val SEARCH: JSONArray get() = JSONArray().put(JSONObject().put("type", "function").put("function", JSONObject().put("name", "web_search")))
        private fun order(land: Land) = "Найди в интернете нынешнюю цену этого товара в местных магазинах. ${land.told} Ищи на местном языке. Ответь одной строкой, без пояснений и ссылок-сносок, части через знак |: " +
            "обычная цена | самая низкая цена | магазин с самой низкой ценой | адрес страницы товара. Цены: только числа, в местной валюте, только найденные сейчас, " +
            "за новый товар и именно за него, а не за чехол, деталь или другую модель. Чего не нашлось, вместо того поставь «-»."
    }
}
