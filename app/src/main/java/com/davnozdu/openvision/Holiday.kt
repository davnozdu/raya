package com.davnozdu.openvision

import android.content.Context
import com.davnozdu.openvision.llm.LlmClient
import com.davnozdu.openvision.speech.Speaker
import com.davnozdu.openvision.text.Frost
import com.davnozdu.openvision.text.SentenceSplitter
import com.davnozdu.openvision.text.SpeechText
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.update
import org.json.JSONObject

/** A child talks with Father Frost over the phone's own microphone and speaker. */
class Holiday(context: Context, scope: CoroutineScope, settings: Settings) : PhoneTalk(context, scope, settings) {
    /** A real recording of somebody of the family. */
    val message = File(context.filesDir, "holiday/message")

    private val history = mutableListOf<JSONObject>()

    override val quiet = Frost.NO_NET
    /** Айдар, a little slower than usual. */
    override suspend fun dress(speaker: Speaker) { speaker.voice = 0; speaker.speed = .92f }

    fun begin() = lead {
        history.clear()
        say(Frost.hello(child))
        if (message.isFile) { say(Frost.PARCEL); play(message) }
        say(Frost.ASK)
        history += LlmClient.message("assistant", Frost.hello(child) + " " + Frost.ASK)
        converse()
    }

    /** The child was silent for long, and somebody touched the button. */
    fun again() = lead { converse() }

    fun askForTale() = lead {
        say("Какую сказку тебе рассказать?")
        step(Step.LISTENING)
        tell(listen().orEmpty())
    }

    fun bye() = lead { say(Frost.BYE); step(Step.IDLE) }

    /** Without the reading program he tells it himself. */
    fun read(tale: String) = lead {
        step(Step.TALE)
        val splitter = SentenceSplitter()
        for (part in splitter.feed(tale) + splitter.finish()) speaker?.say(SpeechText.prepare(part))
        speaker?.awaitSilence()
        step(Step.IDLE)
    }

    private suspend fun converse() {
        var silent = 0
        while (true) {
            step(Step.LISTENING)
            val heard = listen()
            if (heard == null) {
                if (++silent > 1) { step(Step.WAITING); return }
                say(Frost.AGAIN)
                continue
            }
            silent = 0
            tell(answer(heard) ?: continue)
            return
        }
    }

    /** What the tale is to be about, when one was asked for. */
    private suspend fun answer(heard: String): String? {
        history += LlmClient.message("user", heard)
        Frost.fixed(heard)?.let { say(it); history += LlmClient.message("assistant", it); return null }
        step(Step.THINKING)
        while (history.size > MEMORY) history.removeAt(0)
        val splitter = SentenceSplitter()
        val said = StringBuilder()
        fun speak(parts: List<String>) = parts.forEach { part ->
            said.append(part).append(' ')
            view.update { it.copy(step = Step.SPEAKING, said = said.toString().trim()) }
            speaker?.say(SpeechText.prepare(part))
        }
        val reply = settings.client(false).reply(listOf(LlmClient.message("system", Frost.prompt(child))) + history, Frost.TOOLS) { speak(splitter.feed(it)) }
        speak(splitter.finish())
        speaker?.awaitSilence()
        reply.toolCalls().firstOrNull { it.name == Frost.TALE }?.let { return it.arguments.optString("about") }
        if (reply.content.isBlank()) { history.removeAt(history.lastIndex); say(Frost.AGAIN) } else history += LlmClient.message("assistant", reply.content)
        return null
    }

    private suspend fun tell(about: String) {
        val reader = Frost.Reader.entries.firstOrNull { it.name == settings.holidayReader } ?: Frost.Reader.ANY
        // It is written while he speaks.
        val tale = coroutineScope {
            val text = async { compose(about) }
            say("Хорошо, будет тебе сказка! ${reader.said} Ложись поудобнее.")
            step(Step.THINKING)
            text.await()
        }
        view.update { it.copy(step = Step.TALE, said = "", tale = tale) }
    }

    /** The family's own tale when it is the one that was asked for, or when there is no network. */
    private suspend fun compose(about: String): String {
        val own = settings.holidayTale.trim()
        if (own.isNotEmpty() && Frost.shared(about, own.lineSequence().first()) > 0) return own
        return try {
            settings.client(false).reply(listOf(LlmClient.message("user", Frost.tale(child, about))), null) {}.content.trim().ifEmpty { throw IOException("ИИ не прислал сказку") }
        } catch (e: IOException) { own.ifEmpty { throw e } }
    }

    private companion object {
        const val MEMORY = 24
    }
}
