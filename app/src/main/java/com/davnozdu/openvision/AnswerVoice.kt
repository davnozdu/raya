package com.davnozdu.openvision

import android.content.Context
import android.speech.tts.TextToSpeech
import com.davnozdu.openvision.speech.Skaz
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

internal class AnswerVoice(private val context: Context) {
    private var engine: TextToSpeech? = null
    private var generation = 0
    fun stop() { generation++; engine?.stop(); engine?.shutdown(); engine = null }

    suspend fun read(text: String, russian: Boolean): Boolean {
        stop()
        val id = generation
        if (runCatching { context.packageManager.getPackageInfo(Skaz.PACKAGE, 0) }.isFailure) return false
        val ready = CompletableDeferred<Boolean>()
        val tts = TextToSpeech(context, { ready.complete(it == TextToSpeech.SUCCESS) }, Skaz.PACKAGE)
        engine = tts
        if (withTimeoutOrNull(6000) { ready.await() } != true || id != generation) return false
        val language = when {
            russian -> "ru"
            text.any { it in "řŘěĚšŠůŮžŽčČýÝáÁíÍďĎťŤňŇ" } -> "cs"
            text.any { it in 'А'..'я' } -> "ru"
            else -> "en"
        }
        if (tts.setLanguage(Locale.forLanguageTag(language)) < 0) return false
        return text.chunked(2000).withIndex().all { (index, part) ->
            tts.speak(part, TextToSpeech.QUEUE_ADD, null, "raya-$id-$index") == TextToSpeech.SUCCESS
        }
    }
}
