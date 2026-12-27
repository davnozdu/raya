package com.davnozdu.openvision.camera

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.davnozdu.openvision.sight.Turn
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

/** A picture as it was taken; [forModel] is the small copy that is sent. */
class Photo(private val source: ImageDecoder.Source, private val original: ByteArray?, private val mime: String, private val file: () -> ByteArray? = { original }) {
    /** All of it, turned upright. */
    fun upright(): Bitmap = decode(Int.MAX_VALUE)

    /** What Android leaves to be turned, see [Turn]. */
    private val turn by lazy { try { file()?.let { b -> Turn.of(b).let { if (it == 0) null else it to Turn.size(b) } } } catch (e: IOException) { null } }

    /** Upright, its longer side at most [side]. The file itself, which goes into the gallery, stays as it was taken. */
    private fun decode(side: Int): Bitmap {
        val (degrees, stored) = turn ?: (0 to null)
        var done = false
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val longest = max(info.size.width, info.size.height)
            if (longest > side) decoder.setTargetSize(info.size.width * side / longest, info.size.height * side / longest)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            // An Android that turns it by itself gives its sides the other way round.
            done = stored != null && stored.first != stored.second && info.size.width == stored.second && info.size.height == stored.first
        }
        if (degrees == 0 || done) return bitmap
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees.toFloat()) }, true).also { bitmap.recycle() }
    }

    /** Only 1/[factor] of the width and height, in its own full detail: the middle across, but the lower part, because the eyes
     * are lowered to what is read or held, and the head with the lens is not. */
    fun closer(factor: Float): Photo {
        if (factor <= 1f) return this
        val all = upright()
        val w = (all.width / factor).toInt(); val h = (all.height / factor).toInt()
        val bitmap = Bitmap.createBitmap(all, (all.width - w) / 2, all.height - h, w, h)
        all.recycle()
        val jpeg = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
        bitmap.recycle()
        return of(jpeg, "image/jpeg")
    }

    fun forModel(detailed: Boolean): ByteArray = forModel(if (detailed) DETAILED_SIDE else MAX_SIDE)

    /** For what is seen without small letters: a fraction of the megabytes, and the answer comes sooner. */
    fun light(): ByteArray = forModel(LIGHT_SIDE)

    /** Every dot of it, for small print. */
    fun whole(): ByteArray = forModel(Int.MAX_VALUE, 92)

    private fun forModel(side: Int, quality: Int = 82): ByteArray {
        val bitmap = decode(side)
        // Up to 48 MB outside the heap: not left for the collector.
        try { return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray() } finally { bitmap.recycle() }
    }

    /** Puts the original into the phone's gallery, album «Очки». */
    fun save(context: Context) {
        val bytes = original ?: return
        val name = "ochki_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Очки")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: throw IOException("Галерея недоступна")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("Галерея недоступна")).use { it.write(bytes) }
            if (resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null) != 1) throw IOException("Галерея не приняла снимок")
        } catch (e: IOException) { resolver.delete(uri, null, null); throw e }
    }

    companion object {
        private const val MAX_SIDE = 1280
        private const val LIGHT_SIDE = 1600
        /** For small print: menus, documents, price tags. */
        private const val DETAILED_SIDE = 2560
        fun of(bytes: ByteArray, mime: String) = Photo(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), bytes, mime)
        /** The newest picture from the glasses, ours or taken with their button; nothing else in the gallery is looked at. */
        fun last(context: Context): Photo? {
            val images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            return context.contentResolver.query(images, arrayOf(MediaStore.Images.Media._ID), "${MediaStore.Images.Media.RELATIVE_PATH} IN (?, ?)",
                arrayOf(Environment.DIRECTORY_PICTURES + "/Очки/", Environment.DIRECTORY_DOWNLOADS + "/Meta AI/"), "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC")
                ?.use { if (it.moveToFirst()) of(context, ContentUris.withAppendedId(images, it.getLong(0))) else null }
        }
        fun of(context: Context, uri: Uri) = Photo(ImageDecoder.createSource(context.contentResolver, uri), null, "") { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
    }
}

class CameraException(message: String) : IOException(message)

interface CameraSource {
    /** Turns the camera on (or leaves it on) and takes a picture; throws [CameraException] with words for the user. */
    suspend fun capture(): Photo

    /** A better picture; [quick]: somebody waits for it, so a smaller one; [fine]: the largest, however long it takes. */
    suspend fun captureBest(quick: Boolean = false, fine: Boolean = false): Photo = capture()
    suspend fun open()
    fun close()

    /** Live video into [recorder] until [stopRecording]; [onEnd] is called if the camera ends it by itself. */
    suspend fun record(recorder: VideoRecorder, onEnd: () -> Unit) { throw CameraException("Видео снимается только камерой очков") }
    fun stopRecording() = Unit
}
