package com.davnozdu.openvision

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import com.davnozdu.openvision.speech.Skaz
import com.davnozdu.openvision.text.Story
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** KOReader with the owner's plugin reads the tale that [Storyteller] hands over, and gives the talk back, see raya.lua there. */
class Reader(private val context: Context) {
    /** What comes back: [ended] is false when the child has called; [heard]: what was read last. */
    data class Back(val id: String, val ended: Boolean, val heard: String, val percent: Int, val title: String = "", val missing: Boolean = false)

    private val program get() = PROGRAMS.firstOrNull { try { context.packageManager.getPackageInfo(it, 0); true } catch (_: PackageManager.NameNotFoundException) { false } }
    val installed get() = program != null

    /** The order for KOReader: the book, and which voice reads it. Null when there is nothing to open. */
    suspend fun order(tale: Tales.Tale, tales: Tales, voice: String): Intent? = withContext(Dispatchers.IO) {
        val to = program ?: return@withContext null
        try {
            val uri = if (tale.source.isNotEmpty()) Uri.parse(tale.source) else shared(tale, tales.text(tale.id))
            val read = if (voice.isEmpty()) "" else narrator(sum(uri), voice)
            Intent(Intent.ACTION_VIEW).setPackage(to).setDataAndType(uri, if (tale.epub) "application/epub+zip" else "application/fb2")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("raya_tale", tale.id).putExtra("raya_voice", read).apply { if (tale.at == 0 || tale.done) putExtra("raya_begin", "1") }
        } catch (e: IOException) { Log.w(TAG, "the book does not open", e); null } catch (e: SecurityException) { Log.w(TAG, "the book is not ours any more", e); null }
    }

    /** A tale that has no file of its own gets one. The same words make the same file, so that KOReader keeps its place in it. */
    private fun shared(tale: Tales.Tale, text: String): Uri {
        val file = File(context.cacheDir, "lens/tales/${tale.id}.fb2")
        val book = Story.book(tale.title, text)
        if (!file.isFile || file.readText() != book) { file.parentFile?.mkdirs(); file.writeText(book) }
        return FileProvider.getUriForFile(context, "${context.packageName}.shared", file)
    }

    private fun sum(uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-256")
        (context.contentResolver.openInputStream(uri) ?: throw IOException("no file")).use { from ->
            val part = ByteArray(64 * 1024)
            while (true) { val n = from.read(part); if (n < 0) break; digest.update(part, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Skaz makes the voice the narrator of a book it has prepared, and says what KOReader is to ask for. An older Skaz does not know the question. */
    private fun narrator(sum: String, voice: String): String = try {
        val said: Bundle? = context.contentResolver.call(Uri.parse("content://${Skaz.PACKAGE}.smartbook"), "narrator", JSONObject().put("file", sum).put("voice", voice).toString(), null)
        said?.getString("voice")?.ifEmpty { null } ?: voice
    } catch (e: IllegalArgumentException) { Log.i(TAG, "Skaz has no such door", e); voice } catch (e: SecurityException) { Log.i(TAG, "Skaz does not answer", e); voice }

    /** A book from a catalogue: it goes to Download/Raya, where KOReader finds it the next time, and is read from the start. */
    suspend fun downloaded(book: Opds.Book, voice: String): Intent = withContext(Dispatchers.IO) {
        val to = program ?: throw IOException("KOReader не найден")
        val folder = File(context.cacheDir, "catalog").apply { deleteRecursively() }
        val file = Opds.download(book, folder)
        try {
            val type = if (file.name.endsWith(".epub")) "application/epub+zip" else if (file.name.endsWith(".zip")) "application/zip" else "application/fb2"
            val all = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val row = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, file.name); put(MediaStore.Downloads.MIME_TYPE, type); put(MediaStore.Downloads.RELATIVE_PATH, "Download/Raya"); put(MediaStore.Downloads.IS_PENDING, 1) }
            val uri = context.contentResolver.insert(all, row) ?: throw IOException("Книга не сохранилась")
            try {
                (context.contentResolver.openOutputStream(uri) ?: throw IOException("Книга не сохранилась")).use { out -> file.inputStream().use { it.copyTo(out) } }
                context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            } catch (e: IOException) { context.contentResolver.delete(uri, null, null); throw e }
            Intent(Intent.ACTION_VIEW).setPackage(to).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("raya_read", "1").putExtra("raya_voice", voice)
        } finally { folder.deleteRecursively() }
    }

    /** KOReader as it is, with nothing asked of it. */
    fun front(): Intent? = program?.let { context.packageManager.getLaunchIntentForPackage(it) }

    /** Any book of KOReader: [name] to find and read, empty for the last one, null to talk about what is being read.
     * [voice]: null leaves the one it has, empty is the usual one of KOReader. */
    fun request(name: String?, voice: String? = null): Intent? = program?.also { if (!name.isNullOrEmpty()) asked = name }?.let { context.packageManager.getLaunchIntentForPackage(it) }
        ?.apply { if (name == null) putExtra("raya_call", "1") else { putExtra("raya_book", name); voice?.let { putExtra("raya_voice", it) } } }
        // Another request each time, even when the book is on the screen already.
        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun open(from: Context, order: Intent): Boolean = try { from.startActivity(order.apply { if (data != null) clipData = ClipData.newRawUri("", data) }); true }
        catch (e: ActivityNotFoundException) { Log.w(TAG, "KOReader does not take the book", e); false } catch (e: SecurityException) { Log.w(TAG, "the book cannot be given", e); false }

    companion object {
        private const val TAG = "Reader"
        /** The name of the book that KOReader was asked for: it answers only that there is none. */
        @Volatile var asked = ""
        private val PROGRAMS = listOf("org.koreader.launcher", "org.koreader.launcher.fdroid")

        fun back(intent: Intent?, referrer: Uri?): Back? {
            val state = intent?.getStringExtra("raya_state") ?: return null
            // Only the reader calls back: what it says goes to the AI as what was read.
            if (referrer?.scheme != "android-app" || referrer.host !in PROGRAMS) { Log.w(TAG, "somebody else calls: $referrer"); return null }
            return Back(intent.getStringExtra("raya_tale").orEmpty(), state == "ended", intent.getStringExtra("raya_text").orEmpty().takeLast(4_000), intent.getStringExtra("raya_percent")?.toIntOrNull() ?: 0,
                intent.getStringExtra("raya_title").orEmpty().take(200), state == "missing")
        }
    }
}
