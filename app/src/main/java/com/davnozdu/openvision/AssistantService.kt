package com.davnozdu.openvision

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.davnozdu.openvision.camera.GlassesCamera
import com.davnozdu.openvision.camera.PhoneCamera
import com.davnozdu.openvision.camera.Photo
import com.davnozdu.openvision.speech.AudioRoute
import com.davnozdu.openvision.speech.Listener
import com.davnozdu.openvision.speech.Pace
import com.davnozdu.openvision.speech.SoundFocus
import com.davnozdu.openvision.speech.Speaker
import com.davnozdu.openvision.speech.Precise
import com.davnozdu.openvision.speech.PreciseModel
import com.davnozdu.openvision.speech.SpeechModels
import com.davnozdu.openvision.text.Hints
import com.davnozdu.openvision.text.Misheard
import com.davnozdu.openvision.text.SecondEar
import com.davnozdu.openvision.text.WakePhrase
import com.davnozdu.openvision.tools.Player
import com.davnozdu.openvision.ui.TalkPanel
import android.os.PowerManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Keeps the assistant alive with the screen off. */
class AssistantService : LifecycleService() {
    private var assistant: Assistant? = null
    private var listener: Listener? = null
    private var speaker: Speaker? = null
    private var panel: TalkPanel? = null
    private var route: AudioRoute? = null
    private var starting = false
    private var listenAtOnce = false
    /** Called for one talk only, by somebody who keeps her off: she goes when it is over. */
    private var visiting = false
    /** Called by the button of the keyboard before she was on: what was selected there. */
    private var keys: String? = null
    /** The finger was on that button before she was on. */
    private var soon = false
    /** A picture that was shown before she was on. */
    private var shownFirst: Pair<Photo, String>? = null
    private var wanted = false
    private var allLanguages = false
    /** Where the phrases of a translated talk go when the keyboard understands more than she does. */
    private var otherEar: ((ShortArray) -> Unit)? = null
    private val changing = Mutex()
    private var ready: Pair<SpeechModels, Settings>? = null
    private var buttons: MediaSession? = null
    private val focus by lazy { SoundFocus(this, ::othersListen) }
    /** Until another app has listened to the end. */
    private var waiting: Job? = null
    /** When the microphone last failed. */
    private var failedAt = 0L
    /** It rings: the headset and its microphone belong to the call. */
    private val ringing = AudioManager.OnModeChangedListener {
        if (it == AudioManager.MODE_IN_CALL) Player.callBegan() else if (it == AudioManager.MODE_NORMAL) Player.callEnded(this)
        if (it == AudioManager.MODE_RINGTONE || it == AudioManager.MODE_IN_CALL) assistant?.giveWay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            STOP -> { Settings(this).stay = false; stopSelf() }
            TAP -> assistant?.tap()
            CALL -> assistant?.call()
            RECORD -> assistant?.record(!Assistant.state.value.recording)
            ON_AIR -> assistant?.onAir(Assistant.state.value.onAir.isEmpty())
            CAMERA -> assistant?.cameraMode(!Assistant.state.value.cameraOn)
            MEETING -> assistant?.meeting(!Assistant.state.value.meeting)
            DICTATE -> assistant?.dictate(Assistant.state.value.dictating == 0L)
            REMIND -> assistant?.remind(intent.getStringExtra(TEXT).orEmpty())
            TRANSLATE -> assistant?.translator(!Assistant.state.value.translating)
            PICTURE -> intent.data?.let { uri ->
                val about = intent.getStringExtra(TEXT).orEmpty()
                val brain = assistant
                if (brain != null) brain.show(Photo.of(this, uri), about) else { shownFirst = Photo.of(this, uri) to about; if (!starting) { starting = true; begin() } }
            }
            READY -> { Pace.touched(intent.getLongExtra(TOUCHED, 0)); ready() }
            KEYBOARD -> { Pace.touched(intent.getLongExtra(TOUCHED, 0)); keyboard(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()) }
            // Called while it is there already: a call is a tap.
            else -> if (starting) { if (intent?.getBooleanExtra(LISTEN, false) == true) assistant?.call() ?: run { listenAtOnce = true } } else {
                starting = true
                listenAtOnce = intent?.getBooleanExtra(LISTEN, false) == true
                visiting = intent?.getBooleanExtra(VISIT, false) == true && !Settings(this).stay
                begin()
            }
        }
        return START_NOT_STICKY
    }

    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** The button of the keyboard: its owner stays in the app and goes on typing. The keyboard is on the screen, so the microphone is given at once. */
    private fun keyboard(selected: String) {
        val brain = assistant
        when {
            Callee.onThePhone(this) -> {
                Log.i("AssistantService", "a call is on, not now")
                // Whoever is started in this way must first show a notification, even to go at once.
                if (!starting) { foreground(); stopSelf() }
            }
            brain != null -> { panel?.typing = true; brain.typing(selected) }
            starting -> keys = selected
            else -> { starting = true; keys = selected; visiting = !Settings(this).stay; begin() }
        }
    }

    /** The finger is still on that button: the microphone opens already, and closes again when nothing comes of it. */
    private fun ready() {
        val brain = assistant
        when {
            Callee.onThePhone(this) -> if (!starting) { foreground(); stopSelf() }
            brain != null -> brain.ready()
            else -> { soon = true; if (!starting) { starting = true; visiting = !Settings(this).stay; begin() } }
        }
    }

    private fun foreground(): Boolean {
        // Android rejects a type whose permission is missing.
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (granted(Manifest.permission.CAMERA)) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        if (granted(Manifest.permission.BLUETOOTH_CONNECT)) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        try {
            ServiceCompat.startForeground(this, 1, notification(), type)
        } catch (e: RuntimeException) { // SecurityException, ForegroundServiceStartNotAllowedException
            Log.e("AssistantService", "cannot start", e)
            fail("Android не дал запустить помощника. Откройте приложение и попробуйте снова.")
            return false
        }
        return true
    }

    private fun begin() {
        if (!foreground()) return
        Assistant.state.value = AssistantState(stage = Stage.LOADING)
        if (!visiting) Settings(this).stay = true
        lifecycleScope.launch {
            val models = SpeechModels(this@AssistantService)
            try {
                withContext(Dispatchers.IO) { models.unpack() }
            } catch (e: Exception) {
                Log.e("AssistantService", "models", e)
                fail("Не удалось распаковать модели речи: ${e.message}")
                return@launch
            }
            val settings = Settings(this@AssistantService)
            if (settings.precise) launch { PreciseModel.borrow(this@AssistantService) }
            val voice = Speaker(lifecycleScope, models).also { speaker = it }
            voice.voice = settings.voice
            voice.speed = settings.speedPercent / 100f
            val phone = PhoneCamera(this@AssistantService, this@AssistantService)
            val camera = if (settings.glassesCamera) GlassesCamera(this@AssistantService, lifecycleScope, large = settings.sharpVideo, closer = settings.photoCloser) else phone
            val brain = Assistant(this@AssistantService, lifecycleScope, settings, camera, phone, voice, { listener?.reset() }, { on, ear -> allLanguages = on; otherEar = ear; listener?.translate(on, ear) }, ::microphone).also { assistant = it }
            // A tap on the touchpad arrives as the headset's play/pause button.
            buttons = MediaSession(this@AssistantService, "buttons").apply {
                setCallback(object : MediaSession.Callback() {
                    override fun onPlay() = brain.tap()
                    override fun onPause() = brain.tap()
                })
                setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)
                    .setState(PlaybackState.STATE_PAUSED, 0, 0f).build())
            }
            // She plays nothing: a watch or a car would show a player for ever. She stands there, paused, only while there is a headset to be touched.
            launch { GestureService.near.collect { near -> buttons?.isActive = near ?: true } }
            ready = models to settings
            // The phone's noise suppression (NoiseAnd) knows its owner's voice. In a talk with her strangers are silenced, but a translation,
            // a meeting, a dictaphone and a film are about everybody.
            var heard = ""
            fun hear(whom: String) {
                if (whom == heard) return
                heard = whom
                try { android.system.Os.setenv("NOISEAND_GATE", whom, true) } catch (e: android.system.ErrnoException) { Log.w("AssistantService", "gate", e) }
            }
            hear("mild")
            launch { Assistant.state.map { (it.translating || it.meeting || it.dictating != 0L || it.recording || it.onAir.isNotEmpty()) to it.stage }.distinctUntilChanged()
                .collect { (all, _) -> hear(if (all) "open" else if (settings.onlyMe) "full" else "mild") } }
            panel = TalkPanel(this@AssistantService, lifecycleScope, settings).also { it.typing = keys != null }
            getSystemService(AudioManager::class.java).addOnModeChangedListener(mainExecutor, ringing)
            launch {
                Assistant.state.map { it.stage == Stage.LISTENING || it.stage == Stage.THINKING || it.stage == Stage.SPEAKING || it.looking }.distinctUntilChanged().collectLatest { talking ->
                    // Music comes back once the call channel is closed: before that it would sound like a telephone.
                    if (talking) focus.take() else { delay(800); focus.give() }
                }
            }
            brain.start()
            if (visiting) launch {
                Assistant.state.map { it.stage == Stage.WAITING && !it.looking && !it.translating && !it.meeting && !it.recording && !it.cameraOn && it.dictating == 0L && it.onAir.isEmpty() }
                    .distinctUntilChanged().collectLatest { idle -> if (idle) { delay(VISIT_MS); Log.i("AssistantService", "the visit is over"); stopSelf() } }
            }
            if (settings.alwaysListen && !visiting) microphone(true)
            val first = shownFirst
            val selected = keys
            if (first != null) { shownFirst = null; brain.show(first.first, first.second) } else if (selected != null) { keys = null; brain.typing(selected) } else if (listenAtOnce) brain.call() else if (soon) brain.ready()
        }
    }

    /** Opens or closes the microphone; the last wish wins, and changes never overlap. */
    private fun microphone(on: Boolean) {
        if (wanted == on) return
        wanted = on
        lifecycleScope.launch { changing.withLock { if (wanted && listener == null) open() else if (!wanted) close() } }
    }

    private fun open() {
        val (models, settings) = ready ?: return
        val brain = assistant ?: return
        val audio = AudioRoute(this, ::hungUp).also { route = it }
        val headset = audio.open(settings.glassesMic, settings.headphones)
        speaker?.headset = audio.headset
        speaker?.prepare()
        val wake = WakePhrase(settings.wakePhrases)
        lifecycleScope.launch { Words.meet(this@AssistantService, settings) }
        fun main(action: suspend () -> Unit) { lifecycleScope.launch { action() } }
        listener = Listener(models, audio.headset, Hints.of(settings.wakePhrases),
            precise = if (settings.precise && PreciseModel.here(this)) ({ Precise(this) { Hints.of(settings.wakePhrases).split(' ') + settings.ownWords.all } }) else null,
            // Only what is said to her: while she waits to be called, the talk nearby must not cost twice; while she speaks only a few words count,
            // and a dictaphone waits for one phrase alone.
            worth = { text -> Assistant.state.value.let { it.dictating == 0L && (it.stage == Stage.LISTENING || it.stage != Stage.THINKING && it.stage != Stage.SPEAKING && (it.meeting || wake.strip(Misheard.mend(text)) != null)) } && !SecondEar.needless(text) },
            choose = { first, second -> SecondEar.choose(first, second, wake) },
            onSound = { pcm, n -> brain.onSound(pcm, n) },
            onReady = { Pace.opening("recording"); main {
                if (audio.headset?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) withTimeoutOrNull(1500) { audio.connected.await() }
                if (wanted) {
                    val name = headset ?: if (settings.glassesMic) "Телефон (очки не найдены)" else "Телефон"
                    Assistant.state.update { it.copy(microphone = name) }
                    brain.onMicrophone()
                }
            } },
            onLive = { main { if (wanted) brain.onLive(it) } },
            onUtterance = { text, language, joined -> main { if (wanted) brain.onUtterance(text, language, joined) } },
            onError = { main { broken(it) } },
            unanswered = brain::unanswered,
            watched = { TalkPanel.seen && getSystemService(PowerManager::class.java).isInteractive },
            everyone = { Assistant.state.value.let { it.meeting || it.translating } }).also { if (allLanguages) it.translate(true, otherEar) }
    }

    /** Another app may take the microphone for a moment, or the headset goes away: it is opened anew once; when that does not help,
     * the talk is over, but she stays and can be called again. */
    private suspend fun broken(why: String) {
        val again = SystemClock.elapsedRealtime() - failedAt > 10_000
        failedAt = SystemClock.elapsedRealtime()
        Log.w("AssistantService", "microphone: $why, once more: $again")
        if (!again) {
            assistant?.enough()
            wanted = false
            Assistant.state.update { it.copy(error = why) }
        }
        changing.withLock { close(); if (wanted) { delay(400); if (wanted) open() } }
    }

    /** Somebody asks for silence, and not for a sound but to listen: the keyboard, a voice message, a video. What is dictated there is not
     * said to her, and she must not take it for a command. */
    private fun othersListen() {
        // Broken off, it would not open the microphone again.
        if (waiting?.isActive == true) return
        val audio = getSystemService(AudioManager::class.java)
        fun others() = (listener?.session ?: 0).let { own -> audio.activeRecordingConfigurations.any { it.clientAudioSessionId != own } }
        waiting = lifecycleScope.launch {
            // The microphone is opened a moment after the silence has been asked for.
            var tries = 0
            while (!others()) { if (++tries > 15) return@launch; delay(100) }
            Log.i("AssistantService", "somebody else listens")
            assistant?.giveWay()
            // Where she hears all the time, she would hear this too.
            val now = Assistant.state.value
            if (!wanted || visiting || !Settings(this@AssistantService).alwaysListen || now.meeting || now.recording || now.dictating != 0L) return@launch
            microphone(false)
            do { delay(500) } while (others())
            microphone(true)
        }
    }

    private fun hungUp() {
        Log.i("AssistantService", "hung up on the glasses")
        assistant?.enough()
        // A recording or a translation goes on and needs its microphone back.
        if (wanted) lifecycleScope.launch { changing.withLock { if (wanted) { close(); open() } } }
    }

    private suspend fun close() {
        Assistant.state.update { it.copy(microphone = "") }
        val old = listener ?: return
        listener = null
        withContext(Dispatchers.IO) { old.stop() }
        speaker?.headset = null
        route?.close(); route = null
    }

    private fun fail(message: String) {
        Assistant.state.value = AssistantState(error = message)
        stopSelf()
    }

    override fun onDestroy() {
        if (ready != null) getSystemService(AudioManager::class.java).removeOnModeChangedListener(ringing)
        panel?.close()
        buttons?.release()
        focus.give()
        assistant?.close()
        speaker?.close()
        listener?.stop(wait = false)
        route?.close()
        Assistant.state.update { it.copy(stage = Stage.OFF, live = "", cameraOn = false, translating = false, recording = false, meeting = false, microphone = "", onAir = "", dictating = 0) }
        super.onDestroy()
    }

    private fun notification() = NotificationCompat.Builder(this, CHANNEL).also {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Помощник", NotificationManager.IMPORTANCE_LOW))
    }.setSmallIcon(R.drawable.ic_glasses).setContentTitle("Помощник включён").setOngoing(true)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .addAction(0, "Спросить", PendingIntent.getService(this, 2, intent(this, TAP), PendingIntent.FLAG_IMMUTABLE))
        .addAction(0, "Выключить", PendingIntent.getService(this, 1, intent(this, STOP), PendingIntent.FLAG_IMMUTABLE)).build()

    companion object {
        private const val CHANNEL = "assistant"
        private const val STOP = "stop"
        private const val TAP = "tap"
        private const val CALL = "call"
        private const val TRANSLATE = "translate"
        private const val RECORD = "record"
        private const val ON_AIR = "on_air"
        private const val CAMERA = "camera"
        private const val MEETING = "meeting"
        private const val DICTATE = "dictate"
        private const val REMIND = "remind"
        private const val TEXT = "text"
        /** Known to the keyboard «Dictator». */
        private const val KEYBOARD = "com.davnozdu.openvision.KEYBOARD"
        private const val READY = "com.davnozdu.openvision.READY"
        /** When the finger came down, by the clock of the phone. */
        private const val TOUCHED = "com.davnozdu.openvision.TOUCHED"
        private const val LISTEN = "listen"
        private const val VISIT = "visit"
        private const val VISIT_MS = 60_000L
        private const val PICTURE = "picture"

        private fun intent(context: Context, action: String?) = Intent(context, AssistantService::class.java).setAction(action)
        fun start(context: Context, listen: Boolean = false) { ContextCompat.startForegroundService(context, intent(context, null).putExtra(LISTEN, listen)) }
        /** For one talk, that begins at once. */
        fun visit(context: Context) { ContextCompat.startForegroundService(context, intent(context, null).putExtra(LISTEN, true).putExtra(VISIT, true)) }
        fun stop(context: Context) { context.stopService(intent(context, null)) }
        /** From the background Android gives no microphone to a service that the app itself starts, but it does to one started by
         * the root module, which waits for a word in this file: «listen», or «stay» to be there and be silent. */
        fun wake(context: Context, listen: Boolean) {
            word(context, if (listen) "listen" else "stay")
            // Without the module it is worth a try: a visible app may.
            Handler(Looper.getMainLooper()).postDelayed({
                if (Assistant.state.value.stage == Stage.OFF) try { start(context, listen) } catch (e: RuntimeException) { Log.i("AssistantService", "not from the background", e) }
            }, 2500)
        }
        /** The module can wait only for a file that exists. */
        fun prepare(context: Context) { if (!File(context.filesDir, "call").exists()) word(context, "none") }
        /** A word to the root module, see service.sh. */
        fun word(context: Context, word: String) {
            try { File(context.filesDir, "call").writeText(word) } catch (e: IOException) { Log.w("AssistantService", "no word to the module", e) }
        }
        fun call(context: Context) { context.startService(intent(context, CALL)) }
        fun tap(context: Context) { context.startService(intent(context, TAP)) }
        fun translate(context: Context) { context.startService(intent(context, TRANSLATE)) }
        fun record(context: Context) { context.startService(intent(context, RECORD)) }
        fun onAir(context: Context) { context.startService(intent(context, ON_AIR)) }
        fun camera(context: Context) { context.startService(intent(context, CAMERA)) }
        fun meeting(context: Context) { context.startService(intent(context, MEETING)) }
        fun dictate(context: Context) { context.startService(intent(context, DICTATE)) }
        fun remind(context: Context, text: String) { context.startService(intent(context, REMIND).putExtra(TEXT, text)) }
        /** [about]: what is known of it already. */
        fun show(context: Context, picture: Uri, about: String = "") {
            context.startService(intent(context, PICTURE).putExtra(TEXT, about).setData(picture).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }
    }
}
