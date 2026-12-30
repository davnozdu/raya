package com.davnozdu.openvision.speech

import android.content.Context
import android.media.AudioDeviceInfo
import android.util.Log
import com.davnozdu.openvision.Settings
import com.davnozdu.openvision.text.SecondEar
import com.davnozdu.openvision.text.WakePhrase
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Hears one short answer with the quick model on the phone. The microphone is open for these few seconds only. */
class Once(private val context: Context, private val settings: Settings) {
    /** [hints]: words that are likely; [enough]: these words are the answer already, no need to wait for silence. Null when nothing was said.
     * [phone]: only its own microphone, even when a headset is connected. [exact]: every word counts, so the exact model hears it once more, if it is here. */
    suspend fun hear(hints: String, onReady: () -> Unit, phone: Boolean = false, ms: Long = MS, exact: Boolean = false, enough: (String) -> Boolean): String? {
        val models = SpeechModels(context)
        try { withContext(Dispatchers.IO) { models.unpack() } } catch (e: IOException) { Log.w(TAG, "no model", e); return null } catch (e: IllegalStateException) { Log.w(TAG, "no model", e); return null }
        if (exact && settings.precise && !PreciseModel.here(context)) PreciseModel.borrow(context)
        val route = AudioRoute(context) {}
        val answer = CompletableDeferred<String?>()
        var last = ""
        var ear: Listener? = null
        try {
            if (!phone) route.open(settings.glassesMic, settings.headphones)
            // A headset takes up to a second to open its microphone.
            if (route.headset?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) withTimeoutOrNull(1500) { route.connected.await() }
            ear = Listener(models, route.headset, hints,
                precise = if (exact && settings.precise && PreciseModel.here(context)) ({ Precise(context) { hints.split(' ') + settings.ownWords.all } }) else null,
                worth = { exact }, choose = { first, second -> if (exact) SecondEar.choose(first, second, WakePhrase(settings.wakePhrases)) else first }, onSound = { _, _ -> }, onReady = onReady,
                onLive = { last = it; if (enough(it)) answer.complete(it) }, onUtterance = { text, _, _ -> answer.complete(text) }, onError = { answer.complete(null) })
            return withTimeoutOrNull(ms) { answer.await() } ?: last.ifEmpty { null }
        } finally {
            ear?.stop(wait = false)
            route.close()
        }
    }

    private companion object {
        const val TAG = "Once"
        const val MS = 7_000L
    }
}
