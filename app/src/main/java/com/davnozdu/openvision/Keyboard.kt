package com.davnozdu.openvision

import android.app.Activity
import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** The keyboard «Dictator» of the same owner. Each of the two knows the other by the key. */
object Keyboard {
    const val APP = "io.github.davnozdu.dictator"
    private const val TAG = "Keyboard"
    private val KEY = "8b0badb939fef3895d61afb002428e4d39b7bea17b2581a791947622b5cb62b3".chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    fun here(context: Context) = context.packageManager.hasSigningCertificate(APP, KEY, PackageManager.CERT_INPUT_SHA256)
    fun isIt(context: Context, uid: Int) = context.packageManager.hasSigningCertificate(uid, KEY, PackageManager.CERT_INPUT_SHA256)

    /** The name of the app in whose field one is writing; null: in none, or with another keyboard. */
    suspend fun field(context: Context): String? = ask(context, ASK_MS)?.first?.let { app ->
        try { context.packageManager.run { getApplicationLabel(getApplicationInfo(app, 0)).toString() } } catch (e: PackageManager.NameNotFoundException) { app }
    }

    /** Into that field; it is never sent. [instead]: in the place of what was written there last. False: the field is gone, and the text is in the clipboard. */
    suspend fun write(context: Context, text: String, instead: Boolean): Boolean {
        if (ask(context, WRITE_MS) { putExtra(Intent.EXTRA_TEXT, text).putExtra("instead", instead) }?.first != null) return true
        Log.i(TAG, "no field, into the clipboard")
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Рая", text))
        return false
    }

    /** Tells it what the owner has taught and gets all names and words that it knows; null: it did not answer. */
    suspend fun words(context: Context, learn: List<String>, forget: List<String>): List<String>? =
        ask(context, WORDS_MS) { putStringArrayListExtra("words", ArrayList(learn)).putStringArrayListExtra("forget", ArrayList(forget)) }?.second?.getStringArrayList("words")

    private suspend fun ask(context: Context, patience: Long, what: Intent.() -> Unit = {}): Pair<String?, Bundle?>? {
        // Before Android 14 the keyboard could not tell who asks.
        if (Build.VERSION.SDK_INT < 34 || !here(context)) return null
        val answer = CompletableDeferred<Pair<String?, Bundle?>?>()
        val back = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { answer.complete(if (resultCode == Activity.RESULT_OK) resultData to getResultExtras(false) else null) }
        }
        val asked = Intent().setClassName(APP, "dev.patrickgold.florisboard.dictate.RayaFieldReceiver").addFlags(Intent.FLAG_RECEIVER_FOREGROUND).apply(what)
        try {
            context.sendOrderedBroadcast(asked, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(), back,
                Handler(Looper.getMainLooper()), Activity.RESULT_CANCELED, null, null)
        } catch (e: RuntimeException) { Log.w(TAG, "not asked", e); return null }
        return withTimeoutOrNull(patience) { answer.await() }
    }

    /** It is asked before every question to the AI, and that must not wait. */
    private const val ASK_MS = 400L
    private const val WRITE_MS = 3_000L
    private const val WORDS_MS = 6_000L
}
