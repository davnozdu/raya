package com.davnozdu.openvision

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.davnozdu.openvision.text.Frost
import com.davnozdu.openvision.ui.AppTheme
import com.davnozdu.openvision.ui.Palette
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A grown-up prepares the talk with Father Frost here, and then gives the phone to the child, see [Holiday]. */
class HolidayActivity : ComponentActivity() {
    private val settings by lazy { Settings(this) }
    private val holiday by lazy { Holiday(applicationContext, lifecycleScope, settings) }
    private var talking by mutableStateOf(false)
    private var recorded by mutableStateOf(false)
    private var trouble by mutableStateOf("")

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) start() else trouble = "Без микрофона Дед Мороз не услышит ребёнка." }
    private val recording = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) keep(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        recorded = holiday.message.isFile
        setContent { AppTheme { Screen() } }
    }

    override fun onStop() { finishTalk(); super.onStop() }
    override fun onDestroy() { holiday.close(); super.onDestroy() }

    private fun keep(uri: Uri) {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val to = holiday.message.apply { parentFile?.mkdirs() }
                    val part = File(to.path + ".part")
                    (contentResolver.openInputStream(uri) ?: throw IOException("файл не открылся")).use { from -> part.outputStream().use { from.copyTo(it) } }
                    if (!part.renameTo(to)) throw IOException("файл не сохранился")
                }
                recorded = true
                trouble = ""
            } catch (e: IOException) { trouble = "Запись не загрузилась: ${e.message}" } catch (e: SecurityException) { trouble = "Запись не загрузилась: нет доступа к файлу" }
        }
    }

    private fun start() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { permission.launch(Manifest.permission.RECORD_AUDIO); return }
        if (!settings.ready) { trouble = "Сначала подключите ИИ: «Настройки» → «ИИ»."; return }
        // The words of the child are not for the assistant, and the microphone is needed here.
        AssistantService.stop(this)
        trouble = ""
        talking = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        holiday.begin()
    }

    private fun finishTalk() {
        talking = false
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        holiday.stop()
    }

    /** From here on the reading program has its own process: it begins to read by itself. */
    private fun hand(tale: String) {
        try {
            startActivity(Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(SKAZ).putExtra(Intent.EXTRA_TEXT, tale))
            holiday.handedOver()
        } catch (e: ActivityNotFoundException) { Log.i(TAG, "no Skaz, read here"); holiday.read(tale) }
    }

    private fun openSkaz() {
        val page = packageManager.getLaunchIntentForPackage(SKAZ)
        if (page == null) trouble = "«Сказ» на телефоне не найден. Сказку прочитает «Рая»." else startActivity(page)
    }

    @Composable
    private fun Screen() {
        val v by holiday.view.collectAsStateWithLifecycle()
        LaunchedEffect(v.tale) { if (v.tale.isNotEmpty()) hand(v.tale) }
        BackHandler(talking) { finishTalk() }
        Column(Modifier.fillMaxSize().background(Palette.Back).systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(14.dp)) {
            if (talking) Talk(v) else Prepare()
        }
    }

    @Composable
    private fun Talk(v: Holiday.View) {
        val title = when (v.step) {
            Holiday.Step.LISTENING -> "Говори, я слушаю"
            Holiday.Step.THINKING -> "Дед Мороз думает"
            Holiday.Step.WAITING -> "Нажми и говори"
            Holiday.Step.TALE -> "Сказка"
            else -> "Дед Мороз"
        }
        Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), Alignment.Center) {
            Box(Modifier.size(240.dp).clip(CircleShape).background(if (v.step == Holiday.Step.LISTENING || v.step == Holiday.Step.WAITING) Palette.Deep else Palette.Card).border(3.dp, Palette.Accent, CircleShape)
                .clickable(v.step == Holiday.Step.WAITING, role = Role.Button) { holiday.again() }, Alignment.Center) {
                Text(title, Modifier.padding(20.dp), Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineSmall)
            }
        }
        if (v.said.isNotEmpty()) Text(v.said, Modifier.fillMaxWidth(), Palette.Heading, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        if (v.trouble.isNotEmpty()) Text(v.trouble, color = Palette.Warn)
        Keys {
            Key("Сказка") { holiday.askForTale() }
            Key("Попрощаться") { holiday.bye() }
            Key("Закончить") { finishTalk() }
        }
    }

    @Composable
    private fun Prepare() {
        Text("Дед Мороз для ребёнка", color = Palette.Heading, style = MaterialTheme.typography.headlineSmall)
        Text("Ребёнок поговорит с Дедом Морозом, услышит послание от близкого и сказку. Будьте рядом.", color = Palette.Muted)
        Field("Имя ребёнка", settings.holidayName) { settings.holidayName = it }
        Field("Сколько лет", settings.holidayAge) { settings.holidayAge = it }
        Field("Что любит, чему научился (по желанию)", settings.holidayLikes, 2) { settings.holidayLikes = it }
        Text("Это и слова ребёнка получит выбранный ИИ. На телефоне разговор не сохраняется.", color = Palette.Muted, style = MaterialTheme.typography.bodySmall)

        Text("Послание от близкого", color = Color.White, style = MaterialTheme.typography.titleMedium)
        Text(if (recorded) "Запись загружена. Она прозвучит после приветствия." else "Запись, которую близкий человек сам сделал для ребёнка.", color = Palette.Muted)
        Keys {
            Key(if (recorded) "Заменить запись" else "Выбрать запись") { recording.launch(arrayOf("audio/*", "application/ogg", "video/mp4")) }
            if (recorded) Key("Убрать") { holiday.message.delete(); recorded = false }
        }

        Text("Сказка", color = Color.White, style = MaterialTheme.typography.titleMedium)
        Text("Читает «Сказ» тем голосом, который в нём выбран. Чтобы это был голос близкого, загрузите в «Сказ» запись его речи на 6–10 секунд. Только с его согласия.", color = Palette.Muted)
        var reader by remember { mutableStateOf(settings.holidayReader) }
        Keys {
            for (r in Frost.Reader.entries) Key(r.title, reader == r.name) { reader = r.name; settings.holidayReader = r.name }
            Key("Открыть «Сказ»") { openSkaz() }
        }
        Field("Своя сказка, первая строка название (по желанию)", settings.holidayTale, 3) { settings.holidayTale = it }

        if (trouble.isNotEmpty()) Text(trouble, color = Palette.Warn)
        Box(Modifier.fillMaxWidth().clip(CircleShape).background(Palette.Accent).clickable(role = Role.Button) { start() }.heightIn(min = 60.dp), Alignment.Center) {
            Text("Начать", color = Palette.Back, style = MaterialTheme.typography.titleMedium)
        }
    }

    @Composable
    private fun Field(label: String, initial: String, lines: Int = 1, onChange: (String) -> Unit) {
        var value by remember { mutableStateOf(initial) }
        OutlinedTextField(value, { value = it; onChange(it) }, Modifier.fillMaxWidth(), label = { Text(label) }, shape = RoundedCornerShape(16.dp), singleLine = lines == 1, minLines = lines, maxLines = 8)
    }

    @Composable
    private fun Keys(content: @Composable () -> Unit) = FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { content() }

    @Composable
    private fun Key(title: String, active: Boolean = false, onClick: () -> Unit) = Box(Modifier.clip(CircleShape).background(Palette.Card).border(1.dp, if (active) Palette.Accent else Palette.Line, CircleShape)
        .clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp), Alignment.Center) {
        Text(title, color = if (active) Palette.Accent else Color.White, style = MaterialTheme.typography.labelLarge)
    }

    private companion object {
        const val TAG = "Holiday"
        const val SKAZ = "com.davnozdu.supertonic.tts.fork"
    }
}
