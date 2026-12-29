package com.davnozdu.openvision

import android.content.Context
import android.speech.tts.TextToSpeech
import com.davnozdu.openvision.speech.Skaz
import com.davnozdu.openvision.text.SentenceSplitter
import com.davnozdu.openvision.text.Tongue
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Reads answers aloud with the voice of Skaz, sentence by sentence, also while they are still being written. Main thread only. */
internal class AnswerVoice(private val context: Context) {
    private var engine: TextToSpeech? = null
    private var sentences: Channel<String>? = null

    fun stop() {
        sentences?.close(); sentences = null
        engine?.run { stop(); shutdown() }; engine = null
    }

    /** From now on [say] is heard. [about]: a text in the language of the answer, if there is one. [trouble]: it cannot be read. */
    fun open(scope: CoroutineScope, about: String = "", trouble: () -> Unit) {
        stop()
        if (runCatching { context.packageManager.getPackageInfo(Skaz.PACKAGE, 0) }.isFailure) { trouble(); return }
        val queue = Channel<String>(Channel.UNLIMITED).also { sentences = it }
        val ready = CompletableDeferred<Boolean>()
        val tts = TextToSpeech(context, { ready.complete(it == TextToSpeech.SUCCESS) }, Skaz.PACKAGE).also { engine = it }
        scope.launch {
            val on = withTimeoutOrNull(6000) { ready.await() } == true
            if (engine !== tts) return@launch
            if (!on) { trouble(); return@launch }
            var before = about
            var n = 0
            for (sentence in queue) {
                if (engine !== tts) return@launch
                val language = Tongue.of(sentence, before) ?: "ru"
                before += sentence
                if (tts.setLanguage(Locale.forLanguageTag(language)) < 0 || tts.speak(sentence, TextToSpeech.QUEUE_ADD, null, "raya-${n++}") != TextToSpeech.SUCCESS) { trouble(); return@launch }
            }
        }
    }

    fun say(sentence: String) { sentences?.trySend(sentence) }

    fun read(scope: CoroutineScope, text: String, trouble: () -> Unit) {
        open(scope, trouble = trouble)
        val splitter = SentenceSplitter()
        (splitter.feed(text) + splitter.finish()).forEach(::say)
    }
}
