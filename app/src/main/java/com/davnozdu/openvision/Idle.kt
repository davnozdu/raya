package com.davnozdu.openvision

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Gives the memory of a model back when nobody has asked it anything for ten minutes, not at once: the next question often comes soon, and
 * loading costs time and battery. When the phone itself runs short of memory it goes earlier. [shut] runs in [scope], the model's own thread. */
class Idle(private val name: String, private val scope: CoroutineScope, private val shut: () -> Unit) {
    private var job: Job? = null

    /** The model is in memory and was just of use. */
    @Synchronized fun used(context: Context) {
        watch(context)
        if (this !in all) all.add(this)
        job?.cancel()
        job = scope.launch { delay(MS); Log.i("Idle", "$name was not needed for ten minutes"); shut() }
    }

    @Synchronized private fun now() { if (job?.isActive == true) { job?.cancel(); Log.i("Idle", "$name goes, the phone is short of memory"); scope.launch { shut() } } }

    private companion object {
        const val MS = 10 * 60_000L
        val all = CopyOnWriteArrayList<Idle>()
        var watching = false

        @Synchronized fun watch(context: Context) {
            if (watching) return
            watching = true
            val app = context.applicationContext
            app.registerComponentCallbacks(object : ComponentCallbacks2 {
                override fun onTrimMemory(level: Int) {
                    val memory = ActivityManager.MemoryInfo().also { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
                    if (memory.lowMemory) all.forEach { it.now() }
                }
                override fun onConfigurationChanged(newConfig: Configuration) = Unit
                @Deprecated("Deprecated in Java") override fun onLowMemory() = all.forEach { it.now() }
            })
        }
    }
}
