package com.davnozdu.openvision

import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.RemoteException
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/** «Тамада» (davnozdu/Tamada), the host of a party, an app of the same owner. What it asks of her is in [PartyProvider]. */
object PartyHost {
    const val APP = "ru.tamada.app"
    private const val TAG = "PartyHost"
    private val KEY = "9ceead6d879658a768c4dbe3d6fc7c95432feedf82e2683953a1c672c2557a27".chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    fun here(context: Context) = context.packageManager.hasSigningCertificate(APP, KEY, PackageManager.CERT_INPUT_SHA256)
    fun isIt(context: Context, uid: Int) = context.packageManager.hasSigningCertificate(uid, KEY, PackageManager.CERT_INPUT_SHA256)

    /** A party is on: the host listens to the table, so she hears only after a touch. */
    val party = MutableStateFlow(false)
    private val main = Handler(Looper.getMainLooper())
    private val over = Runnable { party.value = false }

    /** The host asks again every minute. Should it die, the microphone is hers again when [seconds] are over. */
    fun hold(seconds: Int) {
        main.removeCallbacks(over)
        if (seconds > 0) main.postDelayed(over, minOf(seconds, MOST_SECONDS) * 1000L)
        party.value = seconds > 0
    }

    /** [open]: the app is there. [show]: a party can begin only on the screen. [reply]: to be said aloud; empty when the host speaks himself. */
    data class Answer(val open: Boolean, val handled: Boolean, val show: Boolean, val reply: String)

    /** [named]: he was called by name, otherwise he takes only a plain command. Null when he does not answer. */
    suspend fun say(context: Context, text: String, named: Boolean): Answer? = withContext(Dispatchers.IO) {
        if (!here(context)) return@withContext null
        try {
            // Unstable: should that app die meanwhile, Android does not take her along.
            context.contentResolver.acquireUnstableContentProviderClient("$APP.commands")?.use { door ->
                val said = door.call("say", JSONObject().put("text", text).put("named", named).toString(), null)?.getString("json") ?: return@use null
                JSONObject(said).takeIf { it.optBoolean("ok") }?.run { Answer(optBoolean("open"), optBoolean("handled"), optBoolean("show"), optString("reply")) }
            }
        } catch (e: RemoteException) { Log.w(TAG, "the host is gone", e); null
        } catch (e: RuntimeException) { Log.w(TAG, "the host does not answer", e); null
        } catch (e: JSONException) { Log.w(TAG, "the host said something odd", e); null }
    }

    private const val MOST_SECONDS = 600
}
