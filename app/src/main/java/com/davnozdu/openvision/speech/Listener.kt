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
    private val onUtterance: (text: String, language: String) -> Unit,
    private val onError: (String) -> Unit,
) {
    @Volatile private var running = true
    @Volatile private var resetAsked = false
    @Volatile private var languages = RUSSIAN
    /** By which our own recording is told from that of another app; 0 before it has begun. */
    @Volatile var session = 0; private set
    private val worker = thread(name = "listener") { run() }

    /** Forget what was heard until now: after the assistant's own voice. */
    fun reset() { resetAsked = true }

    /** Several languages at once cost as many times the work, so all three are on only while translating. */
    fun translate(on: Boolean) { languages = if (on) ALL else RUSSIAN; resetAsked = true }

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
    private fun anew(asr: NativeAsr) = languages.let { asr.reset(it, if (it == RUSSIAN) hints else "") }

    private fun listen(asr: NativeAsr, mic: AudioRecord, exact: Precise?) {
        // 80 ms: the noise suppression of the phone (NoiseAnd) works by 40 ms and gives whole blocks back without delay.
        val chunk = ShortArray(NativeAsr.RATE * 80 / 1000)
        val assembler = UtteranceAssembler(LocalCommand::graceMs)
        val sound = PhraseSound()
        fun twice(text: String) = exact != null && languages == RUSSIAN && !sound.tooLong && worth(text)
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
                sound.clear(); exact?.forget()
            }
            sinceReset += n
            if (exact != null) sound.add(chunk, n, assembler.live.isNotEmpty())
            var level = 0L
            for (i in 0 until n) level += abs(chunk[i].toInt())
            var utterance = assembler.accept(asr.push(chunk, n), n * 1000 / NativeAsr.RATE, (level / n).toInt())
            if (utterance == null && assembler.stuck) {
                Log.i(TAG, "the phrase is whole, not waiting for more")
                utterance = assembler.close(asr.finish())
                anew(asr); sinceReset = 0
            }
            if (resetAsked) continue
            if (utterance == null) assembler.resting?.let { if (twice(it)) exact!!.ahead(it, sound::all) }
            val live = assembler.live
            if (utterance != null) {
                Pace.heard(if (wordAt != 0L) wordAt else SystemClock.elapsedRealtime())
                wordAt = 0L
                if (twice(utterance)) utterance = choose(utterance, exact!!.finish(utterance, sound::all))
                sound.next(); exact?.forget()
                if (resetAsked) continue
                onUtterance(utterance, assembler.language)
            }
            if (live != shown) { if (live.isNotEmpty()) wordAt = SystemClock.elapsedRealtime(); shown = live; onLive(live) }
        }
    }

    private companion object {
        const val TAG = "Listener"
        const val RUSSIAN = "ru"
        const val ALL = "ru,en,uk"
        const val MAX_SESSION = NativeAsr.RATE * 60 * 5
    }
}
