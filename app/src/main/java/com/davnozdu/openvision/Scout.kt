package com.davnozdu.openvision

import android.content.Context
import android.graphics.Bitmap
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.SystemClock
import android.util.Log
import com.davnozdu.openvision.camera.Photo
import com.davnozdu.openvision.llm.LlmClient
import com.davnozdu.openvision.llm.LlmException
import com.davnozdu.openvision.sight.TextReader
import com.davnozdu.openvision.sight.Things
import com.davnozdu.openvision.speech.SoundFocus
import com.davnozdu.openvision.speech.Speaker
import com.davnozdu.openvision.speech.SpeechModels
import com.davnozdu.openvision.text.Appraisal
import com.davnozdu.openvision.text.Bargain
import com.davnozdu.openvision.text.Market
import com.davnozdu.openvision.text.Seen
import com.davnozdu.openvision.text.SpeechText
import com.davnozdu.openvision.text.Judgement
import com.davnozdu.openvision.tools.Appraiser
import com.davnozdu.openvision.tools.Prices
import com.davnozdu.openvision.tools.Zbozi
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.max
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException

/** «Что это и почём»: tells what lies in the frame of the phone's camera and whether its price is a fair one. In a shop the phone sees by itself
 * that it is another thing than before; only then one picture goes to the AI, and what was still being said or looked for about the last one
 * ends. At a flea market a thing is shown by a touch, from several sides if need be, and its worth is looked for without haste, see [Appraiser]. */
class Scout(private val context: Context, private val scope: CoroutineScope, private val settings: Settings, private val aloud: () -> Boolean) {
    /** [guess]: the phone's own, at once. */
    data class View(val guess: String = "", val seen: Seen = Seen("", "", null), val market: Market? = null, val verdict: Judgement? = null,
        val busy: Boolean = false, val searching: Boolean = false, val trouble: String = "", val find: Appraisal? = null, val sides: Int = 0)
    val view = MutableStateFlow(View())
    /** The last thing in full size, for Google Lens. */
    var picture: ByteArray? = null
        private set

    /** The screen is seen: only then she speaks. */
    var shown = false

    private val prices = Prices(settings)
    private val appraiser = Appraiser(settings)
    private var sides = listOf<ByteArray>()
    private val focus = SoundFocus(context)
    private var speaker: Speaker? = null
    private var asking: Job? = null
    private var before: Things.Glimpse? = null

    /** Everything is loaded and connected while the first thing is still being aimed at. */
    fun warm() {
        Things.warm(context)
        if (TextReader.ready(context)) TextReader.warm(context)
        scope.launch { try { settings.client(false).warm() } catch (e: IOException) { Log.i(TAG, "not warm: ${e.message}") } catch (e: JSONException) { Log.i(TAG, "not warm: ${e.message}") } }
        if (speaker == null) scope.launch {
            val models = SpeechModels(context)
            try { withContext(Dispatchers.IO) { models.unpack() } } catch (e: IOException) { Log.w(TAG, "no voice", e); return@launch } catch (e: IllegalStateException) { Log.w(TAG, "no voice", e); return@launch }
            speaker = Speaker(scope, models).also { it.voice = settings.voice; it.speed = settings.speedPercent / 100f }
        }
    }

    /** Nothing more about the last thing. */
    fun hush() { asking?.cancel(); quiet(); view.update { it.copy(busy = false, searching = false) } }

    /** Another kind of place: the last thing is forgotten. */
    fun anew() { hush(); before = null; sides = emptyList(); picture = null; view.value = View() }

    fun quiet() { speaker?.stop(); focus.give() }

    fun close() { hush(); speaker?.close(); speaker = null; Things.release(); TextReader.release() }

    /** The hand has come to rest on [thing]; [asked]: the owner has touched the screen and wants an answer in any case. */
    fun offer(thing: Bitmap, asked: Boolean) {
        scope.launch {
            val began = SystemClock.elapsedRealtime()
            val glimpse = Things.look(context, thing)
            val last = before
            if (!asked && glimpse != null && (glimpse.idle || last != null && glimpse.same(last))) return@launch
            before = glimpse
            asking?.cancel()
            speaker?.stop()
            if (!settings.ready) { view.value = View(guess = glimpse?.name.orEmpty(), trouble = "Укажите в настройках, какой ИИ отвечает."); return@launch }
            view.value = View(guess = glimpse?.name.orEmpty(), busy = true)
            asking = scope.launch {
                try { ask(thing, began) } catch (e: IOException) { failed(if (e is LlmException) e.message.orEmpty() else "Нет связи с интернетом.", e) } catch (e: JSONException) { failed("ИИ прислал непонятный ответ.", e) }
            }
        }
    }

    /** One side of an old thing; [more]: another side of the same one. */
    fun show(thing: Bitmap, more: Boolean) {
        scope.launch {
            val began = SystemClock.elapsedRealtime()
            val side = withContext(Dispatchers.Default) { jpeg(thing, Int.MAX_VALUE, 92) }
            asking?.cancel()
            quiet()
            sides = if (more) sides.takeLast(SIDES - 1) + side else listOf(side)
            if (!more) picture = side
            if (!settings.ready) { view.value = View(trouble = "Укажите в настройках, какой ИИ отвечает."); return@launch }
            val known = view.value
            view.value = if (more) known.copy(busy = true, searching = true, find = null, verdict = null, trouble = "", sides = sides.size) else View(busy = true, searching = true, sides = 1)
            asking = scope.launch {
                if (!more) launch { Things.look(context, thing)?.let { g -> view.update { it.copy(guess = g.name) } } }
                try { appraise(sides, more, began) } catch (e: IOException) { failed(if (e is LlmException) e.message.orEmpty() else "Нет связи с интернетом.", e) } catch (e: JSONException) { failed("ИИ прислал непонятный ответ.", e) }
            }
        }
    }

    private suspend fun appraise(sides: List<ByteArray>, more: Boolean, began: Long) = coroutineScope {
        fun ms() = SystemClock.elapsedRealtime() - began
        Log.i(TAG, "${sides.size} sides, ${sides.sumOf { it.size } / 1024} KB, after ${ms()} ms")
        val glance = CompletableDeferred<Seen>()
        if (more) glance.complete(view.value.seen) else launch {
            // A first word soon, while the thorough search goes on.
            val text = StringBuilder()
            try {
                settings.client(false).reply(listOf(LlmClient.message("system", GLANCE), LlmClient.image("Что это?", sides.last())), null) { text.append(it) }
                val seen = Bargain.seen(text.toString())
                Log.i(TAG, "first look after ${ms()} ms")
                view.update { it.copy(seen = seen, busy = false) }
                if (view.value.find == null) say(seen.said)
                glance.complete(seen)
                // What it costs new, when it is still sold.
                if (seen.name.isNotEmpty()) prices.of(seen.name)?.let { m -> view.update { it.copy(market = m) } }
            } catch (e: IOException) { Log.i(TAG, "no first look: ${e.message}") } catch (e: JSONException) { Log.i(TAG, "no first look: ${e.message}") } finally { glance.complete(Seen("", "", null)) }
        }
        val text = StringBuilder()
        val done = withTimeoutOrNull(APPRAISE_MS) {
            appraiser.of(sides, { glance.await().let { it.name.ifEmpty { it.said } } }) { piece -> withContext(Dispatchers.Main) { text.append(piece); view.update { it.copy(find = Appraisal.of(text.toString()) ?: it.find) } } }
        }
        val find = Appraisal.of(text.toString()) ?: throw LlmException(if (done == null) "Поиск затянулся. Попробуйте ещё раз." else "ИИ прислал непонятный ответ.")
        val tag = view.value.seen.tag
        Log.i(TAG, "worth after ${ms()} ms: ${find.examples.size} examples, ${find.sold} of them sold, a price: ${find.low != null}, a tag: ${tag != null}")
        view.update { it.copy(find = find, verdict = find.verdict(tag), busy = false, searching = false) }
        say(find.aloud(tag))
    }

    private fun failed(why: String, e: Exception) {
        Log.w(TAG, "no answer", e)
        // The same thing may be asked about again.
        before = null
        view.update { it.copy(busy = false, searching = false, trouble = why) }
    }

    private suspend fun ask(thing: Bitmap, began: Long) = coroutineScope {
        fun ms() = SystemClock.elapsedRealtime() - began
        val (whole, small) = withContext(Dispatchers.Default) { jpeg(thing, Int.MAX_VALUE, 92) to jpeg(thing, SIDE, 82) }
        picture = whole
        Log.i(TAG, "picture of ${small.size / 1024} KB after ${ms()} ms")
        // A label with a maker and a model names the thing before the AI does.
        val label = async { label(whole) }
        launch { label.await().market?.let { m -> Log.i(TAG, "the label gave ${m.url} after ${ms()} ms"); view.update { it.copy(market = m) } } }

        val text = StringBuilder()
        var told = false
        var search: Deferred<Market?>? = null
        fun heard(end: Boolean) {
            val sure = Bargain.seen(if (end) text.toString() else text.toString().substringBeforeLast('\n', ""))
            view.update { it.copy(seen = sure.copy(said = Bargain.seen(text.toString()).said)) }
            if (!told && sure.said.isNotEmpty()) { told = true; Log.i(TAG, "said what it is after ${ms()} ms"); say(sure.said) }
            if (search == null && sure.name.isNotEmpty()) { Log.i(TAG, "exact name after ${ms()} ms"); view.update { it.copy(searching = true) }; search = async { prices.of(sure.name) } }
        }
        settings.client(false).reply(listOf(LlmClient.message("system", ORDER), LlmClient.image("Что это и сколько стоит?", small)), null) { piece ->
            withContext(Dispatchers.Main) { text.append(piece); heard(false) }
        }
        heard(true)
        view.update { it.copy(busy = false) }

        // Whichever knows it first.
        val first = CompletableDeferred<Market?>()
        val named = search
        launch { label.await().market?.let { first.complete(it) } }
        launch { named?.await()?.let { first.complete(it) } }
        launch { label.await(); named?.await(); first.complete(null) }
        val market = first.await()
        val tag = Bargain.seen(text.toString()).tag ?: withTimeoutOrNull(TAG_MS) { label.await().tag }
        Log.i(TAG, "prices after ${ms()} ms: ${market?.from ?: "none"}, a tag: ${tag != null}")
        val verdict = if (market != null) Bargain.judge(tag, market) else null
        view.update { it.copy(seen = it.seen.copy(tag = tag), market = market, verdict = verdict, searching = false,
            trouble = if (market != null) "" else if (named == null) "Точной марки и модели не видно. Покажите надпись ближе или откройте Google Объектив." else "Цен в магазинах не нашлось. Попробуйте Google Объектив.") }
        verdict?.let { say(it.text) }
        coroutineContext.cancelChildren()
    }

    private class Label(val tag: Int?, val market: Market?)

    private suspend fun label(jpeg: ByteArray): Label {
        if (!TextReader.ready(context)) return Label(null, null)
        val look = TextReader.look(context, Photo.of(jpeg, "image/jpeg"))
        val lines = try { look.result(READ_MS)?.certain.orEmpty().sortedBy { it.spot.y }.map { it.text } } finally { look.close() }
        val market = coroutineScope { Bargain.labels(lines).map { async { Zbozi.product(Bargain.slug(it)) } }.awaitAll().firstNotNullOfOrNull { it } }
        return Label(Bargain.tag(lines.joinToString("\n")), market)
    }

    private fun say(text: String) {
        val voice = speaker ?: return
        if (text.isEmpty() || !shown || !aloud() || !ears()) return
        focus.take()
        voice.say(SpeechText.prepare(text))
        scope.launch { voice.awaitSilence(); focus.give() }
    }

    /** Only into the glasses or a headset: the seller need not hear what she thinks of the price. */
    fun ears() = context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in EARS }

    private fun jpeg(from: Bitmap, side: Int, quality: Int): ByteArray {
        val longest = max(from.width, from.height)
        val small = if (longest <= side) from else Bitmap.createScaledBitmap(from, from.width * side / longest, from.height * side / longest, true)
        return ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray().also { if (small !== from) small.recycle() }
    }

    private companion object {
        const val TAG = "Scout"
        /** Enough for the AI to read a label, and a fraction of the whole. */
        const val SIDE = 1024
        const val READ_MS = 1_500L
        const val TAG_MS = 500L
        const val SIDES = 4
        const val APPRAISE_MS = 180_000L
        val EARS = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID)
        const val GLANCE = "Человек на барахолке в Чехии навёл камеру телефона на вещь. Она в середине снимка, остальное вокруг неважно. " +
            "Ответь ровно тремя строками, без разметки, номеров и пояснений.\n" +
            "Первая строка читается вслух: что это, по-русски, до двенадцати слов, марка и модель русскими буквами, примерно каких лет. Цену не называй: её сейчас ищут. " +
            "Не уверен: начни со слова «похоже».\n" +
            "Вторая строка: точное название латиницей, марка и модель, если такую вещь и сейчас продают новой в магазинах. Иначе «-».\n" +
            "Третья строка: цена этой вещи с ценника, только число в кронах. Ценника нет, или валюта другая: «-». Не видно: не додумывай."
        const val ORDER = "Человек навёл камеру телефона на вещь в магазине или на рынке в Чехии. Она в середине снимка, остальное вокруг неважно. " +
            "Ответь ровно тремя строками, без разметки, номеров и пояснений.\n" +
            "Первая строка читается вслух: что это, по-русски, до десяти слов, марка и модель русскими буквами, и если знаешь, сколько это примерно стоит в кронах. " +
            "Не уверен: начни со слова «похоже».\n" +
            "Вторая строка: точное название, как его пишут чешские магазины, латиницей: марка, модель, для еды и химии ещё объём или вес. " +
            "Марки или модели не видно, или это старая вещь без марки: поставь «-».\n" +
            "Третья строка: цена этой вещи с ценника, только число в кронах, со скидкой, если она есть. Ценника нет, или валюта другая: «-». Не видно: не додумывай."
    }
}
