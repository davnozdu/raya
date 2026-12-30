package com.davnozdu.openvision.speech

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.davnozdu.openvision.text.LocalCommand
import com.davnozdu.openvision.text.Scrap
import com.davnozdu.openvision.text.SecondEar
import kotlin.concurrent.thread
import kotlin.math.abs

/** Keeps the microphone open and turns speech into utterances, all on one thread of its own. */
class Listener(
    private val models: SpeechModels,
    private val headset: AudioDeviceInfo?,
    /** Words that are likely to be said. */
    private val hints: String,
    /** The exact hearing of whole phrases, when its model is here. */
    private val precise: (() -> Precise)?,
    /** Whether this phrase is worth hearing twice. */
    private val worth: (String) -> Boolean,
    /** Which of the two texts is right. */
    private val choose: (first: String, second: String?) -> String,
    private val onSound: (pcm: ShortArray, n: Int) -> Unit,
    private val onReady: () -> Unit,
    private val onLive: (String) -> Unit,
    /** [joined]: the phrase before it was only its beginning and is a part of [text]. */
    private val onUtterance: (text: String, language: String, joined: Boolean) -> Unit,
    private val onError: (String) -> Unit,
    /** The last phrase has not been answered yet: who speaks now adds to it. */
    private val unanswered: () -> Boolean = { false },
    /** Somebody looks at the words while they are being said. */
    private val watched: () -> Boolean = { false },
    /** Not only the owner talks, and every voice counts. */
    private val everyone: () -> Boolean = { false },
) {
    @Volatile private var running = true
    @Volatile private var resetAsked = false
    @Volatile private var languages = RUSSIAN
    @Volatile private var ear: ((ShortArray) -> Unit)? = null
    /** By which our own recording is told from that of another app; 0 before it has begun. */
    @Volatile var session = 0; private set
    private val worker = thread(name = "listener") { run() }

    /** Forget what was heard until now: after the assistant's own voice. */
    fun reset() { resetAsked = true }

    /** Several languages at once cost as many times the work, so all three are on only while translating. With an [ear], that of the keyboard, the engine
     * here only helps to tell where a phrase ends, and the sound of the phrase is handed over; it is called on the thread of the listener. */
    fun translate(on: Boolean, ear: ((ShortArray) -> Unit)? = null) { this.ear = if (on) ear else null; languages = if (on && ear == null) ALL else RUSSIAN; resetAsked = true }

    /** Without [wait] it lets go of the microphone a moment later by itself. */
    fun stop(wait: Boolean = true) { running = false; if (wait) worker.join(3000) }

    @SuppressLint("MissingPermission") // the service starts only with RECORD_AUDIO granted
    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        var recorder: AudioRecord? = null
        var exact: Precise? = null
        try {
            val source = if (headset != null) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION
            // A long buffer: one re-decode of a phrase may take over half a second.
            recorder = AudioRecord.Builder().setAudioSource(source)
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(NativeAsr.RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                .setBufferSizeInBytes(NativeAsr.RATE * 2 * 5).build()
            val mic = recorder!!
            session = mic.audioSessionId
            if (headset != null) mic.preferredDevice = headset
            mic.startRecording()
            check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Микрофон занят" }
            onReady()
            exact = precise?.invoke()
            // Loading takes a third of a second: what is said meanwhile waits in the buffer of the microphone.
            NativeAsr(models.asr, models.vad, threads = 2).use { asr -> anew(asr); listen(asr, mic, exact) }
        } catch (t: Throwable) {
            Log.e(TAG, "listening failed", t)
            if (running) onError(t.message ?: "Ошибка микрофона")
        } finally {
            recorder?.runCatching { stop() }
            recorder?.release()
            exact?.close()
        }
    }

    /** The hints are for commands in Russian; a talk that is translated is about anything. */
    private fun anew(asr: NativeAsr) = languages.let { asr.reset(it, if (it == RUSSIAN && ear == null) hints else "") }

    private fun listen(asr: NativeAsr, mic: AudioRecord, exact: Precise?) {
        // 80 ms: the noise suppression of the phone (NoiseAnd) works by 40 ms and gives whole blocks back without delay.
        val chunk = ShortArray(NativeAsr.RATE * 80 / 1000)
        val assembler = UtteranceAssembler(LocalCommand::graceMs)
        val sound = PhraseSound()
        val loud = Loud()
        val louder = Louder()
        /** The phrase before this one, while it may turn out to go on, and how long ago it was taken for whole. */
        var before = ""
        var sinceBefore = 0
        var joined = false
        // «Стоп» right after a question is not the rest of it.
        fun rest(text: String) = joined && text.isNotEmpty() && !SecondEar.needless(text)
        fun whole(text: String) = if (rest(text)) Scrap.join(before, text) else text
        fun pcm() = if (joined && sound.joins) sound.joined(assembler.tail) else sound.all(assembler.tail)
        var glancedAt = 0
        fun twice(text: String) = exact != null && ear == null && languages == RUSSIAN && !sound.tooLong && !(joined && !sound.joins) && worth(text)
        /** What was corrected last, not to do it with every piece of sound. */
        var seen: Pair<String, String>? = null
        var seenFor = ""
        var corrected = ""
        var said = ""
        var shown = ""
        var sinceReset = 0
        var wordAt = 0L
        while (running) {
            val n = mic.read(chunk, 0, chunk.size)
            if (n <= 0) error("Микрофон отключился ($n)")
            onSound(chunk, n)
            // A session keeps state for as long as it lives; start afresh now and then while nobody speaks.
            if (resetAsked || (sinceReset > MAX_SESSION && assembler.live.isEmpty())) {
                resetAsked = false; sinceReset = 0
                anew(asr); assembler.reset(); assembler.language = "ru"
                sound.clear(); loud.next(); exact?.forget()
                before = ""; joined = false; glancedAt = 0
            }
            sinceReset += n
            val other = ear
            if (exact != null || other != null) sound.add(chunk, n, assembler.live.isNotEmpty() || other != null && loud.speaking)
            var level = 0L
            for (i in 0 until n) level += abs(chunk[i].toInt())
            assembler.everyone = languages != RUSSIAN || everyone()
            var utterance = assembler.accept(asr.push(louder.of(chunk, n), n), n * 1000 / NativeAsr.RATE, (level / n).toInt())
            if (utterance == null && assembler.stuck) {
                Log.i(TAG, "the phrase is whole, not waiting for more")
                utterance = assembler.close(asr.finish())
                anew(asr); sinceReset = 0
            }
            if (resetAsked) continue
            if (other != null) {
                val silent = loud.accept((level / n).toInt(), n * 1000 / NativeAsr.RATE)
                val over = silent || utterance != null || sound.long
                if (over) {
                    // Whichever of the two has noticed the end, the other must not find the same phrase once more.
                    if (utterance == null) { anew(asr); assembler.reset(); sinceReset = 0 }
                    loud.next()
                    other(sound.all())
                    sound.next()
                }
                // Its words are those of another language written in Russian: only that somebody speaks is shown.
                val seen = if (!over && (loud.speaking || assembler.live.isNotEmpty())) "…" else ""
                if (seen != shown) { shown = seen; onLive(seen) }
                continue
            }
            // A pause was taken for the end, but the owner goes on, and there is no answer yet: both halves are one question.
            if (before.isNotEmpty() && !joined) {
                sinceBefore += n
                if (sinceBefore > GO_ON) { before = ""; sound.part() }
                else if ((assembler.voiced >= VOICE_MS || utterance != null) && (exact == null || sound.joins) && unanswered()) { joined = true; exact?.forget(); Log.i(TAG, "the phrase goes on") }
            }
            val heard = whole(assembler.live)
            var live = heard
            if (utterance != null) {
                Pace.heard(if (wordAt != 0L) wordAt else SystemClock.elapsedRealtime())
                wordAt = 0L
                Log.i(TAG, "a phrase of ${sound.ms} ms, joined: $joined, ${assembler.loudness}")
                val both = rest(utterance)
                if (!both) joined = false
                utterance = whole(utterance)
                if (twice(utterance)) utterance = choose(utterance, exact!!.finish(utterance, ::pcm))
                sound.next(both); exact?.forget()
                before = utterance; sinceBefore = 0; joined = false; glancedAt = 0
                if (resetAsked) continue
                onUtterance(utterance, assembler.language, both)
            } else if (exact != null && heard.isNotEmpty() && twice(heard)) {
                if (assembler.resting != null) exact.ahead(heard, ::pcm) else {
                    exact.goesOn()
                    // The live engine mishears every tenth word, and more from afar: who looks sees them put right while still speaking.
                    if (sound.ms - glancedAt >= GLANCE_MS && sound.ms <= GLANCED_MS && watched()) { glancedAt = sound.ms; exact.glance(heard, ::pcm) }
                }
                val now = exact.seen
                if (now != null) {
                    if (now !== seen || heard != seenFor) { seen = now; seenFor = heard; corrected = choose(heard, SecondEar.corrected(now.second, now.first, heard)) }
                    live = corrected
                }
            }
            if (heard != said) { if (heard.isNotEmpty()) wordAt = SystemClock.elapsedRealtime(); said = heard }
            if (live != shown) { shown = live; onLive(live) }
        }
    }

    private companion object {
        const val TAG = "Listener"
        const val RUSSIAN = "ru"
        const val ALL = "ru,en,uk"
        const val MAX_SESSION = NativeAsr.RATE * 60 * 5
        /** So long after its end a phrase may still go on. */
        const val GO_ON = NativeAsr.RATE * 5 / 2
        const val VOICE_MS = 240
        const val GLANCE_MS = 1300
        /** A longer phrase would cost too much to be heard again and again. */
        const val GLANCED_MS = 12_000
    }
}
