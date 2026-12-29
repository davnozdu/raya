package com.davnozdu.openvision

import android.app.Application
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.davnozdu.openvision.speech.Once
import com.davnozdu.openvision.text.AskPrompt
import com.davnozdu.openvision.text.Hints
import com.davnozdu.openvision.text.SentenceSplitter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** What stands in the window of a question. It outlives a turn of the phone, and so does the answer that is on its way.
 * The text of [source] is somebody else's: it never goes into the commands or the tools. */
class AskModel(private val app: Application) : AndroidViewModel(app) {
    val settings = Settings(app)
    private val voice = AnswerVoice(app)
    var provider by mutableStateOf(settings.provider); private set
    var ready by mutableStateOf(settings.answers(settings.provider.id)); private set

    var source by mutableStateOf("")
    var question by mutableStateOf("")
    var contact by mutableStateOf("")
    /** What [answer] answers. */
    var asked by mutableStateOf(""); private set
    var answer by mutableStateOf(""); private set
    var warning by mutableStateOf("")
    var busy by mutableStateOf(false); private set
    /** What the microphone is doing; empty: it is off. */
    var ears by mutableStateOf(""); private set
    private var secret by mutableStateOf(settings.privateQuestions)
    private var aloud by mutableStateOf(settings.readAnswers)
    /** Nothing of it is written into the archive. */
    var privately: Boolean
        get() = secret
        set(on) { secret = on; settings.privateQuestions = on }
    /** Every answer is read aloud. Without it only the one to a question that was asked aloud. */
    var speak: Boolean
        get() = aloud
        set(on) { aloud = on; settings.readAnswers = on; if (!on) voice.stop() }
    val speaking get() = voice.speaking

    private var begun = false
    private var work: Job? = null
    private var ear: Job? = null

    val fits get() = ready && !busy && source.length <= MOST && question.length <= LONGEST && !linked(source) && !linked(question)

    /** With what the window was opened; a turned phone opens it again. */
    fun begin(text: String) { if (!begun) { begun = true; source = text } }

    /** The settings may have been changed meanwhile. */
    fun look() { provider = settings.provider; ready = settings.answers(provider.id) }

    fun ask() = ask(question, question)
    fun translate() = ask(AskPrompt.TRANSLATE, "Перевод")
    fun gist() = ask(AskPrompt.GIST, "Суть")
    /** What stands in the field of the question says what to answer. */
    fun reply() = ask(AskPrompt.reply(question), if (question.isBlank()) "Ответ для отправки" else "Ответ: ${question.trim()}", about = source)

    /** [spoken]: whoever asks aloud gets the answer aloud. [about]: a text in the language that the answer will have. */
    private fun ask(task: String, title: String, spoken: Boolean = false, about: String = "") {
        if (!fits || task.isBlank()) return
        look()
        if (!ready) return
        voice.stop()
        warning = ""
        answer = ""
        asked = title
        busy = true
        val document = source
        val label = contact
        val keep = !privately
        val read = speak || spoken
        val messages = listOf(
            JSONObject().put("role", "system").put("content", AskPrompt.RULES),
            JSONObject().put("role", "user").put("content", JSONObject().put("document", document).put("question", task).toString()))
        val client = settings.chosen()
        work = viewModelScope.launch {
            val soFar = StringBuilder()
            val sentences = SentenceSplitter()
            try {
                if (read) voice.open(viewModelScope, about, ::mute)
                val whole = withContext(Dispatchers.IO) {
                    client.reply(messages, null) { piece ->
                        withContext(Dispatchers.Main.immediate) {
                            soFar.append(piece)
                            answer = soFar.toString()
                            if (read) sentences.feed(piece).forEach(voice::say)
                        }
                    }.content
                }
                if (whole.isBlank()) { warning = "Пустой ответ. Попробуйте другой вопрос."; return@launch }
                answer = whole
                if (read) ((if (soFar.isEmpty()) sentences.feed(whole) else emptyList()) + sentences.finish()).forEach(voice::say)
                voice.finish()
                if (keep) try {
                    QueryArchive.get(app).save(System.currentTimeMillis(), label, listOf(document, title, whole).filter { it.isNotBlank() }.joinToString("\n\n"))
                } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w(TAG, "not archived", e); warning = "Ответ не удалось записать в архив." }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                Log.w(TAG, "no answer", e)
                warning = if (soFar.isEmpty()) "Не удалось получить ответ. Проверьте подключение и настройки ИИ в Рае." else "Связь прервалась, ответ неполный."
            } finally { busy = false; if (read) voice.finish() }
        }
    }

    /** Hears the question and asks it. Only for a window that is on the screen, with the microphone allowed. */
    fun hear() {
        if (busy || ear?.isActive == true) return
        voice.stop()
        warning = ""
        look()
        if (!ready) return
        if (Assistant.state.value.microphone.isNotEmpty()) { warning = "Рая уже слушает вас сама: спросите её вслух."; return }
        val before = question
        ear = viewModelScope.launch {
            // Whoever calls her meanwhile has something to say to her.
            val called = launch { Assistant.state.first { it.microphone.isNotEmpty() }; deafen() }
            val said = try {
                ears = "Включаю микрофон…"
                // What is heard stands in the field as it comes. Whoever begins to write there goes on with it by hand.
                Once(app, settings).hear(Hints.of(settings.wakePhrases), { ears = "Говорите…" }, ms = HEAR_MS, exact = true) { if (ears.isNotEmpty()) question = it.take(LONGEST); false }
            } finally { called.cancel(); ears = "" }
            if (said.isNullOrBlank()) { question = before; warning = "Ничего не расслышала. Нажмите на микрофон и повторите." }
            else { question = said.take(LONGEST); ask(question, question, spoken = true) }
        }
    }

    fun deafen() { ear?.cancel() }

    fun read(text: String) = voice.read(viewModelScope, text, ::mute)
    fun hush() = voice.stop()

    /** What has come of the answer stays. */
    fun stop() { work?.cancel(); voice.stop() }

    /** The window is no longer seen: it neither hears nor speaks. The answer still comes. */
    fun leave() { deafen(); voice.stop() }

    private fun mute() { warning = "Проверьте голос и язык в настройках Сказа." }

    override fun onCleared() { voice.stop() }

    companion object {
        private const val TAG = "AskModel"
        const val MOST = 24_000
        const val LONGEST = 2_000
        private const val HEAR_MS = 30_000L
        fun linked(text: String) = text.contains("dictator://clipboard/")
    }
}
