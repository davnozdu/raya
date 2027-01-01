package com.davnozdu.openvision

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.util.Log
import com.davnozdu.openvision.llm.LlmClient
import com.davnozdu.openvision.translate.Lang
import com.davnozdu.openvision.translate.Translator
import com.davnozdu.openvision.translate.TranslatorModel
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException
import org.json.JSONObject

/** What «Тамада» may ask of her: her AI, her translator and the microphone for the time of a party, see docs/party-bridge.md.
 * Nobody else is let in, for an answer of the AI may cost the owner money. */
class PartyProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val app = context
        val answer = if (app == null || !PartyHost.isIt(app, Binder.getCallingUid())) no("not_allowed") else try {
            answer(app, method, JSONObject(arg.orEmpty().ifBlank { "{}" }))
        } catch (e: JSONException) { Log.w(TAG, method, e); no("bad_request")
        } catch (e: IOException) { Log.w(TAG, method, e); no("failed").put("message", e.message.orEmpty())
        } catch (e: RuntimeException) { Log.e(TAG, method, e); no("failed") }
        return Bundle().apply { putString("json", answer.toString()) }
    }

    private fun answer(app: Context, method: String, asked: JSONObject): JSONObject = when (method) {
        "info" -> yes().put("version", 1).put("ai", ai(Settings(app))).put("translator", TranslatorModel.here(app)).put("languages", Lang.entries.joinToString(",") { it.code })
        "ask" -> {
            val user = asked.optString("user").trim()
            val settings = Settings(app)
            if (user.isEmpty() || user.length > MOST) no("bad_request") else if (ai(settings).isEmpty()) no("no_ai") else {
                val messages = listOfNotNull(asked.optString("system").trim().take(MOST).ifEmpty { null }?.let { LlmClient.message("system", it) }, LlmClient.message("user", user))
                val text = wait(asked.optLong("patience_ms", 25_000L)) { settings.client(false).reply(messages, null) {}.content.trim() }
                if (text.isNullOrEmpty()) no("failed") else yes().put("text", text)
            }
        }
        "translate" -> {
            val text = asked.optString("text").trim()
            val to = Lang.of(asked.optString("to"))
            if (text.isEmpty() || text.length > MOST) no("bad_request") else if (to == null) no("no_language") else if (!TranslatorModel.here(app)) no("no_model") else {
                val done = wait(TRANSLATION_MS) { Translator.translate(app, text, to) }
                if (done == null || done.text.isBlank()) no("failed") else yes().put("text", done.text).put("doubt", done.doubt)
            }
        }
        "party" -> { PartyHost.hold(if (asked.optBoolean("on")) asked.optInt("seconds", 180) else 0); yes() }
        else -> no("unknown_method")
    }

    /** Who answers: the name of the first one that is set up, empty when there is none. */
    private fun ai(settings: Settings) = (listOf(settings.providerId) + settings.spares).firstOrNull(settings::answers)
        ?.let { id -> Settings.PROVIDERS.firstOrNull { it.id == id }?.title }.orEmpty()

    private fun <T> wait(patience: Long, work: suspend () -> T): T? = runBlocking { withTimeoutOrNull(patience.coerceIn(1_000L, 120_000L)) { withContext(Dispatchers.IO) { work() } } }

    private fun yes() = JSONObject().put("ok", true)
    private fun no(why: String) = JSONObject().put("ok", false).put("error", why)

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?) = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    private companion object { const val TAG = "PartyProvider"; const val MOST = 12_000; const val TRANSLATION_MS = 60_000L }
}
