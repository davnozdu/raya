package com.davnozdu.openvision.tools

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.SystemClock
import android.util.Log
import com.davnozdu.openvision.Settings
import com.davnozdu.openvision.llm.LlmClient
import com.davnozdu.openvision.llm.LlmException
import com.davnozdu.openvision.llm.Why
import com.davnozdu.openvision.text.Around
import com.davnozdu.openvision.text.Land
import com.davnozdu.openvision.text.Site
import com.davnozdu.openvision.text.Want
import java.io.IOException
import java.net.URLEncoder
import java.time.LocalDateTime
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException
import org.json.JSONObject

/** Words for the owner: why nobody knows where the phone is. */
class PlaceException(message: String) : IOException(message)

/** What is around the phone, asked only when the owner wants to know: one short question to OpenStreetMap and one to Wikipedia, some tens of
 * kilobytes, no key. Nothing goes on in the background. The point goes to them without any name. */
class Surroundings(private val context: Context, private val settings: Settings) {
    /** Another point than the phone's own, for trying it out. */
    var fixed: Pair<Double, Double>? = null

    private class Kept(val want: Want, val at: Long, val around: Around)

    /** Two who ask for the same at once share one answer. */
    suspend fun look(want: Want, land: Land): Around = one.withLock { ask(want, land) }

    private suspend fun ask(want: Want, land: Land): Around {
        val (lat, lon) = fixed ?: here()
        kept?.let { if (it.want == want && SystemClock.elapsedRealtime() - it.at < KEPT_MS && Around.metres(lat, lon, it.around.lat, it.around.lon) < 80) return it.around }
        val began = SystemClock.elapsedRealtime()
        var whole = true
        val around = coroutineScope {
            val wikis = if (want != Want.SIGHTS) emptyList() else listOf("ru", land.wiki).filter { it.isNotEmpty() }.distinct().map { async { withTimeoutOrNull(WIKI_MS) { wiki(it, lat, lon) }.orEmpty() } }
            var found = map(want, lat, lon, want.near)
            if (found != null && found.size < FEW && want.far > want.near) found = map(want, lat, lon, want.far) ?: found
            val pages = wikis.awaitAll()
            if (found == null && pages.all { it.isEmpty() }) throw PlaceException("Карта сейчас не отвечает. Попробуйте ещё раз.")
            whole = found != null
            Around.of(want, lat, lon, LocalDateTime.now(), found.orEmpty(), pages)
        }
        Log.i(TAG, "${want.name}: ${around.sites.size} places and ${around.pages.size} pages after ${SystemClock.elapsedRealtime() - began} ms")
        // Without the map it is asked again the next time.
        if (whole && around.sites.isNotEmpty()) kept = Kept(want, SystemClock.elapsedRealtime(), around)
        return around
    }

    /** Null when the map does not answer. */
    private suspend fun map(want: Want, lat: Double, lon: Double, radius: Int): List<Site>? = try {
        Around.ofMap(fetch("https://overpass-api.de/api/interpreter?data=" + URLEncoder.encode(Around.query(want, lat, lon, radius), "UTF-8")))
    } catch (e: IOException) { Log.i(TAG, "no map: ${e.message}"); null } catch (e: JSONException) { Log.i(TAG, "no map: ${e.message}"); null }

    /** Wikipedia; when it finds that it is asked too much, it is left alone for a while. */
    private suspend fun page(url: String): JSONObject {
        if (SystemClock.elapsedRealtime() < rest) throw LlmException("Википедия просила подождать")
        try { return fetch(url) } catch (e: LlmException) { if (e.why == Why.LIMIT || "429" in e.message.orEmpty()) rest = SystemClock.elapsedRealtime() + REST_MS; throw e }
    }

    /** Its search is now and then too busy for a moment, and says so instead of an answer. */
    private suspend fun wiki(language: String, lat: Double, lon: Double): List<Site> {
        repeat(3) { again ->
            if (again > 0) delay(700)
            try {
                val json = page("https://$language.wikipedia.org/w/api.php?action=query&format=json&formatversion=2&generator=geosearch&ggscoord=$lat%7C$lon&ggsradius=1000&ggslimit=50" +
                    "&prop=coordinates%7Cdescription%7Cpageprops%7Cinfo&ppprop=wikibase_item&colimit=50")
                val refused = json.optJSONObject("error") ?: return Around.ofWiki(json, language)
                Log.i(TAG, "no wiki yet: ${refused.optString("code")}")
            } catch (e: IOException) { Log.i(TAG, "no wiki: ${e.message}"); return emptyList() } catch (e: JSONException) { Log.i(TAG, "no wiki: ${e.message}"); return emptyList() }
        }
        return emptyList()
    }

    /** The first words of the pages about what the camera may be looking at: with them the quick AI tells a true story without a long search. */
    suspend fun read(around: Around, facing: Float?): String = coroutineScope {
        around.candidates(facing).groupBy({ it.wiki.substringBefore(':') }, { it.wiki.substringAfter(':') }).filter { it.key.matches(Regex("[a-z-]{2,12}")) }.map { (language, titles) ->
            async {
                try {
                    val found = withTimeoutOrNull(WIKI_MS) { page("https://$language.wikipedia.org/w/api.php?action=query&format=json&formatversion=2&prop=extracts&exintro=1&explaintext=1&exlimit=max&redirects=1&titles=" +
                        URLEncoder.encode(titles.joinToString("|"), "UTF-8")) }?.optJSONObject("query")?.optJSONArray("pages")
                    (0 until (found?.length() ?: 0)).map { found!!.getJSONObject(it) }.filter { it.optString("extract").isNotBlank() }.map { "${it.optString("title")}: ${it.optString("extract").trim().take(1_400)}" }
                } catch (e: IOException) { Log.i(TAG, "no pages: ${e.message}"); emptyList() } catch (e: JSONException) { Log.i(TAG, "no pages: ${e.message}"); emptyList() }
            }
        }.awaitAll().flatten().joinToString("\n\n")
    }

    /** Both ask programs to say honestly that they are ones. */
    private suspend fun fetch(url: String) = LlmClient.request(url, "personal-walking-guide/1.0", null, { code, _ -> LlmException("Ответ $code") }, connectMs = 3_000, readMs = 9_000, header = "User-Agent") { c ->
        JSONObject(c.inputStream.bufferedReader().use { it.readText() })
    }

    /** Roughly is enough: where the phone was a minute ago, or two or three seconds of looking. */
    @SuppressLint("MissingPermission") // Access.on has checked it
    private suspend fun here(): Pair<Double, Double> {
        if (!Access.PLACE.on(context, settings)) throw PlaceException("Чтобы знать, что рядом, включите «Местоположение» в настройках «Раи», раздел «Доступ к телефону».")
        val places = context.getSystemService(LocationManager::class.java)
        val source = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).firstOrNull(places::isProviderEnabled) ?: throw PlaceException("Местоположение на телефоне выключено.")
        fun last(ms: Long) = places.getProviders(true).mapNotNull(places::getLastKnownLocation).maxByOrNull { it.time }?.takeIf { System.currentTimeMillis() - it.time < ms && (!it.hasAccuracy() || it.accuracy < 300) }
        val found = last(60_000) ?: withTimeoutOrNull(LOOK_MS) {
            suspendCancellableCoroutine<Location?> { c ->
                val enough = CancellationSignal()
                c.invokeOnCancellation { enough.cancel() }
                places.getCurrentLocation(source, enough, context.mainExecutor) { if (c.isActive) c.resume(it) }
            }
        } ?: last(30 * 60_000) ?: throw PlaceException("Не удалось определить место. Под открытым небом получится лучше.")
        return found.latitude to found.longitude
    }

    private companion object {
        const val TAG = "Surroundings"
        const val KEPT_MS = 20 * 60_000L
        const val WIKI_MS = 5_000L
        const val LOOK_MS = 3_000L
        const val FEW = 4
        /** The same place is not asked about twice, whoever asks. */
        @Volatile var kept: Kept? = null
        val one = Mutex()
        const val REST_MS = 3 * 60_000L
        /** Until then Wikipedia is not asked. */
        @Volatile var rest = 0L
    }
}

/** Where the phone's back camera looks. Only while a screen needs it. */
class Heading(context: Context) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val from = FloatArray(9)
    private val to = FloatArray(9)
    private val angles = FloatArray(3)
    /** By the needle; null while the camera looks at the ground or the sky. */
    @Volatile var magnetic: Float? = null
        private set

    fun start() { sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) } }
    fun stop() { sensors.unregisterListener(this); magnetic = null }

    /** [magnetic] in degrees from the true north, which is some degrees beside the magnetic one. */
    fun north(magnetic: Float?, lat: Double, lon: Double): Float? = magnetic?.let { (it + GeomagneticField(lat.toFloat(), lon.toFloat(), 200f, System.currentTimeMillis()).declination + 360) % 360 }

    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(from, event.values)
        // The phone is held upright: its back, not its upper edge, points at what is looked at.
        SensorManager.remapCoordinateSystem(from, SensorManager.AXIS_X, SensorManager.AXIS_Z, to)
        SensorManager.getOrientation(to, angles)
        magnetic = if (abs(angles[1]) > 1f) null else (Math.toDegrees(angles[0].toDouble()).toFloat() + 360) % 360
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
}
