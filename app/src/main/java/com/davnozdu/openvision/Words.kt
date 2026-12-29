package com.davnozdu.openvision

import android.content.Context
import android.os.SystemClock
import com.davnozdu.openvision.text.OwnWords
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The names and words that she and the keyboard know together, see [OwnWords]. */
object Words {
    private val meeting = Mutex()
    private var at = 0L

    /** What was typed since is learned from the keyboard, and it is told what she was taught. Not more often than needed, unless there is [news]. */
    suspend fun meet(context: Context, settings: Settings, news: Boolean = false) = meeting.withLock {
        val now = SystemClock.elapsedRealtime()
        val before = settings.ownWords
        if (!news && before.untold.isEmpty() && at != 0L && now - at < AGAIN_MS) return@withLock
        at = now
        val list = Keyboard.words(context, before.learn, before.forget) ?: return@withLock
        settings.ownWords = settings.ownWords.told(before, list)
    }

    private const val AGAIN_MS = 10 * 60_000L
}
