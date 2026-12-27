package com.davnozdu.openvision

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.davnozdu.openvision.sight.Steady
import com.davnozdu.openvision.sight.TextReader
import com.davnozdu.openvision.sight.Things
import com.davnozdu.openvision.text.Deal
import com.davnozdu.openvision.text.Mode
import com.davnozdu.openvision.text.Want
import com.davnozdu.openvision.ui.AppTheme
import com.davnozdu.openvision.ui.Palette
import com.davnozdu.openvision.ui.linked
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The phone's camera with a frame in the middle: what comes to rest in it is named and priced, see [Scout]. The camera runs only while this
 * screen is seen. */
class ScoutActivity : ComponentActivity() {
    private val settings by lazy { Settings(this) }
    private val scout by lazy { Scout(applicationContext, lifecycleScope, settings) { aloud } }
    private val steady = Steady()
    /** The camera says with every frame whether it is in focus. */
    @Volatile private var sharp = false
    private enum class Wish { NONE, LOOK, SIDE }
    /** The screen was touched: the next frame is looked at in any case. */
    @Volatile private var wished = Wish.NONE
    private var looked = 0L
    private var cameras: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var frames: ImageAnalysis? = null
    private lateinit var screen: PreviewView

    private var aloud by mutableStateOf(true)
    /** Only in a shop something is asked by itself: elsewhere an answer takes long, and a hand that moves on must not end it. */
    private var mode by mutableStateOf(Mode.SHOP)
    private var percent by mutableIntStateOf(-1)
    private var lacking by mutableStateOf(false)
    private var trouble by mutableStateOf("")

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) open() else trouble = "Без доступа к камере этот экран ничего не увидит." }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        aloud = settings.scoutAloud && !intent.getBooleanExtra("quiet", false)
        mode = Mode.of(intent.getStringExtra("mode") ?: settings.scoutMode)
        // For measuring from the computer: another place than the phone's own, and a picture from the app's own folder instead of the camera.
        val at = intent.getStringExtra("at")?.split(',')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 2 }
        scout.surroundings.fixed = at?.let { it[0] to it[1] }
        scout.turn(mode)
        screen = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
        setContent { AppTheme { Screen() } }
        lacking = !Things.ready(this) || !TextReader.ready(this)
        // Over the mobile network only when the owner says so.
        if (lacking && !getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered) fetch()
        scout.warm()
        val given = intent.getStringExtra("picture")
        if (given != null || at != null) lifecycleScope.launch {
            // Nobody's own picture or place: what was found may stand in the log.
            launch { scout.view.collect { v -> if (!v.busy && !v.searching && (v.seen.said.isNotEmpty() || v.story.isNotEmpty() || v.trouble.isNotEmpty())) "$v".chunked(1000).forEach { Log.i("ScoutGiven", it) } } }
            intent.getStringExtra("look")?.let { scout.look(Want.named(it)) }
            if (given != null) withContext(Dispatchers.IO) { BitmapFactory.decodeFile(File(getExternalFilesDir(null), File(given).name).path) }?.let { if (mode == Mode.SHOP) scout.offer(it, true) else scout.show(it, false) }
        } else if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) open() else permission.launch(Manifest.permission.CAMERA)
    }

    override fun onStart() { super.onStart(); scout.here() }
    /** Outside a shop the answer is still looked for: it will be there when the screen is seen again. */
    override fun onStop() { scout.away(); super.onStop() }
    override fun onDestroy() { scout.close(); super.onDestroy() }

    private fun fetch() {
        if (percent >= 0) return
        percent = 0
        trouble = ""
        lifecycleScope.launch {
            try {
                // 70 MB and 45 MB.
                Things.fetch(applicationContext) { percent = it * 6 / 10 }
                TextReader.fetch(applicationContext) { percent = 60 + it * 4 / 10 }
                lacking = false
                scout.warm()
            } catch (e: IOException) { trouble = "Модели не скачались: ${e.message ?: "нет связи"}" } finally { percent = -1 }
        }
    }

    private val focus = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            val state = result.get(CaptureResult.CONTROL_AF_STATE)
            sharp = state == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED || state == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun open() {
        lifecycleScope.launch {
            try {
                val all = ProcessCameraProvider.awaitInstance(this@ScoutActivity).also { cameras = it }
                listOfNotNull(preview, frames).forEach { all.unbind(it) }
                val seen = Preview.Builder().setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build())
                    .also { Camera2Interop.Extender(it).setSessionCaptureCallback(focus) }.build()
                seen.setSurfaceProvider(screen.surfaceProvider)
                val watched = ImageAnalysis.Builder().setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy(Size(1920, 1440), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()).build()
                watched.setAnalyzer(Dispatchers.Default.limitedParallelism(1).asExecutor()) { image -> image.use { watch(it) } }
                all.bindToLifecycle(this@ScoutActivity, CameraSelector.DEFAULT_BACK_CAMERA, seen, watched)
                preview = seen
                frames = watched
                trouble = ""
            } catch (e: IllegalArgumentException) { Log.w(TAG, "camera", e); trouble = "Камера телефона недоступна." } catch (e: IllegalStateException) { Log.w(TAG, "camera", e); trouble = "Камера телефона занята." }
        }
    }

    private fun watch(image: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        val wish = wished
        if (wish == Wish.NONE && (mode != Mode.SHOP || now - looked < EVERY_MS || scout.talking())) return
        looked = now
        val turn = image.imageInfo.rotationDegrees
        val zone = Steady.frame(image.width, image.height, turn % 180 != 0)
        val plane = image.planes[0]
        val rests = steady.feed(Steady.grid(plane.buffer, plane.rowStride, plane.pixelStride, zone), now, sharp)
        if (!rests && wish == Wish.NONE) return
        wished = Wish.NONE
        steady.taken()
        val all = image.toBitmap()
        val thing = Bitmap.createBitmap(all, zone.left, zone.top, zone.width, zone.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
        if (thing !== all) all.recycle()
        if (mode == Mode.SHOP) scout.offer(thing, wish == Wish.LOOK) else scout.show(thing, wish == Wish.SIDE)
    }

    /** Another part of the app may have taken the camera meanwhile. */
    private fun touched(wish: Wish = Wish.LOOK) {
        wished = wish
        val mine = preview
        if (!intent.hasExtra("picture") && !intent.hasExtra("at") && (mine == null || cameras?.isBound(mine) != true)) open()
    }

    /** Google's own search by a picture shows the offers of shops, and similar things where there is no maker. */
    private fun lens() {
        val uri = kept("thing.jpg") ?: return
        if (mode == Mode.SHOP) scout.hush() else scout.quiet()
        for ((app, page) in LENS) try {
            startActivity(Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri).setComponent(ComponentName(app, page))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri("", uri) })
            return
        } catch (e: ActivityNotFoundException) { Log.i(TAG, "no $page") } catch (e: SecurityException) { Log.i(TAG, "$page is closed") }
        trouble = "Google Объектив на телефоне не найден."
    }

    private fun kept(name: String): Uri? {
        val jpeg = scout.picture ?: return null
        return try {
            FileProvider.getUriForFile(this, "$packageName.shared", File(cacheDir, "lens").apply { mkdirs() }.resolve(name).apply { writeBytes(jpeg) })
        } catch (e: IOException) { trouble = "Снимок не сохранился."; null }
    }

    /** One goes on asking about it aloud: the assistant takes the picture and all that is known of it. */
    private fun ask() {
        val uri = kept("asked.jpg") ?: return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { trouble = "Чтобы спрашивать голосом, один раз включите «Раю» на главном экране."; return }
        scout.hush()
        AssistantService.show(this, uri, scout.about())
    }

    @Composable
    private fun Screen() {
        val v by scout.view.collectAsStateWithLifecycle()
        Column(Modifier.fillMaxSize().background(Palette.Back).systemBarsPadding()) {
            Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Посмотреть ещё раз", role = Role.Button) { if (mode == Mode.SHOP || !v.searching || v.sides == 0) touched() }, Alignment.Center) {
                AndroidView({ screen }, Modifier.fillMaxSize())
                Box(Modifier.fillMaxWidth(Steady.WIDE).aspectRatio(1 / Steady.TALL).border(2.dp, if (v.busy || v.searching) Palette.Bright else Color.White.copy(alpha = .6f), RoundedCornerShape(24.dp)))
                if (v.guess.isNotEmpty()) Text(v.guess, Modifier.align(Alignment.TopCenter).padding(12.dp).clip(CircleShape).background(Palette.Back.copy(alpha = .7f)).padding(horizontal = 14.dp, vertical = 6.dp), Palette.Heading)
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
                val said = v.find?.what.orEmpty().ifEmpty { if (v.story.isEmpty()) v.seen.said else "" }
                if (v.advice.isNotEmpty()) Text(linked(v.advice), color = Palette.Heading, style = MaterialTheme.typography.titleMedium)
                if (v.story.isNotEmpty()) Text(linked(v.story), color = Color.White, style = MaterialTheme.typography.bodyLarge)
                else Text(said.ifEmpty { if (v.busy) "Смотрю…" else mode.hint }, color = if (said.isEmpty()) Palette.Muted else Color.White, style = MaterialTheme.typography.titleMedium)
                // The map asks to be named.
                if (mode == Mode.WALK && v.story.isNotEmpty() && v.sides == 0) Text("Карта: © участники OpenStreetMap, описания: Википедия. Коснитесь названия, чтобы проложить путь.", color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
                // Which shops and what money are meant depends on the country.
                if (said.isEmpty() && !v.busy && (mode == Mode.SHOP || mode == Mode.FLEA)) Text("${v.land.name}, ${v.land.money.title}", color = Palette.Muted)
                v.verdict?.let {
                    Text(it.text, color = when (it.deal) { Deal.GOOD -> Palette.Bright; Deal.USUAL -> Palette.Heading; Deal.DEAR -> Palette.Warn; Deal.UNKNOWN -> Color.White }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                }
                if (v.searching && v.verdict == null && v.story.isEmpty()) Text(when (mode) { Mode.FLEA -> "Ищу, за сколько такие продавали…"; Mode.SHOP -> "Ищу цены: ${v.seen.name}"; Mode.MUSEUM -> "Ищу подробности…"; else -> "" }, color = Palette.Muted)
                v.find?.let { f ->
                    if (f.check.isNotEmpty()) Text("Проверьте: ${f.check}")
                    if (f.about.isNotEmpty()) Text(linked(f.about))
                    for (e in f.examples) Text(linked("• $e"), color = Palette.Muted)
                    if (f.sure.isNotEmpty()) Text("Уверенность: ${f.sure}", color = Palette.Muted)
                }
                v.market?.let { m ->
                    val money = v.land.money
                    val range = listOfNotNull(v.seen.tag?.takeIf { mode == Mode.SHOP }?.let { "на ценнике ${money.say(it)}" }, m.usual?.let { "обычно ${money.say(it)}" }, m.low?.let { "от ${money.say(it)}" }).joinToString(", ")
                    Text(linked((if (mode == Mode.FLEA) "Новая вещь в магазинах. " else "") + "${m.name}: $range. " + if (m.url.isEmpty()) m.from else "[${m.from}](${m.url})"), color = Palette.Muted)
                }
                for (t in listOf(v.trouble, trouble)) if (t.isNotEmpty()) Text(t, color = Palette.Warn)
                if (percent >= 0) Text("Скачиваю модели для телефона, $percent %. Смотреть можно уже сейчас.", color = Palette.Muted)
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp), Arrangement.spacedBy(8.dp)) {
                for (m in Mode.entries) Key(m.title, m == mode) { turn(m) }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                if (mode.go.isNotEmpty()) Key(mode.go) { touched() }
                if (mode == Mode.WALK) for (w in Want.entries.sortedBy { it != Want.SIGHTS }) Key(w.title) { scout.look(w) }
                if (mode.side.isNotEmpty() && v.sides > 0) Key(mode.side) { touched(Wish.SIDE) }
                if (v.sides > 0 || v.seen.said.isNotEmpty()) { Key("Спросить") { ask() }; Key("Объектив") { lens() } }
                else if (lacking && percent < 0) Key("Скачать модели, 115 МБ") { fetch() }
                Key("Голос", aloud) { aloud = !aloud; settings.scoutAloud = aloud; if (!aloud) scout.quiet() }
            }
        }
    }

    private fun turn(to: Mode) {
        if (mode == to) return
        mode = to
        settings.scoutMode = to.name
        wished = Wish.NONE
        steady.again()
        scout.turn(to)
    }

    @Composable
    private fun Key(title: String, active: Boolean = false, onClick: () -> Unit) = Box(Modifier.clip(CircleShape).background(Palette.Card).border(1.dp, if (active) Palette.Accent else Palette.Line, CircleShape)
        .clickable(role = Role.Button, onClick = onClick).heightIn(min = 44.dp).padding(horizontal = 16.dp), Alignment.Center) { Text(title, color = if (active) Palette.Accent else Color.White, style = MaterialTheme.typography.labelLarge) }

    private companion object {
        const val TAG = "Scout"
        /** So often a frame is glanced at: coarse brightness only, that costs next to nothing. */
        const val EVERY_MS = 80L
        val LENS = listOf("com.google.android.googlequicksearchbox" to "com.google.android.apps.search.lens.LensShareEntryPointActivity",
            "com.google.ar.lens" to "com.google.vr.apps.ornament.app.lens.LensLauncherActivity")
    }
}
