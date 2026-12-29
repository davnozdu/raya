package com.davnozdu.openvision.translate

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import android.util.Log
import com.davnozdu.openvision.Idle
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Translates on the phone, for Raya herself and for the keyboard of the same owner. It has a process of its own: the model takes a gigabyte and a half,
 * and it goes with the process as soon as nobody is connected; nor does Raya fall with it. */
class TranslatorService : Service() {
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val interpreter by lazy { Interpreter(applicationContext) }
    private val idle by lazy { Idle("Translator", CoroutineScope(thread + SupervisorJob()), IDLE_MS, interpreter::shut) }
    /** The last thing that each of them asked: a newer one takes its place. */
    private val work = HashMap<IBinder, Job>()
    private val door = Messenger(Handler(Looper.getMainLooper()) { hear(it); true })

    override fun onCreate() { super.onCreate(); living.incrementAndGet() }
    override fun onBind(intent: Intent): IBinder = door.binder

    private fun hear(message: Message) {
        val back = message.replyTo ?: return
        if (!known(message.sendingUid)) { Log.w(TAG, "a stranger asks: ${message.sendingUid}"); return }
        val number = message.arg1
        val asked = message.data
        when (message.what) {
            Bridge.HELLO -> {
                val ready = TranslatorModel.here(this)
                back.tell(Bridge.STATE, number) {
                    putInt("version", Bridge.VERSION)
                    putBoolean(Bridge.READY, ready)
                    putString(Bridge.LANGUAGES, Lang.entries.joinToString(",") { it.code })
                }
                if (ready && asked.getBoolean(Bridge.WARM)) main.launch {
                    try { withContext(thread) { interpreter.open(); idle.used(this@TranslatorService) } } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w(TAG, "not warmed", e) } catch (e: LinkageError) { Log.w(TAG, "no engine", e) }
                }
            }
            Bridge.CANCEL -> work.remove(back.binder)?.cancel()
            Bridge.TRANSLATE -> {
                work.remove(back.binder)?.cancel()
                work[back.binder] = main.launch { translate(back, number, asked) }
            }
        }
    }

    private suspend fun translate(back: Messenger, number: Int, asked: Bundle) {
        fun fail(why: String) = back.tell(Bridge.FAILED, number) { putString(Bridge.WHY, why) }
        val text = asked.getString(Bridge.TEXT).orEmpty()
        val to = Lang.of(asked.getString(Bridge.TO))
        val from = Lang.of(asked.getString(Bridge.FROM)) ?: Lang.guess(text) ?: Lang.of(asked.getString(Bridge.HINT))
        if (text.length > Bridge.MOST) return fail(Bridge.TOO_LONG)
        if (from == null || to == null) return fail(Bridge.NO_LANGUAGE)
        if (!TranslatorModel.here(this)) return fail(Bridge.NO_MODEL)
        val parts = asked.getBoolean(Bridge.PARTS)
        try {
            val result = if (from == to) text else withContext(thread) {
                val job = this
                try { interpreter.translate(text, from, to, { job.isActive }) { if (parts) back.tell(Bridge.PART, number) { putString(Bridge.TEXT, it) } } }
                finally { idle.used(this@TranslatorService) }
            }
            back.tell(Bridge.DONE, number) {
                putString(Bridge.TEXT, result)
                putString(Bridge.FROM, from.code)
                putString(Bridge.TO, to.code)
                putBoolean(Bridge.DOUBT, from != to && Figures.differ(text, result))
                putString(Bridge.UNIT, interpreter.unit)
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w(TAG, "no translation", e); fail(Bridge.BROKEN) } catch (e: LinkageError) { Log.w(TAG, "no engine", e); fail(Bridge.BROKEN) }
    }

    private fun Messenger.tell(what: Int, number: Int, fill: Bundle.() -> Unit) {
        try { send(Message.obtain(null, what, number, 0).apply { data = Bundle().apply(fill) }) } catch (e: RemoteException) { Log.i(TAG, "nobody waits any more") }
    }

    /** Raya herself, or the keyboard with the key of its owner. */
    private fun known(uid: Int) = uid == Process.myUid() || packageManager.hasSigningCertificate(uid, KEYBOARD, PackageManager.CERT_INPUT_SHA256)

    override fun onDestroy() {
        main.cancel()
        living.decrementAndGet()
        // The engine never gives everything back, only the end of the process does.
        thread.executor.execute { interpreter.shut(); if (living.get() == 0) Process.killProcess(Process.myPid()) }
        super.onDestroy()
    }

    private companion object {
        const val TAG = "Translator"
        /** Somebody may stay connected and write nothing. */
        const val IDLE_MS = 120_000L
        val thread = Executors.newSingleThreadExecutor { Thread(it, "translator") }.asCoroutineDispatcher()
        val living = AtomicInteger()
        val KEYBOARD = "8b0badb939fef3895d61afb002428e4d39b7bea17b2581a791947622b5cb62b3".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
