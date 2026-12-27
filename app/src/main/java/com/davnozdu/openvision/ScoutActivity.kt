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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextOverflow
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The phone's camera with a frame in the middle: what comes to rest in it is told about, see [Scout]. The camera runs only while this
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
    private var watchman: Job? = null
    private lateinit var screen: PreviewView

    private var aloud by mutableStateOf(true)
    private var asks by mutableStateOf(true)
    /** What lies over the answer: the choice of the place, or of what is looked for around. */
    private enum class Sheet { NONE, PLACE, AROUND }
    private var sheet by mutableStateOf(Sheet.NONE)
    private var percent by mutableIntStateOf(-1)
    private var lacking by mutableStateOf(false)
    private var trouble by mutableStateOf("")

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) open() else trouble = "Без доступа к камере этот экран ничего не увидит." }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        aloud = settings.scoutAloud && !intent.getBooleanExtra("quiet", false)
        asks = settings.scoutAsks
        intent.getStringExtra("mode")?.let { Situation.name(Mode.of(it)) }
        // For measuring from the computer: another place than the phone's own, and a picture from the app's own folder instead of the camera.
        val at = intent.getStringExtra("at")?.split(',')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 2 }
        scout.surroundings.fixed = at?.let { it[0] to it[1] }
        scout.begin()
        screen = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
        setContent { AppTheme { Screen() } }
        lacking = !Things.ready(this) || !TextReader.ready(this)
        // Over the mobile network only when the owner says so.
        if (lacking && !getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered) fetch()
        scout.warm()
        val given = intent.getStringExtra("picture")
        if (given != null || at != null) lifecycleScope.launch {
            // Nobody's own picture or place: what was found may stand in the log.
            launch { scout.view.collect { v -> if (!v.busy && !v.searching && (v.question.isNotEmpty() || v.seen.said.isNotEmpty() || v.story.isNotEmpty() || v.trouble.isNotEmpty())) "$v".chunked(1000).forEach { Log.i("ScoutGiven", it) } } }
            intent.getStringExtra("look")?.let { scout.look(Want.named(it)) }
            if (given != null) withContext(Dispatchers.IO) { BitmapFactory.decodeFile(File(getExternalFilesDir(null), File(given).name).path) }?.let { scout.take(it, asked = true, side = false) }
        } else if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) open() else permission.launch(Manifest.permission.CAMERA)
    }

    /** «Посмотри», said to the assistant while this screen is seen. */
    private val look: () -> Unit = { runOnUiThread { sheet = Sheet.NONE; touched() } }

    override fun onStart() {
        super.onStart()
        Situation.look = look
        watchman = lifecycleScope.launch {
            // The assistant takes the same camera for a photo, and lets go of it for all: afterwards the picture comes back by itself.
            while (true) { delay(BACK_MS); preview?.let { if (cameras?.isBound(it) != true && !scout.talking()) { Log.i(TAG, "the camera was taken, opened again"); open() } } }
        }
        scout.here(asks = asks && !intent.getBooleanExtra("quiet", false))
    }
    /** Outside a shop the answer is still looked for: it will be there when the screen is seen again. */
    override fun onStop() { watchman?.cancel(); if (Situation.look === look) Situation.look = null; scout.away(); super.onStop() }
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
        if (wish == Wish.NONE && (now - looked < EVERY_MS || sheet != Sheet.NONE || !scout.free() || scout.talking())) return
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
        lifecycleScope.launch { scout.take(thing, asked = wish != Wish.NONE, side = wish == Wish.SIDE) }
    }

    /** Another part of the app may have taken the camera meanwhile. */
    private fun touched(wish: Wish = Wish.LOOK) {
        wished = wish
        val mine = preview
        if (mine != null && cameras?.isBound(mine) == true) return
        // Whoever touches a screen that was opened for a check has the camera, too.
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) open() else permission.launch(Manifest.permission.CAMERA)
    }

    /** Google's own search by a picture shows the offers of shops, and similar things where there is no maker. */
    private fun lens() {
        val uri = kept("thing.jpg") ?: return
        if (scout.view.value.let { it.kind ?: it.place } == Mode.SHOP) scout.hush() else scout.quiet()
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
        val kind = v.kind ?: v.place
        // What lies there may be asked about anew by the orders of the new place.
        LaunchedEffect(v.place) { steady.again(); sheet = Sheet.NONE }
        Column(Modifier.fillMaxSize().background(Palette.Back).systemBarsPadding()) {
            Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Посмотреть", role = Role.Button) {
                // A long search is not ended by a chance touch; what is only being told is.
                if (sheet != Sheet.NONE) sheet = Sheet.NONE else if (!v.searching || v.sides == 0 || v.story.isNotEmpty() || kind == Mode.SHOP || kind == Mode.AUTO) touched()
            }, Alignment.Center) {
                AndroidView({ screen }, Modifier.fillMaxSize())
                Box(Modifier.fillMaxWidth(Steady.WIDE).aspectRatio(1 / Steady.TALL).border(2.dp, if (v.busy || v.searching) Palette.Bright else Color.White.copy(alpha = .6f), RoundedCornerShape(24.dp)))
                if (v.guess.isNotEmpty()) Text(v.guess, Modifier.align(Alignment.TopCenter).padding(12.dp).clip(CircleShape).background(Palette.Back.copy(alpha = .7f)).padding(horizontal = 14.dp, vertical = 6.dp), Palette.Heading)
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
                when {
                    sheet == Sheet.PLACE -> Places(v)
                    sheet == Sheet.AROUND -> Keys { for (w in Want.asked) Key(w.title) { sheet = Sheet.NONE; scout.look(w) } }
                    v.question.isNotEmpty() -> {
                        Text(v.question, color = Palette.Heading, style = MaterialTheme.typography.titleLarge)
                        Text(if (v.hearing) "Слушаю. Скажите, например: в магазине. Или коснитесь." else "Коснитесь места или сразу снимка.", color = Palette.Muted)
                        Keys { for (m in PLACES) Key(m.title) { Situation.name(m) } }
                    }
                    else -> Answer(v, kind)
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                val each = Modifier.weight(1f)
                Key("Что рядом", sheet == Sheet.AROUND, each) { sheet = if (sheet == Sheet.AROUND) Sheet.NONE else Sheet.AROUND }
                if (v.sides > 0) Key("Спросить", modifier = each) { ask() }
                Key("${v.place.title} ▾", sheet == Sheet.PLACE || v.place != Mode.AUTO, each) { sheet = if (sheet == Sheet.PLACE) Sheet.NONE else Sheet.PLACE }
            }
        }
    }

    /** Where one is, when it is not to be guessed, and what is set once. */
    @Composable
    private fun Places(v: Scout.View) {
        Text("«Авто» определяет место само. Выбор держится полчаса.", color = Palette.Muted)
        Keys { for (m in listOf(Mode.AUTO) + PLACES) Key(m.title, m == v.place) { sheet = Sheet.NONE; Situation.name(m) } }
        Keys {
            Key("Говорить вслух", aloud) { aloud = !aloud; settings.scoutAloud = aloud; if (!aloud) scout.quiet() }
            Key("Спрашивать, где я", asks) { asks = !asks; settings.scoutAsks = asks }
        }
    }

    @Composable
    private fun Answer(v: Scout.View, kind: Mode) {
        val said = v.find?.what.orEmpty().ifEmpty { if (v.story.isEmpty()) v.seen.said else "" }
        if (v.advice.isNotEmpty()) Text(linked(v.advice), color = Palette.Heading, style = MaterialTheme.typography.titleMedium)
        if (v.story.isNotEmpty()) Text(linked(v.story), color = Color.White, style = MaterialTheme.typography.bodyLarge)
        else Text(said.ifEmpty { if (v.busy) "Смотрю…" else v.place.hint }, color = if (said.isEmpty()) Palette.Muted else Color.White, style = MaterialTheme.typography.titleMedium)
        // The map asks to be named.
        if (v.want != null && v.story.isNotEmpty()) Text("Карта: © участники OpenStreetMap, описания: Википедия. Коснитесь названия, чтобы проложить путь.", color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
        // Which shops and what money are meant depends on the country.
        if (said.isEmpty() && !v.busy && (kind == Mode.SHOP || kind == Mode.FLEA)) Text("${v.land.name}, ${v.land.money.title}", color = Palette.Muted)
        v.verdict?.let {
            Text(it.text, color = when (it.deal) { Deal.GOOD -> Palette.Bright; Deal.USUAL -> Palette.Heading; Deal.DEAR -> Palette.Warn; Deal.UNKNOWN -> Color.White }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }
        if (v.searching && v.verdict == null && v.story.isEmpty()) when (kind) { Mode.FLEA -> "Ищу, за сколько такие продавали…"; Mode.SHOP -> "Ищу цены: ${v.seen.name}"; Mode.MUSEUM, Mode.WALK -> "Ищу подробности…"; Mode.MENU -> "Перевожу…"; else -> null }?.let { Text(it, color = Palette.Muted) }
        v.find?.let { f ->
            if (f.check.isNotEmpty()) Text("Проверьте: ${f.check}")
            if (f.about.isNotEmpty()) Text(linked(f.about))
            for (e in f.examples) Text(linked("• $e"), color = Palette.Muted)
            if (f.sure.isNotEmpty()) Text("Уверенность: ${f.sure}", color = Palette.Muted)
        }
        v.market?.let { m ->
            val money = v.land.money
            val range = listOfNotNull(v.seen.tag?.takeIf { kind == Mode.SHOP }?.let { "на ценнике ${money.say(it)}" }, m.usual?.let { "обычно ${money.say(it)}" }, m.low?.let { "от ${money.say(it)}" }).joinToString(", ")
            Text(linked((if (kind == Mode.FLEA) "Новая вещь в магазинах. " else "") + "${m.name}: $range. " + if (m.url.isEmpty()) m.from else "[${m.from}](${m.url})"), color = Palette.Muted)
        }
        for (t in listOf(v.trouble, trouble)) if (t.isNotEmpty()) Text(t, color = Palette.Warn)
        if (v.sides > 0 && !v.busy) Keys {
            if (kind.side.isNotEmpty()) Key(kind.side) { touched(Wish.SIDE) }
            Key("Google Объектив") { lens() }
        }
        if (percent >= 0) Text("Скачиваю модели для телефона, $percent %. Смотреть можно уже сейчас.", color = Palette.Muted)
        else if (lacking) Key("Скачать модели, 115 МБ") { fetch() }
    }

    /** As many in a row as there is room for, the rest below: nothing hides behind the edge. */
    @Composable
    private fun Keys(content: @Composable () -> Unit) = FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { content() }

    @Composable
    private fun Key(title: String, active: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(modifier.clip(CircleShape).background(Palette.Card).border(1.dp, if (active) Palette.Accent else Palette.Line, CircleShape)
        .clickable(role = Role.Button, onClick = onClick).heightIn(min = 44.dp).padding(horizontal = 14.dp), Alignment.Center) {
        Text(title, color = if (active) Palette.Accent else Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }

    private companion object {
        const val TAG = "Scout"
        /** So often a frame is glanced at: coarse brightness only, that costs next to nothing. */
        const val EVERY_MS = 80L
        const val BACK_MS = 1_000L
        /** What one may choose by hand. */
        val PLACES = Mode.entries - Mode.AUTO - Mode.TALK
        val LENS = listOf("com.google.android.googlequicksearchbox" to "com.google.android.apps.search.lens.LensShareEntryPointActivity",
            "com.google.ar.lens" to "com.google.vr.apps.ornament.app.lens.LensLauncherActivity")
    }
}
