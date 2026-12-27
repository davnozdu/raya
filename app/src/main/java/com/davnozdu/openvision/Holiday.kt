package com.davnozdu.openvision

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.util.Log
import com.davnozdu.openvision.llm.LlmClient
import com.davnozdu.openvision.speech.Once
import com.davnozdu.openvision.speech.Speaker
import com.davnozdu.openvision.speech.SpeechModels
import com.davnozdu.openvision.text.Frost
import com.davnozdu.openvision.text.SentenceSplitter
import com.davnozdu.openvision.text.SpeechText
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/** A child talks with Father Frost over the phone's own microphone and speaker. Nothing of the talk is kept, and none of the phone's commands are within reach. */
class Holiday(private val context: Context, private val scope: CoroutineScope, private val settings: Settings) {
    enum class Step { IDLE, SPEAKING, LISTENING, THINKING, WAITING, TALE }
    /** [tale]: ready to be handed over to the reading program. */
    data class View(val step: Step = Step.IDLE, val said: String = "", val trouble: String = "", val tale: String = "")

    val view = MutableStateFlow(View())
    /** A real recording of somebody of the family. */
    val message = File(context.filesDir, "holiday/message")

    private val models = SpeechModels(context)
    private var speaker: Speaker? = null
    private var talk: Job? = null
    private val history = mutableListOf<JSONObject>()
    private val child get() = Frost.Child(settings.holidayName, settings.holidayAge.toIntOrNull() ?: 0, settings.holidayLikes)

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

    fun handedOver() { view.value = View() }
    fun stop() { talk?.cancel(); speaker?.stop(); if (view.value.tale.isEmpty()) view.value = View() }
    fun close() { stop(); speaker?.close(); speaker = null }

    private fun step(step: Step) = view.update { it.copy(step = step) }

    private fun lead(turn: suspend () -> Unit) {
        val before = talk
        speaker?.stop()
        talk = scope.launch {
            before?.cancelAndJoin()
            view.value = View()
            try {
                if (speaker == null) {
                    withContext(Dispatchers.IO) { models.unpack() }
                    speaker = Speaker(scope, models).apply { voice = VOICE; speed = SPEED }
                }
                speaker?.outlet = aloud()
                turn()
            } catch (e: CancellationException) { throw e
            } catch (e: IOException) { failed(e) } catch (e: JSONException) { failed(e) } catch (e: IllegalStateException) { failed(e) }
        }
    }

    private suspend fun failed(e: Exception) {
        Log.w(TAG, "the talk broke off", e)
        view.update { it.copy(trouble = e.message ?: "Нет связи с ИИ") }
        say(Frost.NO_NET)
        step(Step.WAITING)
    }

    /** The glasses may be connected and lie somewhere: the child hears the phone itself. */
    private fun aloud(): AudioDeviceInfo? {
        val all = context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        if (all.none { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && Headphones.glasses(it.productName) }) return null
        return all.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
    }

    private suspend fun say(text: String) {
        view.update { it.copy(step = Step.SPEAKING, said = text) }
        speaker?.say(SpeechText.prepare(text))
        speaker?.awaitSilence()
    }

    /** Children think before they speak: longer than for a grown-up. */
    private suspend fun listen() = Once(context, settings).hear("", onReady = {}, phone = true, ms = LISTEN_MS, enough = { false })?.trim()?.ifEmpty { null }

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
        if (own.isNotEmpty() && Frost.same(about, own.lineSequence().first())) return own
        return try {
            settings.client(false).reply(listOf(LlmClient.message("user", Frost.tale(child, about))), null) {}.content.trim().ifEmpty { throw IOException("ИИ не прислал сказку") }
        } catch (e: IOException) { own.ifEmpty { throw e } }
    }

    private suspend fun play(file: File) {
        val player = MediaPlayer()
        try {
            withContext(Dispatchers.IO) {
                player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                player.setDataSource(file.path)
                player.prepare()
            }
            speaker?.outlet?.let { player.preferredDevice = it }
            suspendCancellableCoroutine<Unit> { done ->
                player.setOnCompletionListener { if (done.isActive) done.resume(Unit) }
                player.setOnErrorListener { _, _, _ -> if (done.isActive) done.resume(Unit); true }
                player.start()
            }
        } catch (e: IOException) { Log.w(TAG, "the recording does not play", e) } finally { player.release() }
    }

    private companion object {
        const val TAG = "Holiday"
        /** Айдар, a little slower than usual. */
        const val VOICE = 0
        const val SPEED = .92f
        const val LISTEN_MS = 12_000L
        const val MEMORY = 24
    }
}
