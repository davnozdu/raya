package com.davnozdu.openvision

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.davnozdu.openvision.speech.Skaz
import com.davnozdu.openvision.text.SentenceSplitter
import com.davnozdu.openvision.text.Tongue
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Reads answers aloud with the voice of Skaz, sentence by sentence, also while they are still being written. Main thread only.
 * Skaz is held only while there is something to read: its voice takes memory. */
internal class AnswerVoice(private val context: Context) {
    private var engine: TextToSpeech? = null
    private var sentences: Channel<String>? = null
    private var work: Job? = null
    /** Something is read, or is about to be. */
    var speaking by mutableStateOf(false); private set

    fun stop() {
        speaking = false
        sentences?.close(); sentences = null
        engine?.run { stop(); shutdown() }; engine = null
        work?.cancel(); work = null
    }

    /** From now on [say] is heard, until [finish]. [about]: a text in the language of the answer, if there is one. [trouble]: it cannot be read. */
    fun open(scope: CoroutineScope, about: String = "", trouble: () -> Unit) {
        stop()
        if (runCatching { context.packageManager.getPackageInfo(Skaz.PACKAGE, 0) }.isFailure) { trouble(); return }
        val queue = Channel<String>(Channel.UNLIMITED).also { sentences = it }
        val ready = CompletableDeferred<Boolean>()
        val said = MutableStateFlow(0)
        val tts = TextToSpeech(context, { ready.complete(it == TextToSpeech.SUCCESS) }, Skaz.PACKAGE).also { engine = it }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            private fun over(id: String) { id.toIntOrNull()?.let { said.value = it } }
            override fun onStart(id: String) {}
            override fun onDone(id: String) = over(id)
            @Deprecated("Deprecated in Java") override fun onError(id: String) = over(id)
            override fun onError(id: String, code: Int) = over(id)
        })
        work = scope.launch {
            var before = about
            var n = 0
            val fine = withTimeoutOrNull(6000) { ready.await() } == true && run {
                for (sentence in queue) {
                    val language = Tongue.of(sentence, before) ?: "ru"
                    before += sentence
                    speaking = true
                    if (tts.setLanguage(Locale.forLanguageTag(language)) < 0 || tts.speak(sentence, TextToSpeech.QUEUE_ADD, null, "${++n}") != TextToSpeech.SUCCESS) return@run false
                }
                true
            }
            if (fine) said.first { it >= n } else trouble()
            // Another one may have been opened by now.
            if (engine === tts) stop()
        }
    }

    fun say(sentence: String) { sentences?.trySend(sentence) }

    /** That was all: Skaz is let go after the last sentence. */
    fun finish() { sentences?.close() }

    fun read(scope: CoroutineScope, text: String, trouble: () -> Unit) {
        open(scope, trouble = trouble)
        if (engine == null) return
        speaking = true
        val splitter = SentenceSplitter()
        (splitter.feed(text) + splitter.finish()).forEach(::say)
        finish()
    }
}
