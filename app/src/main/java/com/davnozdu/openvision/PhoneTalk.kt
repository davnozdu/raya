package com.davnozdu.openvision

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.util.Log
import com.davnozdu.openvision.speech.Once
import com.davnozdu.openvision.speech.Speaker
import com.davnozdu.openvision.speech.SpeechModels
import com.davnozdu.openvision.text.Frost
import com.davnozdu.openvision.text.SpeechText
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONException

/** A talk of a child with somebody made up, over the phone's own microphone and speaker. What is said is not kept, and none of the phone's commands are within reach. */
abstract class PhoneTalk(protected val context: Context, protected val scope: CoroutineScope, protected val settings: Settings) {
    enum class Step { IDLE, SPEAKING, LISTENING, THINKING, WAITING, TALE }
    /** [tale]: ready to be handed over to the reading program; [title]: what is being read here; [order]: a book to be opened there. */
    data class View(val step: Step = Step.IDLE, val said: String = "", val trouble: String = "", val tale: String = "", val title: String = "", val order: Intent? = null)

    val view = MutableStateFlow(View())
    protected var speaker: Speaker? = null
    private val models = SpeechModels(context)
    private var talk: Job? = null
    protected val child get() = Frost.Child(settings.holidayName, settings.holidayAge.toIntOrNull() ?: 0, settings.holidayLikes)

    /** Said when there is no network. */
    protected abstract val quiet: String
    /** Which voice it has; called before every turn. */
    protected abstract suspend fun dress(speaker: Speaker)
    /** The turn that ran is over, whether it came to its end or not. */
    protected open fun broken() {}

    fun handedOver() { view.value = View() }
    fun stop() { talk?.cancel(); hush(); if (view.value.tale.isEmpty()) view.value = View() }
    open fun close() { stop(); speaker?.close(); speaker = null }
    private fun hush() { speaker?.stop(); broken() }

    protected fun step(step: Step) = view.update { it.copy(step = step) }

    /** One turn at a time: a new one ends the one before. */
    protected fun lead(turn: suspend () -> Unit) {
        val before = talk
        hush()
        talk = scope.launch {
            before?.cancelAndJoin()
            view.value = View(Step.THINKING)
            try {
                val mouth = speaker ?: run { withContext(Dispatchers.IO) { models.unpack() }; Speaker(scope, models).also { speaker = it } }
                mouth.outlet = aloud()
                dress(mouth)
                turn()
            } catch (e: CancellationException) { throw e
            } catch (e: IOException) { failed(e) } catch (e: JSONException) { failed(e) } catch (e: IllegalStateException) { failed(e) }
        }
    }

    private suspend fun failed(e: Exception) {
        Log.w(TAG, "the talk broke off", e)
        view.update { it.copy(trouble = e.message ?: "Нет связи с ИИ") }
        say(quiet)
        step(Step.WAITING)
    }

    /** The glasses may be connected and lie somewhere: the child hears the phone itself. */
    private fun aloud(): AudioDeviceInfo? {
        val all = context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        if (all.none { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && Headphones.glasses(it.productName) }) return null
        return all.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
    }

    protected suspend fun say(text: String) {
        view.update { it.copy(step = Step.SPEAKING, said = text) }
        speaker?.say(SpeechText.prepare(text))
        speaker?.awaitSilence()
    }

    /** Children think before they speak: longer than for a grown-up. Null when nothing was said. */
    protected suspend fun listen(ms: Long = 12_000): String? {
        step(Step.LISTENING)
        return Once(context, settings).hear("", onReady = {}, phone = true, ms = ms, enough = { false })?.trim()?.ifEmpty { null }
    }

    protected suspend fun play(file: File) {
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

    private companion object { const val TAG = "PhoneTalk" }
}
