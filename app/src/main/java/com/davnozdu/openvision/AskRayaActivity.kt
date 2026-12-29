package com.davnozdu.openvision

import android.Manifest
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModelProvider
import com.davnozdu.openvision.ui.AppTheme
import com.davnozdu.openvision.ui.Icons
import com.davnozdu.openvision.ui.Palette

/** Incoming text is untrusted data. Never pass it into the voice command or tools pipeline. */
class AskRayaActivity : ComponentActivity() {
    private val model by lazy { ViewModelProvider(this)[AskModel::class.java] }
    private val mayHear = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) model.hear() else model.warning = "Чтобы спрашивать голосом, разрешите Рае микрофон."
    }
    /** Opened by the button of the keyboard: she listens at once, as soon as she is seen. */
    private var listenFirst = false
    /** The way back into the field of the keyboard that has asked. Only that keyboard may be at the end of it. */
    private val back by lazy {
        runCatching { IntentCompat.getParcelableExtra(intent, REPLY, PendingIntent::class.java) }.getOrNull()?.takeIf { it.creatorPackage == KEYBOARD && it.isBroadcast }
    }
    /** The text was chosen in a field that may be written to: Android puts the answer there itself. */
    private val replaces get() = intent.action == Intent.ACTION_PROCESS_TEXT && !intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val key = when (intent.action) {
            Intent.ACTION_PROCESS_TEXT -> Intent.EXTRA_PROCESS_TEXT
            Intent.ACTION_SEND -> Intent.EXTRA_TEXT
            else -> return finish()
        }
        model.begin(runCatching { intent.getCharSequenceExtra(key)?.toString().orEmpty() }.getOrDefault(""))
        listenFirst = savedInstanceState == null && back != null && intent.getBooleanExtra(LISTEN, false)
        setContent { AppTheme { Ask() } }
    }

    override fun onStart() { super.onStart(); model.look() }

    override fun onResume() {
        super.onResume()
        if (listenFirst) { listenFirst = false; hear() }
    }

    override fun onStop() {
        if (!isChangingConfigurations) model.leave()
        super.onStop()
    }

    private fun hear() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) model.hear() else mayHear.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun insert() {
        val way = back
        if (way == null) setResult(RESULT_OK, Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, model.answer))
        else try { way.send(this, 0, Intent().putExtra(Intent.EXTRA_TEXT, model.answer)) } catch (e: PendingIntent.CanceledException) {
            Log.w("AskRaya", "no way back", e)
            model.warning = "Клавиатура уже не ждёт ответ. Скопируйте его."
            return
        }
        finish()
    }

    private fun copy() = getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Рая", model.answer))

    private fun paste() {
        val text = runCatching {
            val clip = getSystemService(ClipboardManager::class.java)?.primaryClip
            if (clip == null || clip.itemCount == 0 || clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true) null else clip.getItemAt(0).text?.toString()
        }.getOrNull()
        if (text.isNullOrBlank() || AskModel.linked(text)) model.warning = "В буфере нет доступного текста."
        else { model.warning = ""; model.source = listOf(model.source, text).filter { it.isNotBlank() }.joinToString("\n") }
    }

    @Composable
    private fun Ask() {
        val m = model
        var archive by rememberSaveable { mutableStateOf(false) }
        var options by rememberSaveable { mutableStateOf(false) }
        var showContact by rememberSaveable { mutableStateOf(false) }
        val focus = LocalFocusManager.current
        val scroll = rememberScrollState()
        // The answer grows at the top.
        LaunchedEffect(m.busy) { if (m.busy) { focus.clearFocus(); scroll.animateScrollTo(0) } }
        if (archive) ArchivePanel(m.settings, { archive = false }) { m.source = it; m.contact = "" }
        Column(Modifier.fillMaxSize().background(Palette.Back).systemBarsPadding().imePadding().verticalScroll(scroll).padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Спросить Раю", style = MaterialTheme.typography.headlineSmall, color = Palette.Heading)
                TextButton(onClick = { finish() }) { Text("Закрыть") }
            }
            if (m.ears.isNotEmpty()) Heard(m)
            if (m.busy || m.answer.isNotEmpty()) Answer(m)
            if (m.warning.isNotBlank()) Text(m.warning, color = Palette.Warn)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { archive = true }, enabled = !m.busy) { Text("Архив") }
                TextButton(onClick = { options = !options }) { Text("Озвучка") }
                TextButton(enabled = !m.busy, onClick = { m.privately = !m.privately }) { Text(if (m.privately) "Инкогнито ✓" else "Инкогнито") }
            }
            if (m.privately) Text("Вопросы из этого окна не пишутся в архив Раи. Внешний ИИ получит запрос.", color = Palette.Muted)
            if (options) Options(m)
            OutlinedTextField(m.source, { m.source = it }, Modifier.fillMaxWidth(), enabled = !m.busy, label = { Text("Письмо или сообщение") }, minLines = 2, maxLines = 6)
            TextButton(enabled = !m.busy, onClick = ::paste) { Text("Вставить из буфера") }
            if (!m.privately) {
                TextButton(onClick = { showContact = !showContact }) { Text(m.contact.ifBlank { "Указать контакт" }) }
                if (showContact) ContactField(m.contact) { m.contact = it }
            }
            Text(if (m.ready) "По нажатию кнопки текст и задание получит ${m.provider.title}." else "Сначала подключите ${m.provider.title} в настройках Раи.", color = Palette.Muted)
            if (m.source.length > AskModel.MOST) Text("Сократите текст до 24 000 символов.", color = Palette.Warn)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val can = m.fits && m.source.isNotBlank()
                OutlinedButton(onClick = { m.ask(AskModel.TRANSLATE + " без комментариев.") }, enabled = can) { Text("Перевести") }
                OutlinedButton(onClick = { m.ask("Коротко объясни суть. Укажи сроки и что требуется от адресата, если это есть в тексте.") }, enabled = can) { Text("В чём суть?") }
            }
            OutlinedTextField(m.question, { m.deafen(); if (it.length <= AskModel.LONGEST) m.question = it }, Modifier.fillMaxWidth(), enabled = !m.busy,
                label = { Text("Напишите или скажите вопрос") }, maxLines = 4,
                trailingIcon = { IconButton({ if (m.ears.isEmpty()) hear() else m.deafen() }, enabled = m.ready && !m.busy) { Icon(Icons.Mic, if (m.ears.isEmpty()) "Спросить голосом" else "Не слушать", tint = Palette.Accent) } })
            Button(onClick = { m.ask(m.question) }, enabled = m.fits && m.question.isNotBlank() && m.ears.isEmpty(), modifier = Modifier.fillMaxWidth()) { Text("Спросить Раю") }
        }
    }

    @Composable
    private fun Heard(m: AskModel) = Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.large, Palette.Card) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(m.ears, color = Palette.Accent, style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { m.deafen() }) { Text("Отмена") }
            }
            LinearProgressIndicator(Modifier.fillMaxWidth())
            if (m.question.isNotBlank()) Text(m.question, color = Palette.Heading)
        }
    }

    @Composable
    private fun Answer(m: AskModel) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        if (m.question.isNotBlank()) Text(m.question, color = Palette.Muted)
        if (m.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (m.answer.isNotEmpty()) SelectionContainer { Text(m.answer, color = Palette.Heading) }
        if (m.busy) TextButton(onClick = { m.stop() }) { Text("Остановить") }
        else {
            if (back != null || replaces) Button(onClick = ::insert, Modifier.fillMaxWidth()) { Text(if (back != null) "Вставить в чат" else "Вставить вместо выделенного") }
            Row {
                TextButton(onClick = ::copy) { Text("Копировать") }
                TextButton(onClick = { m.read(m.answer) }) { Text("Прочитать") }
                TextButton(onClick = { m.hush() }) { Text("Стоп") }
            }
        }
    }

    @Composable
    private fun Options(m: AskModel) {
        Row(verticalAlignment = Alignment.CenterVertically) { Switch(m.speak, { m.speak = it }); Text("  Читать ответы через Сказ") }
        Row(verticalAlignment = Alignment.CenterVertically) { Switch(m.original, { m.original = it }); Text(if (m.original) "  Ответ на языке оригинала" else "  Ответ на русском") }
        Row {
            TextButton(onClick = { m.read(m.source) }, enabled = m.source.isNotBlank()) { Text("Читать оригинал") }
            TextButton(onClick = { m.hush() }) { Text("Стоп") }
        }
    }

    private companion object {
        const val KEYBOARD = "io.github.davnozdu.dictator"
        const val LISTEN = "com.davnozdu.openvision.LISTEN"
        const val REPLY = "com.davnozdu.openvision.REPLY"
    }
}
