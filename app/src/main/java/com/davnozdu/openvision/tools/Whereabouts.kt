package com.davnozdu.openvision.tools

import android.annotation.SuppressLint
import android.content.Context
import android.icu.util.ULocale
import android.location.Geocoder
import android.location.LocationManager
import android.telephony.TelephonyManager
import android.util.Log
import com.davnozdu.openvision.Settings
import com.davnozdu.openvision.text.Land
import com.davnozdu.openvision.text.Money
import java.io.IOException
import java.util.Currency
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/** In which country the phone is. The mobile network tells it at once, with no permission and no work for the battery; the SIM card would tell
 * where it was bought. Without a network the last known place does. */
object Whereabouts {
    private val aside = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun network(context: Context) = context.getSystemService(TelephonyManager::class.java)?.networkCountryIso.orEmpty().uppercase(Locale.ROOT).takeIf { it.length == 2 }

    /** At once: the network, or where one was the last time. */
    fun now(context: Context, settings: Settings): Land {
        val code = network(context)
        if (code != null && code != settings.land) settings.land = code
        return named(settings.land)
    }

    /** Null when there is nothing better than [now]. */
    @SuppressLint("MissingPermission") // Access.on has checked it
    suspend fun byPlace(context: Context, settings: Settings): Land? {
        if (network(context) != null || !Access.PLACE.on(context, settings)) return null
        val places = context.getSystemService(LocationManager::class.java)
        val here = places.getProviders(true).mapNotNull(places::getLastKnownLocation).maxByOrNull { it.time } ?: return null
        val asked = aside.async {
            try {
                @Suppress("DEPRECATION") // the new form needs a newer Android than the app
                Geocoder(context, Locale.ROOT).getFromLocation(here.latitude, here.longitude, 1)?.firstOrNull()?.countryCode
            } catch (_: IOException) { null } catch (_: IllegalArgumentException) { null }
        }
        val code = withTimeoutOrNull(3_000) { asked.await() }?.takeIf { it.length == 2 } ?: return null
        Log.i("Whereabouts", "by the last place: $code")
        settings.land = code
        return named(code)
    }

    private fun named(code: String): Land = Land.of(code) ?: try {
        val there = Locale.Builder().setRegion(code).build()
        val russian = Locale.forLanguageTag("ru")
        Land(code, there.getDisplayCountry(russian), ULocale.addLikelySubtags(ULocale("und_$code")).getDisplayLanguage(ULocale("ru")), Money.of(Currency.getInstance(there)?.currencyCode ?: "EUR"))
    } catch (e: IllegalArgumentException) { Log.w("Whereabouts", code, e); Land.HOME } catch (e: java.util.IllformedLocaleException) { Log.w("Whereabouts", code, e); Land.HOME }
}
