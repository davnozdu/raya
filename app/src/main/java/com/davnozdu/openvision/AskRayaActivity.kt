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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModelProvider
import com.davnozdu.openvision.text.Glance
import com.davnozdu.openvision.tools.WebPage
import com.davnozdu.openvision.translate.Lang
import com.davnozdu.openvision.ui.AppTheme
import com.davnozdu.openvision.ui.Icons
import com.davnozdu.openvision.ui.Keys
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
        runCatching { IntentCompat.getParcelableExtra(intent, REPLY, PendingIntent::class.java) }.getOrNull()?.takeIf { it.creatorPackage == Keyboard.APP && it.isBroadcast && Keyboard.here(this) }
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
        model.begin(runCatching { intent.getCharSequenceExtra(key)?.toString().orEmpty() }.getOrDefault(""), runCatching { intent.getStringExtra(LINK) }.getOrNull()?.let(WebPage::address),
            sent = intent.action == Intent.ACTION_SEND && back == null && runCatching { !intent.hasExtra(LINK) }.getOrDefault(false))
        // Only what stays on the phone begins by itself; before the text goes to the AI there is a button to be pressed.
        if (savedInstanceState == null && intent.component?.className?.endsWith(".TranslateText") == true && model.atHome) model.translate()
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
        var showContact by rememberSaveable { mutableStateOf(false) }
        val focus = LocalFocusManager.current
        val scroll = rememberScrollState()
        // The answer grows at the top.
        LaunchedEffect(m.busy) { if (m.busy) { focus.clearFocus(); scroll.animateScrollTo(0) } }
        if (archive) ArchivePanel(m.settings, { archive = false }) { m.source = it; m.contact = "" }
        Column(Modifier.fillMaxSize().background(Palette.Back).systemBarsPadding().imePadding().verticalScroll(scroll).padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Спросить Раю", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, color = Palette.Heading)
                TextButton(onClick = { archive = true }, enabled = !m.busy) { Text("Архив") }
                TextButton(onClick = { finish() }) { Text("Закрыть") }
            }
            if (m.ears.isNotEmpty()) Heard(m)
            if (m.busy || m.answer.isNotEmpty()) Answer(m)
            if (m.warning.isNotBlank()) Text(m.warning, color = Palette.Warn)
            Source(m)
            OutlinedTextField(m.question, { m.deafen(); if (it.length <= AskModel.LONGEST) m.question = it }, Modifier.fillMaxWidth(), enabled = !m.busy,
                label = { Text(if (m.source.isBlank()) "Напишите или скажите вопрос" else "Свой вопрос или что ответить") }, maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { m.ask() }),
                trailingIcon = { IconButton({ if (m.ears.isEmpty()) hear() else m.deafen() }, enabled = m.ready && !m.busy) { Icon(Icons.Mic, if (m.ears.isEmpty()) "Спросить голосом" else "Не слушать", tint = Palette.Accent) } })
            Button(onClick = { m.ask() }, enabled = m.fits && m.question.isNotBlank() && m.ears.isEmpty(), modifier = Modifier.fillMaxWidth()) { Text("Спросить") }
            Keys {
                Switched("Читать вслух", m.speak) { m.speak = it }
                Switched("Инкогнито", m.privately, !m.busy) { m.privately = it }
                if (!m.privately) Switched(m.contact.ifBlank { "Контакт для архива" }, m.contact.isNotBlank(), !m.busy) { showContact = !showContact }
            }
            if (showContact && !m.privately) ContactField(m.contact) { m.contact = it }
            Text((if (m.speak) "Рая прочитает вслух каждый ответ." else "Вслух Рая ответит, только если спросить голосом.") +
                (if (m.privately) " В архив ничего не запишется." else ""), color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
            Text(if (m.ready) (if (m.atHome && m.source.isNotBlank()) "Переводит сам телефон. Остальное получит ${m.provider.title}, когда вы нажмёте кнопку." else "Текст и вопрос получит ${m.provider.title}, когда вы нажмёте кнопку.") else "Сначала подключите ${m.provider.title} в настройках Раи.",
                color = if (m.ready) Palette.Muted else Palette.Warn, style = MaterialTheme.typography.bodySmall)
        }
    }

    /** The text that is asked about, and what is mostly asked of one. Without a text there is only a way to bring one. */
    @Composable
    private fun Source(m: AskModel) {
        if (m.opening) Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) { Text("Открываю статью целиком…", color = Palette.Muted); LinearProgressIndicator(Modifier.fillMaxWidth()) }
        var whole by rememberSaveable { mutableStateOf(false) }
        var editing by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(m.source.isEmpty()) { if (m.source.isEmpty()) { whole = false; editing = false } }
        if (m.source.isEmpty()) { if (!m.opening) OutlinedButton(onClick = ::paste, enabled = !m.busy) { Text("Вставить текст из буфера") }; return }
        val glance = remember(m.source) { Glance.of(m.source) }
        // A field with a whole article in it would halt the window at every letter.
        val field = editing && m.source.length <= LONG
        if (field) OutlinedTextField(m.source, { m.source = it }, Modifier.fillMaxWidth(), enabled = !m.busy, label = { Text("Текст") }, minLines = 2, maxLines = 10)
        else Shown(glance, whole, m.source.length)
        if (m.source.length > AskModel.MOST) Text("Текст слишком длинный: Рая возьмёт до 120 000 знаков.", color = Palette.Warn)
        Keys {
            val can = m.fits && m.source.isNotBlank() && m.ears.isEmpty()
            FilledTonalButton(onClick = { m.translate() }, enabled = m.translatable && m.source.isNotBlank() && m.ears.isEmpty()) { Text(if (m.into == Lang.RU) "Перевести" else "Перевести на ${m.into.into}") }
            FilledTonalButton(onClick = { m.gist() }, enabled = can) { Text("В чём суть?") }
            FilledTonalButton(onClick = { m.reply() }, enabled = can) { Text("Написать ответ") }
        }
        Keys {
            if (!field && (glance.more || whole)) TextButton(onClick = { whole = !whole }) { Text(if (whole) "Свернуть" else "Показать весь текст") }
            TextButton(onClick = { if (m.speaking) m.hush() else m.read(m.source) }, enabled = !m.busy) { Text(if (m.speaking) "Замолчать" else "Прочитать текст") }
            if (m.source.length <= LONG) TextButton(onClick = { editing = !editing }, enabled = !m.busy) { Text(if (field) "Готово" else "Изменить") }
            TextButton(onClick = { m.source = "" }, enabled = !m.busy) { Text("Убрать текст") }
        }
    }

    /** The text as something to read: its title, then paragraph by paragraph from where it begins. [whole]: all of it, in a window of its own that scrolls. */
    @Composable
    private fun Shown(glance: Glance, whole: Boolean, size: Int) = Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.large, Palette.Card) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp)) {
            if (glance.title.isNotEmpty()) Text(glance.title, color = Palette.Heading, style = MaterialTheme.typography.titleMedium, maxLines = if (whole) 8 else 3, overflow = TextOverflow.Ellipsis)
            if (whole) LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(glance.rest) { Text(it, color = Palette.Heading, style = MaterialTheme.typography.bodyMedium) }
            } else for (part in glance.start) Text(part.take(Glance.SHOWN * 3), color = Palette.Heading, style = MaterialTheme.typography.bodyMedium, maxLines = 5, overflow = TextOverflow.Ellipsis)
            if (size > 1_000) Text("Рая возьмёт текст целиком, знаков: ${"%,d".format(java.util.Locale.ROOT, size).replace(',', ' ')}", color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
        }
    }

    @Composable
    private fun Switched(title: String, on: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) =
        FilterChip(on, { change(!on) }, { Text(title) }, enabled = enabled, leadingIcon = if (on) { { Icon(Icons.Check, null, Modifier.size(18.dp)) } } else null)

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
        Text(m.asked, color = Palette.Muted)
        if (m.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (m.answer.isNotEmpty()) SelectionContainer { Text(m.answer, color = Palette.Heading) }
        if (!m.busy && (back != null || replaces)) Button(onClick = ::insert, Modifier.fillMaxWidth()) { Text(if (back != null) "Вставить в чат" else "Вставить вместо выделенного") }
        Row {
            if (m.busy) TextButton(onClick = { m.stop() }) { Text("Остановить") } else TextButton(onClick = ::copy) { Text("Копировать") }
            if (m.speaking) TextButton(onClick = { m.hush() }) { Text("Замолчать") } else if (!m.busy) TextButton(onClick = { m.read(m.answer) }) { Text("Прочитать") }
        }
    }

    companion object {
        /** Where the page is that the text was read from. */
        const val LINK = "com.davnozdu.openvision.LINK"
        private const val LONG = 6_000
        private const val LISTEN = "com.davnozdu.openvision.LISTEN"
        const val REPLY = "com.davnozdu.openvision.REPLY"
    }
}
