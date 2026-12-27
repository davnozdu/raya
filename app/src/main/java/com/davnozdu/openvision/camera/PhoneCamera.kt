package com.davnozdu.openvision.camera

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.davnozdu.openvision.sight.Spot
import com.davnozdu.openvision.sight.Spots
import com.google.common.util.concurrent.ListenableFuture
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The phone's back camera: when it is asked for, or the glasses are not there. */
class PhoneCamera(private val context: Context, private val owner: LifecycleOwner) : CameraSource {
    private var provider: ProcessCameraProvider? = null
    private var capture: ImageCapture? = null

    private var film: Recording? = null
    private var ended: CompletableDeferred<Uri?>? = null
    val filming get() = film != null

    /** The picture is being exposed at this moment; its bytes come later. */
    var onShutter: () -> Unit = {}

    override suspend fun open() { ensureOpen() }

    private var best = false
    private val opening = Mutex()

    /** Finds text in a frame of the running camera. While it is there, the camera hands out frames; null: it only takes pictures. */
    var finder: (suspend (Bitmap) -> List<Spot>?)? = null
    /** The next picture is taken for its text: the camera comes closer to it first. */
    var forText = false
    private var bound: Camera? = null
    private var watching = false
    @Volatile private var wanted: CompletableDeferred<Bitmap>? = null

    private fun watch() = ImageAnalysis.Builder().setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy(Size(1920, 1440), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()).build()
        .also { it.setAnalyzer(Dispatchers.Default.asExecutor()) { image -> image.use { i -> wanted?.let { w -> wanted = null; w.complete(i.toBitmap()) } } } }

    private suspend fun done(future: ListenableFuture<*>, millis: Long) = withTimeoutOrNull(millis) {
        suspendCancellableCoroutine<Unit> { c -> future.addListener({ if (c.isActive) c.resume(Unit) }, ContextCompat.getMainExecutor(context)) }
    }

    private val aiming = Mutex()
    private var aimedAt = 0L
    @Volatile private var hurry = false

    /** The question is still being asked: where the text is, is found meanwhile, and the camera is close when the picture is wanted. */
    suspend fun aimAhead() {
        if (finder == null || filming) return
        val use = ensureOpen()
        withContext(Dispatchers.Main) { aim(use, AHEAD_MS) }
    }

    /** Looks at the live picture, at once and without waiting for the focus, and comes closer to the text in it. Small letters are lost in a
     * blurred frame: then the next one is looked at, for at most [millis]. */
    private suspend fun aim(use: ImageCapture, millis: Long) = aiming.withLock {
        val find = finder ?: return@withLock
        val eye = bound ?: return@withLock
        val began = SystemClock.elapsedRealtime()
        if (aimedAt != 0L && began - aimedAt < AIMED_MS) return@withLock
        var frame: Bitmap? = null
        var spots: List<Spot>? = null
        var looks = 0
        while (spots.isNullOrEmpty() && (looks == 0 || !hurry && SystemClock.elapsedRealtime() - began < millis)) {
            if (looks > 0) withTimeoutOrNull(FOCUS_MS) { sight.first { it == Sight.SHARP } }
            looks++
            val next = CompletableDeferred<Bitmap>().also { wanted = it }
            val image = withTimeoutOrNull(FRAME_MS) { next.await() } ?: continue
            frame = image
            spots = withTimeoutOrNull(FIND_MS) { find(image) }
        }
        val looked = SystemClock.elapsedRealtime() - began
        val seen = frame
        val lines = spots
        // The camera was closed or opened anew meanwhile.
        if (bound !== eye) return@withLock
        // It may have come closer already, for the words before.
        val now = eye.cameraInfo.zoomState.value?.zoomRatio ?: 1f
        val zoom = if (seen == null || lines.isNullOrEmpty()) 1f
            else now * Spots.closer(lines, seen.width, seen.height, use.resolutionInfo?.resolution?.height ?: 3072, (eye.cameraInfo.zoomState.value?.maxZoomRatio ?: 1f) / now)
        if (zoom != now) {
            done(eye.cameraControl.setZoomRatio(zoom), ZOOM_MS)
            // Another lens may look now, and it has to focus anew.
            sight.value = Sight.BLURRED
            withTimeoutOrNull(FOCUS_MS) { sight.first { it == Sight.SHARP } }
        }
        if (!lines.isNullOrEmpty()) aimedAt = SystemClock.elapsedRealtime()
        Log.i(TAG, "text: ${lines?.size ?: "not looked for"} lines after $looked ms and $looks looks at ${seen?.width}x${seen?.height}, zoom $zoom, ready after ${SystemClock.elapsedRealtime() - began} ms, ${sight.value}")
    }

    private enum class Sight { DARK, BLURRED, SHARP }
    /** The camera keeps the picture sharp by itself while it runs, and says with every frame whether it is: nothing has to be begun anew. */
    private val sight = MutableStateFlow(Sight.DARK)
    private val frames = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            val focus = result.get(CaptureResult.CONTROL_AF_STATE)
            val light = result.get(CaptureResult.CONTROL_AE_STATE)
            val sharp = focus == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED || focus == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED
            sight.value = if (sharp && light != CaptureResult.CONTROL_AE_STATE_SEARCHING) Sight.SHARP else Sight.BLURRED
        }
    }

    /** The shutter goes at the first sharp frame. A bare wall is never sharp: then the picture is taken as it is. */
    private suspend fun focused() {
        val began = SystemClock.elapsedRealtime()
        withTimeoutOrNull(START_MS) { sight.first { it != Sight.DARK } }
        val seen = SystemClock.elapsedRealtime()
        withTimeoutOrNull(FOCUS_MS) { sight.first { it == Sight.SHARP } }
        Log.i(TAG, "first frame after ${seen - began} ms, ${sight.value} after ${SystemClock.elapsedRealtime() - seen} ms more")
    }

    /** [fine]: all that the phone can do, however long it takes; otherwise the focus is our own work and the shutter does not wait. */
    @OptIn(ExperimentalCamera2Interop::class)
    private suspend fun ensureOpen(fine: Boolean = false): ImageCapture = withContext(Dispatchers.Main) { opening.withLock {
        capture?.takeIf { best == fine && watching == (finder != null) } ?: try {
            val cameras = ProcessCameraProvider.awaitInstance(context)
            val use = ImageCapture.Builder().setCaptureMode(if (fine) ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY else ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).setJpegQuality(97)
                .also { Camera2Interop.Extender(it).setSessionCaptureCallback(frames) }.build()
            cameras.unbindAll()
            aimedAt = 0
            sight.value = Sight.DARK
            watching = finder != null
            bound = if (watching) cameras.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, use, watch()) else cameras.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, use)
            provider = cameras
            best = fine
            use.also { capture = it }
        } catch (e: IllegalArgumentException) { throw CameraException("Камера телефона недоступна") }
    } }

    // Android may refuse the camera silently to an app that is not on the screen.
    override suspend fun capture(): Photo = shot(false)
    override suspend fun captureBest(quick: Boolean, fine: Boolean): Photo = shot(fine)

    private suspend fun shot(fine: Boolean): Photo = withTimeoutOrNull((if (fine) 8000L else 4500L) + if (forText) AIM_MS else 0) { take(fine) }
        ?: throw CameraException("Телефон не дал включить свою камеру. Разблокируйте его и попробуйте ещё раз")

    /** A video with the sound of the phone's own microphone, straight into the gallery. [onBreak]: it ended by itself. */
    @SuppressLint("MissingPermission")
    suspend fun film(onBreak: () -> Unit) = withContext(Dispatchers.Main) {
        val cameras = ProcessCameraProvider.awaitInstance(context)
        val recorder = Recorder.Builder().setQualitySelector(QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD))).build()
        val use = VideoCapture.withOutput(recorder)
        cameras.unbindAll()
        capture = null
        bound = null
        try { cameras.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, use) } catch (e: IllegalArgumentException) { throw CameraException("Камера телефона недоступна") }
        provider = cameras
        val name = "phone_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
        val place = MediaStoreOutputOptions.Builder(context.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).setContentValues(ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$name.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Очки")
        }).build()
        val begun = CompletableDeferred<Unit>()
        val end = CompletableDeferred<Uri?>()
        ended = end
        film = recorder.prepareRecording(context, place).withAudioEnabled().start(ContextCompat.getMainExecutor(context)) { event ->
            // The first pictures are really there, not only asked for.
            if (event is VideoRecordEvent.Status && event.recordingStats.numBytesRecorded > 0) begun.complete(Unit)
            if (event is VideoRecordEvent.Finalize) {
                val uri = event.outputResults.outputUri.takeIf { it != Uri.EMPTY && event.error != VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA }
                val alone = ended === end && film != null && begun.isCompleted
                end.complete(uri)
                if (alone) onBreak()
            }
        }
        // Android may refuse the camera silently to an app that is not on the screen.
        var going = false
        try { going = withTimeoutOrNull(6000) { begun.await(); true } == true } finally { if (!going) stopFilm() }
        if (!going) throw CameraException("Телефон не дал включить свою камеру. Разблокируйте его и попробуйте ещё раз")
    }

    /** The video in the gallery; null when nothing came of it. */
    suspend fun stopFilm(): Uri? = withContext(NonCancellable + Dispatchers.Main) {
        val old = film ?: return@withContext null
        val end = ended
        // From here on its end is no surprise.
        ended = null
        old.stop()
        val uri = withTimeoutOrNull(5000) { end?.await() }
        film = null
        close()
        uri
    }

    /** Without waiting: the file is finished by Android itself. */
    fun drop() { ended = null; film?.stop(); film = null; close() }

    private suspend fun take(fine: Boolean): Photo {
        if (filming) throw CameraException("Телефон сейчас пишет видео. Сначала остановите запись")
        val use = ensureOpen(fine)
        val text = forText
        forText = false
        // The picture before may have been taken closer.
        if (!text) bound?.let { aimedAt = 0; if ((it.cameraInfo.zoomState.value?.zoomRatio ?: 1f) != 1f) withContext(Dispatchers.Main) { done(it.cameraControl.setZoomRatio(1f), ZOOM_MS) } }
        if (!fine) focused()
        if (text) try { hurry = true; withContext(Dispatchers.Main) { aim(use, 0) } } finally { hurry = false; aimedAt = 0 }
        return suspendCancellableCoroutine { continuation ->
            use.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureStarted() = onShutter()

                override fun onCaptureSuccess(image: ImageProxy) {
                    val bytes = image.use { it.planes[0].buffer.let { b -> ByteArray(b.remaining()).also(b::get) } }
                    if (continuation.isActive) continuation.resume(Photo.of(bytes, "image/jpeg"))
                }

                override fun onError(e: ImageCaptureException) {
                    if (continuation.isActive) continuation.resumeWithException(CameraException("Камера телефона не сделала снимок"))
                }
            })
        }
    }

    override fun close() {
        // A photo with the glasses must not end a video with the phone.
        if (filming) return
        provider?.unbindAll(); provider = null; capture = null; bound = null; wanted = null; forText = false; aimedAt = 0; sight.value = Sight.DARK
    }

    private companion object {
        const val TAG = "PhoneCamera"
        const val START_MS = 1500L
        const val FOCUS_MS = 400L
        const val FRAME_MS = 400L
        const val FIND_MS = 900L
        const val ZOOM_MS = 400L
        /** So long text is looked for while the question is still being asked, and so long what was found holds good: the hand moves. */
        const val AHEAD_MS = 4000L
        const val AIMED_MS = 4000L
        const val AIM_MS = FRAME_MS + FIND_MS + ZOOM_MS + FOCUS_MS
    }
}
