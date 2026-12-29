package com.davnozdu.openvision

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.davnozdu.openvision.PhoneTalk.Step
import com.davnozdu.openvision.speech.Skaz
import com.davnozdu.openvision.text.Story
import com.davnozdu.openvision.ui.AppTheme
import com.davnozdu.openvision.ui.Dial
import com.davnozdu.openvision.ui.Entry
import com.davnozdu.openvision.ui.Go
import com.davnozdu.openvision.ui.Key
import com.davnozdu.openvision.ui.Keys
import com.davnozdu.openvision.ui.Palette
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException

/** «Родной голос»: a grown-up chooses the voice and the tales, and the child talks with the magic book, see [Storyteller]. */
class StoryActivity : ComponentActivity() {
    private val settings by lazy { Settings(this) }
    private val book by lazy { Storyteller(applicationContext, lifecycleScope, settings) }
    private var talking by mutableStateOf(false)
    /** The talk about a book was begun in KOReader, and there it ends. */
    private var fromReader = false
    private var trouble by mutableStateOf("")
    private var voices by mutableStateOf(emptyList<Skaz.Voice>())
    private var asked by mutableStateOf(false)
    private var tales by mutableStateOf(emptyList<Tales.Tale>())
    private var sample by mutableStateOf<File?>(null)
    private var player by mutableStateOf<MediaPlayer?>(null)
    private var writing by mutableStateOf(false)

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) start() else trouble = "Без микрофона книга не услышит ребёнка." }
    private val sound = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) take(uri) }
    private val books = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { add(it) }
    /** Skaz has made a voice of the recording: it reads the tales from now on, here and in KOReader. */
    private val made = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringExtra("voice")?.takeIf { result.resultCode == RESULT_OK && it.isNotBlank() }?.let { settings.storyVoice = it; settings.storyByVoice = true; refresh() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        sample = folder().listFiles()?.firstOrNull()
        setContent { AppTheme { Screen() } }
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) accept(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); accept(intent) }

    /** KOReader gives the talk back. */
    private fun accept(intent: Intent) {
        // «Расскажи сказку», said to the assistant.
        if (intent.getBooleanExtra("begin", false) && referrer?.host == packageName) { fromReader = false; start(); return }
        val back = Reader.back(intent, referrer) ?: return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { trouble = "Без микрофона книга не услышит ребёнка."; return }
        AssistantService.stop(this)
        hush()
        talking = true
        fromReader = back.id.isEmpty() && !back.missing
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        book.back(back)
    }

    override fun onStart() { super.onStart(); refresh() }
    /** While KOReader reads, the talk waits for it. */
    override fun onStop() { hush(); if (book.away == null) finishTalk(); super.onStop() }
    override fun onDestroy() { book.close(); super.onDestroy() }

    /** Coming back from Skaz, the new voice is there. */
    private fun refresh() {
        lifecycleScope.launch {
            tales = withContext(Dispatchers.IO) { book.tales.all() }
            voices = book.skaz.voices()
            asked = true
            // One voice made of a recording: it is clear which is meant.
            if (settings.storyVoice.isEmpty()) voices.singleOrNull { it.own }?.let { settings.storyVoice = it.name }
        }
    }

    private fun folder() = File(cacheDir, "lens/voice")

    private fun name(uri: Uri) = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }

    private fun take(uri: Uri) {
        lifecycleScope.launch {
            try {
                sample = withContext(Dispatchers.IO) {
                    folder().deleteRecursively()
                    folder().mkdirs()
                    // Skaz offers the name of the file as the name of the voice.
                    val to = File(folder(), (name(uri) ?: "voice").replace(Regex("[/\\\\\\p{Cntrl}]"), "_").takeLast(80))
                    (contentResolver.openInputStream(uri) ?: throw IOException("файл не открылся")).use { from -> to.outputStream().use { from.copyTo(it) } }
                    to
                }
                trouble = ""
            } catch (e: IOException) { trouble = "Образец не загрузился: ${e.message}" } catch (e: SecurityException) { trouble = "Образец не загрузился: нет доступа к файлу" }
        }
    }

    private fun hush() { player?.release(); player = null }

    private fun hear(file: File) {
        if (player != null) { hush(); return }
        val one = MediaPlayer()
        try {
            one.setDataSource(file.path)
            one.setOnCompletionListener { hush() }
            one.prepare()
            one.start()
            player = one
        } catch (e: IOException) { one.release(); trouble = "Этот файл не звучит. Выберите запись голоса." }
    }

    /** Skaz cleans the recording and makes a voice of it. */
    private fun hand(file: File) {
        hush()
        val uri = FileProvider.getUriForFile(this, "$packageName.shared", file)
        try {
            made.launch(Intent(Intent.ACTION_SEND).setType("audio/*").setPackage(Skaz.PACKAGE).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .apply { clipData = ClipData.newRawUri("", uri) })
        } catch (e: ActivityNotFoundException) {
            Log.i(TAG, "Skaz takes no recordings yet")
            trouble = if (book.skaz.installed) "Этот «Сказ» ещё не принимает запись отсюда, нужна бета 22. Пока загрузите её в самом «Сказе»: «Свой голос по образцу»." else "«Сказ» на телефоне не найден."
        }
    }

    private fun add(uris: List<Uri>) {
        if (uris.isEmpty()) return
        lifecycleScope.launch {
            val bad = mutableListOf<String>()
            withContext(Dispatchers.IO) {
                for (uri in uris) {
                    val name = name(uri) ?: "Сказка"
                    try {
                        val file = kept(uri)
                        if (name.endsWith(".epub", true) || contentResolver.getType(uri) == "application/epub+zip") {
                            if (!file) throw IOException()
                            book.tales.add(epub(uri) ?: name.substringBeforeLast('.').replace('_', ' '), "", uri.toString(), epub = true)
                            continue
                        }
                        val bytes = (contentResolver.openInputStream(uri) ?: throw IOException()).use { it.readBytes() }
                        val raw = decode(bytes)
                        val (title, text) = Story.plain(raw)
                        if (text.count { it.isLetter() } < 50) throw IOException()
                        book.tales.add(title ?: name.substringBeforeLast('.').replace('_', ' '), text, if (file && raw.contains("<FictionBook")) uri.toString() else "")
                    } catch (e: IOException) { bad += name } catch (e: SecurityException) { bad += name }
                }
            }
            tales = withContext(Dispatchers.IO) { book.tales.all() }
            trouble = if (bad.isEmpty()) "" else "Не прочитались: ${bad.joinToString()}. Подходят файлы txt, fb2 и epub из памяти телефона."
        }
    }

    /** KOReader opens the file itself, also tomorrow. */
    private fun kept(uri: Uri) = try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); true } catch (_: SecurityException) { false }

    private fun epub(uri: Uri): String? = (contentResolver.openInputStream(uri) ?: throw IOException()).use { from ->
        ZipInputStream(from).use { zip -> generateSequence { zip.nextEntry }.firstOrNull { it.name.endsWith(".opf", true) }?.let { Story.title(String(zip.readBytes(), Charsets.UTF_8)) } }
    }

    /** Old Russian files are not in UTF-8. */
    private fun decode(bytes: ByteArray): String = try { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF") }
        catch (_: CharacterCodingException) { String(bytes, Charset.forName("windows-1251")) }

    private fun write(about: String) {
        if (writing) return
        writing = true
        trouble = ""
        lifecycleScope.launch {
            try { book.make(about); tales = withContext(Dispatchers.IO) { book.tales.all() } }
            catch (e: IOException) { trouble = "Сказка не сочинилась: ${e.message}" } catch (e: JSONException) { trouble = "Сказка не сочинилась." } finally { writing = false }
        }
    }

    private fun start() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { permission.launch(Manifest.permission.RECORD_AUDIO); return }
        // The words of the child are not for the assistant, and the microphone is needed here.
        AssistantService.stop(this)
        hush()
        trouble = ""
        talking = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        book.begin()
    }

    private fun finishTalk() {
        // She was only out of the way while the microphone was needed here.
        if (talking && settings.stay) AssistantService.wake(this, false)
        talking = false
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        book.leave()
        tales = book.tales.all()
    }

    /** The book stays paused: to read on there is «читаем дальше». */
    private fun enough() {
        finishTalk()
        if (!fromReader) return
        fromReader = false
        val reader = Reader(this)
        reader.front()?.let { reader.open(this, it) }
    }

    @Composable
    private fun Screen() {
        val v by book.view.collectAsStateWithLifecycle()
        LaunchedEffect(v.order) { v.order?.let { if (Reader(this@StoryActivity).open(this@StoryActivity, it)) book.handed() else book.unopened() } }
        BackHandler(talking) { enough() }
        Column(Modifier.fillMaxSize().background(Palette.Back).systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(14.dp)) {
            if (talking) Talk(v) else Prepare(v)
        }
    }

    @Composable
    private fun Talk(v: PhoneTalk.View) {
        val title = when (v.step) {
            Step.LISTENING -> if (book.grown) "Слушаю" else "Говори, я слушаю"
            Step.THINKING -> if (book.grown) "Думаю" else "Листаю страницы"
            Step.WAITING -> if (book.grown) "Нажмите и говорите" else "Нажми и говори"
            Step.TALE -> "Коснись, чтобы сказать"
            Step.IDLE -> if (book.grown) "Разговор окончен" else "Спокойной ночи"
            Step.SPEAKING -> if (book.grown) "Рая" else "Волшебная книга"
        }
        if (v.title.isNotEmpty()) Text(v.title, Modifier.fillMaxWidth(), Palette.Heading, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
        Dial(title, v.step == Step.LISTENING || v.step == Step.WAITING, v.step == Step.TALE || v.step == Step.WAITING || v.step == Step.SPEAKING) { book.touched() }
        if (v.said.isNotEmpty()) Text(v.said, Modifier.fillMaxWidth(), Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        if (v.trouble.isNotEmpty()) Text(v.trouble, color = Palette.Warn)
        Keys { Key("Закончить") { enough() } }
    }

    @Composable
    private fun Prepare(v: PhoneTalk.View) {
        Text("Родной голос", color = Palette.Heading, style = MaterialTheme.typography.headlineSmall)
        Text("Голос близкого человека читает любые книги, которые вы просите у «Раи»: «почитай книгу …». А «волшебная книга» рассказывает им сказки ребёнку, болтает с ним обо всём и помнит, где вы остановились. Она говорит, что она книга, и за этого человека не отвечает.", color = Palette.Muted)

        Head("Голос")
        Text("Запись 6–10 секунд спокойной речи в тишине. Берите голос только с согласия того, чей он.", color = Palette.Muted)
        Keys {
            Key(if (sample == null) "Выбрать образец" else "Другой образец") { sound.launch(arrayOf("audio/*", "application/ogg")) }
            sample?.let { file ->
                Key(if (player != null) "Остановить" else "Прослушать", player != null) { hear(file) }
                Key("Сделать голос в «Сказе»") { hand(file) }
            }
        }
        var voice by remember(voices) { mutableStateOf(settings.storyVoice) }
        val own = voices.filter { it.own }
        if (asked && voices.isEmpty()) Text("«Сказ» не показал голосов. Откройте его и выберите модель Shtorm.", color = Palette.Warn)
        if (voices.isNotEmpty()) {
            Text(if (own.isEmpty()) "Своих голосов пока нет. Для пробы подойдёт любой голос «Сказа»:" else "Кто читает:", color = Palette.Muted)
            var all by remember { mutableStateOf(false) }
            val chosen = voices.firstOrNull { it.name == voice }
            val shown = if (all) voices else (own + voices.filter { !it.own }.take(if (own.isEmpty()) 6 else 0) + listOfNotNull(chosen)).distinct()
            Keys {
                for (one in shown) Key(one.title, one.name == voice) { voice = one.name; settings.storyVoice = one.name }
                if (shown.size < voices.size) Key("Все голоса: ${voices.size}") { all = true }
            }
            if (chosen != null) Keys { Key(if (v.step == Step.IDLE) "Послушать, как читает" else "Остановить", v.step != Step.IDLE) { if (v.step == Step.IDLE) book.sample() else book.stop() } }
            if (v.trouble.isNotEmpty()) Text(v.trouble, color = Palette.Warn)
        }
        var every by remember { mutableStateOf(settings.storyVoiceAll) }
        Text("Что читать этим голосом", color = Palette.Muted)
        Keys {
            Key("Все книги", every) { every = true; settings.storyVoiceAll = true }
            Key("Только сказки", !every) { every = false; settings.storyVoiceAll = false }
        }
        if (every) Text("Книги, открытые через «Раю», KOReader прочитает одним этим голосом, без голосов героев из «Сказа». Начатое в самом KOReader чтение не меняется.", color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
        Text("Чей это голос", color = Palette.Muted)
        var lender by remember { mutableStateOf(settings.storyLender) }
        Keys { for (one in Story.Lender.entries) Key(one.title, one.name == lender) { lender = one.name; settings.storyLender = one.name } }

        Head("Сказки для ребёнка")
        for (tale in tales) {
            Text(tale.title + if (tale.done) ", прочитана" else if (tale.begun) ", прочитано ${tale.percent}%" else "", color = Color.White)
            Keys {
                if (tale.at > 0) Key("Читать с начала") { book.tales.mark(tale.id, 0); tales = book.tales.all() }
                Key("Убрать") { book.tales.remove(tale.id); tales = book.tales.all() }
            }
        }
        Keys { Key("Добавить книги epub, fb2, txt") { books.launch(arrayOf("application/epub+zip", "text/*", "application/x-fictionbook+xml", "application/fb2", "application/xml", "application/octet-stream")) } }
        var far by remember { mutableStateOf(settings.storyReader) }
        var spoken by remember { mutableStateOf(settings.storyByVoice) }
        Keys { Key("Открывать по словам «расскажи сказку»", spoken) { spoken = !spoken; settings.storyByVoice = spoken } }
        Text("Кто читает вслух", color = Palette.Muted)
        Keys {
            Key("Сама «Рая»", !far) { far = false; settings.storyReader = false }
            Key("KOReader", far) { far = true; settings.storyReader = true }
        }
        if (far) Text(if (Reader(this@StoryActivity).installed) "Нужен плагин «Аудиокнига» 0.7.1.1. Разговор ведёт «Рая», а книга открывается в KOReader и читается тем же голосом. В подготовленной в «Сказе» книге звучат ещё голоса героев и музыка. Кнопка «Позвать Раю» возвращает разговор. В первый раз KOReader спросит разрешения, попробуйте без ребёнка."
            else "KOReader на телефоне не найден.", color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
        else if (tales.any { it.closed }) Text("Книги epub читает только KOReader.", color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
        var about by remember { mutableStateOf("") }
        Entry("О чём сочинить новую сказку", "") { about = it }
        Keys { Key(if (writing) "Сочиняю…" else "Сочинить заранее", writing) { write(about) } }

        Head("Ребёнок")
        Entry("Имя", settings.holidayName) { settings.holidayName = it }
        Entry("Сколько лет", settings.holidayAge) { settings.holidayAge = it }
        Entry("Письмо от близкого: его собственные слова", settings.storyLetter, 3) { settings.storyLetter = it }
        Entry("Указания книге: о чём говорить, чего не касаться", settings.storyOrders, 2) { settings.storyOrders = it }
        var keeps by remember { mutableStateOf(settings.storyKeeps) }
        Keys {
            Key("Помнить, о чём говорили", keeps) { keeps = !keeps; settings.storyKeeps = keeps }
            if (settings.storyMemory.isNotEmpty()) Key("Забыть всё") { settings.storyMemory = ""; keeps = false; settings.storyKeeps = false }
        }
        if (keeps) Text(settings.storyMemory.ifEmpty { "После «на сегодня хватит» здесь появятся несколько строк о разговоре. Они хранятся на телефоне и уходят ИИ в следующий раз." }, color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
        Text("Имя, возраст, указания, слова ребёнка и отрывок сказки получает выбранный ИИ. Образец голоса остаётся на телефоне.", color = Palette.Muted, style = MaterialTheme.typography.bodySmall)

        if (trouble.isNotEmpty()) Text(trouble, color = Palette.Warn)
        Go("Начать") { start() }
    }

    @Composable
    private fun Head(text: String) = Text(text, color = Color.White, style = MaterialTheme.typography.titleMedium)

    private companion object { const val TAG = "Story" }
}
