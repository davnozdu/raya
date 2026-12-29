package com.davnozdu.openvision.translate

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The way to [TranslatorService] from Raya's own windows. */
object Translator {
    /** [doubt]: a number or a currency of the text is not in the translation. [unit]: where it was made. */
    data class Done(val text: String, val from: Lang, val to: Lang, val doubt: Boolean, val unit: String)

    /** Longer than any text takes: only for a process that hangs. */
    private const val PATIENCE = 180_000L
    /** The next text often comes soon, and loading takes seconds. */
    private const val KEEP_MS = 60_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val turn = Mutex()
    private var leaving: Job? = null
    private var kept: Line? = null

    private class Line : ServiceConnection {
        val door = CompletableDeferred<Messenger?>()
        var number = 0
        /** Its process is gone, or does not answer. */
        var dead = false
        var waiting: CompletableDeferred<Bundle?>? = null
        var onPart: (String) -> Unit = {}
        val ear = Messenger(Handler(Looper.getMainLooper()) { m ->
            if (m.arg1 == number) when (m.what) {
                Bridge.PART -> onPart(m.data.getString(Bridge.TEXT).orEmpty())
                Bridge.DONE, Bridge.FAILED -> waiting?.complete(m.data)
            }
            true
        })
        override fun onServiceConnected(name: ComponentName, binder: IBinder) { door.complete(Messenger(binder)) }
        override fun onServiceDisconnected(name: ComponentName) { lost() }
        override fun onBindingDied(name: ComponentName) { lost() }
        override fun onNullBinding(name: ComponentName) { lost() }
        fun lost() { dead = true; door.complete(null); waiting?.complete(null) }
    }

    /** [onPart] gets everything written so far. Throws an [IOException] that can be shown. */
    suspend fun translate(context: Context, text: String, to: Lang, from: Lang? = null, onPart: (String) -> Unit = {}): Done = withContext(Dispatchers.Main.immediate) {
        turn.withLock {
            leaving?.cancel()
            val app = context.applicationContext
            if (kept?.dead == true) leave(app)
            val line = kept ?: Line().also {
                app.bindService(Intent(app, TranslatorService::class.java), it, Context.BIND_AUTO_CREATE)
                kept = it
            }
            val answer = CompletableDeferred<Bundle?>()
            try {
                line.number++
                line.waiting = answer
                line.onPart = onPart
                val door = withTimeoutOrNull(10_000) { line.door.await() } ?: throw IOException("Переводчик не запустился")
                door.send(Message.obtain(null, Bridge.TRANSLATE, line.number, 0).apply {
                    data = Bundle().apply { putString(Bridge.TEXT, text); putString(Bridge.TO, to.code); putString(Bridge.FROM, from?.code); putBoolean(Bridge.PARTS, true) }
                    replyTo = line.ear
                })
                val done = try { withTimeoutOrNull(PATIENCE) { answer.await() } } catch (e: CancellationException) {
                    runCatching { door.send(Message.obtain(null, Bridge.CANCEL, line.number, 0).apply { replyTo = line.ear }) }
                    throw e
                } ?: throw IOException("Переводчик остановился").also { line.dead = true }
                done.getString(Bridge.WHY)?.let { why ->
                    throw IOException(when (why) {
                        Bridge.NO_MODEL -> "Модель переводчика не скачана"
                        Bridge.NO_LANGUAGE -> "Не удалось понять, на каком языке текст"
                        Bridge.TOO_LONG -> "Текст слишком длинный для переводчика"
                        else -> "Переводчик не справился"
                    })
                }
                Done(done.getString(Bridge.TEXT).orEmpty(), Lang.of(done.getString(Bridge.FROM)) ?: to, Lang.of(done.getString(Bridge.TO)) ?: to, done.getBoolean(Bridge.DOUBT), done.getString(Bridge.UNIT).orEmpty())
            } catch (e: RemoteException) { line.dead = true; throw IOException("Переводчик остановился", e) } finally {
                line.waiting = null
                line.onPart = {}
                if (line.dead) leave(app) else leaving = scope.launch { delay(KEEP_MS); leave(app) }
            }
        }
    }

    private fun leave(app: Context) {
        kept?.let { app.unbindService(it) }
        kept = null
    }
}
