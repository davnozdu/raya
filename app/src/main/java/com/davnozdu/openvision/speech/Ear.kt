package com.davnozdu.openvision.speech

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
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.os.SharedMemory
import android.system.ErrnoException
import android.system.OsConstants
import android.util.Log
import com.davnozdu.openvision.Keyboard
import java.nio.ByteOrder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The speech models of the keyboard «Dictator», docs/raya-hearing.md of its project; change both together. Raya herself understands Russian, English
 * and Ukrainian, the keyboard may have a model for Czech and others. The main thread only. */
class Ear private constructor(private val app: Context) : ServiceConnection, AutoCloseable {
    private val door = CompletableDeferred<Messenger?>()
    private val waiting = HashMap<Int, CompletableDeferred<Bundle?>>()
    private var number = 0
    private var languages = ""
    private val back = Messenger(Handler(Looper.getMainLooper()) { m -> waiting.remove(m.arg1)?.complete(m.data); true })

    /** Whether it has a model that knows all [languages] of the talk; it is loaded at once, that takes seconds. */
    suspend fun ready(languages: List<String>): Boolean {
        this.languages = languages.joinToString(",")
        return ask(HELLO, HELLO_MS) { putString("languages", this@Ear.languages); putBoolean("warm", true) }?.getBoolean("ready") == true
    }

    /** The words of a phrase, empty when there are none; null: it could not be heard. */
    suspend fun hear(pcm: ShortArray): String? {
        if (pcm.isEmpty()) return ""
        val sound = try { SharedMemory.create("phrase", pcm.size * 2) } catch (e: ErrnoException) { Log.w(TAG, "no memory", e); return null }
        return sound.use {
            val bytes = it.mapReadWrite()
            bytes.order(ByteOrder.nativeOrder()).asShortBuffer().put(pcm)
            SharedMemory.unmap(bytes)
            it.setProtect(OsConstants.PROT_READ)
            ask(HEAR, HEAR_MS) { putParcelable("sound", it); putInt("samples", pcm.size); putString("languages", languages) }?.getString("text")
        }
    }

    /** The exact Russian model, the same file that [PreciseModel] would fetch. */
    suspend fun weights(): ParcelFileDescriptor? = ask(MODEL, HELLO_MS) {}?.getParcelable("file", ParcelFileDescriptor::class.java)

    private suspend fun ask(what: Int, patience: Long, fill: Bundle.() -> Unit): Bundle? = withContext(Dispatchers.Main.immediate) {
        val answer = CompletableDeferred<Bundle?>()
        val mine = ++number
        try {
            withTimeoutOrNull(patience) {
                val to = door.await() ?: return@withTimeoutOrNull null
                waiting[mine] = answer
                to.send(Message.obtain(null, what, mine, 0).apply { data = Bundle().apply(fill); replyTo = back })
                answer.await()
            }.also { if (it == null) Log.w(TAG, "no answer to $what") }
        } catch (e: RemoteException) { Log.w(TAG, "the keyboard is gone", e); null } finally { waiting.remove(mine) }
    }

    override fun onServiceConnected(name: ComponentName, binder: IBinder) { door.complete(Messenger(binder)) }
    override fun onServiceDisconnected(name: ComponentName) = lost()
    override fun onBindingDied(name: ComponentName) = lost()
    override fun onNullBinding(name: ComponentName) = lost()
    private fun lost() { door.complete(null); waiting.values.toList().forEach { it.complete(null) } }

    /** The keyboard keeps its model for some minutes more, and then it goes by itself. */
    override fun close() { lost(); app.unbindService(this) }

    companion object {
        private const val TAG = "Ear"
        private const val HELLO = 1
        private const val HEAR = 2
        private const val MODEL = 3
        private const val HELLO_MS = 3_000L
        /** The first phrase may wait until the model is loaded. */
        private const val HEAR_MS = 20_000L

        /** Null: there is no such keyboard, or it is an older one. What is said near the phone goes to nobody else: it is known by its key. */
        fun open(context: Context): Ear? {
            if (!Keyboard.here(context)) return null
            val app = context.applicationContext
            val ear = Ear(app)
            val there = try {
                app.bindService(Intent().setClassName(Keyboard.APP, "dev.patrickgold.florisboard.dictate.RayaHearingService"), ear, Context.BIND_AUTO_CREATE)
            } catch (e: SecurityException) { Log.w(TAG, "not let in", e); false }
            if (there) return ear
            app.unbindService(ear)
            return null
        }
    }
}
