package com.davnozdu.openvision.tools

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/** The player that sounds now or did last: music, a book, a podcast. Android shows it to those who may read notifications. */
object Player {
    private const val NO_ACCESS = "Для этого включите доступ «Уведомления» в настройках «Раи»."

    /** null: no access. An empty list: nothing was playing. */
    private fun all(context: Context): List<MediaController>? = try {
        context.getSystemService(MediaSessionManager::class.java).getActiveSessions(Access.listener(context)).filter { it.packageName != context.packageName && it.playbackState != null }
    } catch (_: SecurityException) { null }

    // Paused for her: the first in Android's own order is the one that was heard last.
    private fun List<MediaController>.current() = firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: firstOrNull { it.playbackState?.state == PlaybackState.STATE_PAUSED }

    /** What to say, or null when it is done and needs no words. */
    fun seek(context: Context, seconds: Int): String? {
        val player = (all(context) ?: return NO_ACCESS).current() ?: return "Сейчас ничего не играет."
        val state = player.playbackState!!
        if (state.actions and PlaybackState.ACTION_SEEK_TO == 0L) return "Этот плеер не даёт перематывать."
        val gone = if (state.state == PlaybackState.STATE_PLAYING) ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong() else 0
        val length = player.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 } ?: Long.MAX_VALUE
        player.transportControls.seekTo((state.position + gone + seconds * 1000L).coerceIn(0, length))
        return null
    }

    fun playing(context: Context): String {
        val about = (all(context) ?: return NO_ACCESS).current()?.metadata ?: return "Сейчас ничего не играет."
        fun of(vararg keys: String) = keys.firstNotNullOfOrNull { k -> about.getString(k)?.takeIf { it.isNotBlank() } }
        val title = of(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_TITLE) ?: return "Плеер не говорит, что играет."
        val more = listOfNotNull(of(MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_AUTHOR), of(MediaMetadata.METADATA_KEY_ALBUM)).filter { it != title }.distinct()
        return (listOf(title) + more).joinToString(", ") + "."
    }

    /** One alarm, once: nothing is awake until then. */
    fun sleep(context: Context, minutes: Int) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(context, 0, Intent(context, SleepReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (minutes == 0) alarms.cancel(intent) else alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + minutes * 60_000L, intent)
    }

    fun pause(context: Context) {
        val sounding = all(context)?.filter { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        if (sounding == null) Actions.media(context, "pause") else sounding.forEach { it.transportControls.pause() }
    }

    // --- A call ---

    /** The call begins within this time, or it was not made. */
    private const val CALL_MS = 30_000L
    /** Android gives the sound back up to a second after the end of a call. */
    private const val WATCH_MS = 3_000L
    private const val STEP_MS = 100L
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var heldAt = 0L
    private var calling = false
    private var watchUntil = 0L

    /** Before a call that Raya makes. Android gives a player its sound back after a call, and it goes on by itself while nobody looks:
     * what only waits for its sound is paused for good, until it is touched. */
    fun hold(context: Context) {
        heldAt = SystemClock.elapsedRealtime()
        calling = false
        all(context)?.filter { active(it.playbackState?.state) || it.playbackState?.state == PlaybackState.STATE_PAUSED }?.forEach { it.transportControls.pause() }
    }

    fun callBegan() {
        if (heldAt != 0L && SystemClock.elapsedRealtime() - heldAt < CALL_MS) calling = true
        heldAt = 0L
    }

    /** A player that goes on by itself all the same is paused, once. */
    fun callEnded(context: Context) {
        if (!calling) return
        calling = false
        watchUntil = SystemClock.elapsedRealtime() + WATCH_MS
        watch(context.applicationContext)
    }

    private fun watch(context: Context) {
        if (SystemClock.elapsedRealtime() > watchUntil) return
        val sounding = all(context).orEmpty().filter { active(it.playbackState?.state) }
        if (sounding.isEmpty()) { main.postDelayed({ watch(context) }, STEP_MS); return }
        Log.i("Player", "went on by itself after the call, paused")
        sounding.forEach { it.transportControls.pause() }
    }

    /** The headset was touched: from now on it is the owner's will. */
    fun touched() { watchUntil = 0L }

    /** Headphones may believe that something plays and say «pause» while all is paused: then the touch means «go on». */
    fun goOn(context: Context): Boolean {
        val players = all(context).orEmpty()
        val which = paused(players.map { it.playbackState?.state }) ?: return false
        Log.i("Player", "«pause» while nothing plays: goes on")
        players[which].transportControls.play()
        return true
    }

    private fun active(state: Int?) = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING

    /** Which one a touch continues: the one heard last, and none while another one plays. */
    fun paused(states: List<Int?>): Int? = if (states.any(::active)) null else states.indexOf(PlaybackState.STATE_PAUSED).takeIf { it >= 0 }
}

class SleepReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Player.pause(context)
}
