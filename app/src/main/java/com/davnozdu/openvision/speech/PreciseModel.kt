package com.davnozdu.openvision.speech

import android.content.Context
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.util.Log
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** GigaAM-Dev, which hears a finished phrase once more. The keyboard «Dictator» uses the very same file: where it has it, there is no need for a second one. */
object PreciseModel : Weights(
    "Precise", "https://github.com/davnozdu/raya/releases/download/models-1/gigaam_dev_v4.gamc", 250_668_416L,
    "769ea872386bb1365bff867caabcb98066b2f6332c7f7c683e60206188277742", "speech/gigaam_dev_v4.gamc") {

    /** That of the keyboard; it stays readable even when the keyboard removes it. */
    @Volatile private var lent: ParcelFileDescriptor? = null
    val borrowed get() = lent != null

    fun own(context: Context) = super.here(context)
    override fun here(context: Context) = borrowed || own(context)

    /** Asks the keyboard for its file, unless it is here already. */
    suspend fun borrow(context: Context) = withContext(Dispatchers.Main.immediate) {
        if (lent != null) return@withContext
        val theirs = Ear.open(context)?.use { it.weights() } ?: return@withContext
        val whole = try { Os.fstat(theirs.fileDescriptor).st_size == size } catch (e: ErrnoException) { false }
        Log.i("Precise", "the keyboard lends its model: $whole")
        if (whole && lent == null) lent = theirs else theirs.close()
    }

    /** To be closed by the one who asked. Null: it is nowhere. */
    fun open(context: Context): ParcelFileDescriptor? = try {
        lent?.dup() ?: if (own(context)) ParcelFileDescriptor.open(file(context), ParcelFileDescriptor.MODE_READ_ONLY) else null
    } catch (e: IOException) { Log.w("Precise", "not opened", e); null }
}
