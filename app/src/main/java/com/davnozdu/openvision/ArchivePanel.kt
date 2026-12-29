package com.davnozdu.openvision

import android.content.Intent
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.telephony.PhoneNumberUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun ContactField(value: String, change: (String) -> Unit) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data ?: return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.query(uri, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null)?.use {
                if (it.moveToFirst()) change(it.getString(0).orEmpty() + " " + PhoneNumberUtils.normalizeNumber(it.getString(1).orEmpty()))
            }
        }
    }
    OutlinedTextField(value, { change(it.take(160)) }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text("Контакт, номер или @имя") },
        trailingIcon = { TextButton(onClick = {
            runCatching { picker.launch(Intent(Intent.ACTION_PICK, Phone.CONTENT_URI)) }
        }) { Text("Выбрать") } })
}

@Composable
internal fun ArchivePanel(settings: Settings, close: () -> Unit, use: (String) -> Unit) {
    val context = LocalContext.current
    val archive = remember { QueryArchive.get(context) }
    var query by remember { mutableStateOf("") }
    var before by remember { mutableLongStateOf(Long.MAX_VALUE) }
    var rows by remember { mutableStateOf(emptyList<QueryArchive.Entry>()) }
    var chosen by remember { mutableStateOf(emptyMap<Long,String>()) }
    var refresh by remember { mutableIntStateOf(0) }
    var months by remember { mutableIntStateOf(settings.archiveMonths) }
    var confirm by remember { mutableStateOf<Int?>(null) }
    var edit by remember { mutableStateOf<QueryArchive.Entry?>(null) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var linked by remember { mutableStateOf(archive.cloud.linked) }
    var status by remember { mutableStateOf("") }
    var offer by remember { mutableStateOf(false) }
    var syncing by remember { mutableStateOf(false) }
    fun sync() {
        syncing = true
        status = "Синхронизация…"
        scope.launch {
            status = runCatching { archive.cloud.sync(); refresh++; "Архив синхронизирован" }
                .getOrElse { "Сервер недоступен. Записи остались на устройстве." }
            syncing = false
        }
    }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            syncing = true
            runCatching {
                val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)!!.bufferedReader().use { input ->
                        val buffer = CharArray(2048)
                        val n = input.read(buffer)
                        require(n in 1 until buffer.size)
                        String(buffer, 0, n)
                    }
                }
                archive.cloud.connect(text)
                linked = true
                sync()
            }.onFailure { syncing = false; status = "Проверьте файл подключения и доступ к серверу." }
        }
    }
    LaunchedEffect(Unit) { if (linked) sync() }
    val date = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()) }
    LaunchedEffect(query, before, refresh) {
        delay(160)
        error = false
        rows = runCatching { archive.search(query, before) }.getOrElse { error = true; emptyList() }
    }
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.systemBarsPadding().imePadding().padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Архив Раи", style = MaterialTheme.typography.headlineSmall)
                    TextButton(onClick = close) { Text("Закрыть") }
                }
                Row {
                    TextButton(enabled = !syncing, onClick = { if (linked) sync() else offer = true }) {
                        Text(if (linked) "Синхронизировать" else "Подключить Cloudflare")
                    }
                    if (linked) TextButton(enabled = !syncing, onClick = {
                        scope.launch { archive.cloud.disconnect(); linked = false; status = "Отключено. Копия на сервере сохранена." }
                    }) { Text("Отключить") }
                }
                if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
                Text("Хранить на телефоне")
                Row {
                    listOf(0 to "Всегда", 3 to "3 мес.", 6 to "6 мес.", 12 to "Год").forEach { (n, title) ->
                        TextButton(onClick = { confirm = n }, enabled = months != n) { Text(if (n == months) "✓ $title" else title) }
                    }
                }
                OutlinedTextField(query, { query = it; before = Long.MAX_VALUE }, Modifier.fillMaxWidth(),
                    label = { Text("Имя, номер, слово или дата") }, singleLine = true)
                Row {
                    TextButton(onClick = { confirm = -1 }) { Text("Удалить историю") }
                    if (before != Long.MAX_VALUE) TextButton(onClick = { before = Long.MAX_VALUE }) { Text("К новым") }
                }
                if (error) Text("Не удалось прочитать архив")
                else if (rows.isEmpty()) Text("Записей нет")
                LazyColumn(Modifier.weight(1f)) {
                    items(rows, key = { it.id }) { row ->
                        Row {
                            Checkbox(row.id in chosen, {
                                chosen = if (it) chosen + (row.id to row.body) else chosen - row.id
                            })
                            Column(Modifier.weight(1f)) {
                                Text(date.format(Date(row.at)), style = MaterialTheme.typography.labelMedium)
                                Text(row.body.take(240), maxLines = 4)
                                TextButton(onClick = { edit = row }) { Text(row.contact.ifBlank { "Указать контакт" }) }
                            }
                        }
                        HorizontalDivider()
                    }
                    if (rows.size == 30) item { TextButton(onClick = { before = rows.last().at }) { Text("Более ранние") } }
                }
                if (chosen.isNotEmpty()) Button(onClick = { use(chosen.values.joinToString("\n\n")); close() }) {
                    Text("Открыть выбранные записи (${chosen.size})")
                }
            }
        }
        if (offer) AlertDialog(onDismissRequest = { offer = false }, title = { Text("Личный архив Cloudflare") },
            text = { Text("Выберите свой файл подключения. Весь текст архива и контакты будут зашифрованы и синхронизированы. Изменение срока и удаление действуют на всех подключённых устройствах. Храните файл как пароль.") },
            confirmButton = { TextButton(onClick = { offer = false; file.launch("*/*") }) { Text("Выбрать файл") } },
            dismissButton = { TextButton(onClick = { offer = false }) { Text("Отмена") } })
        edit?.let { row ->
            var label by remember(row.id) { mutableStateOf(row.contact) }
            AlertDialog(onDismissRequest = { edit = null }, title = { Text("Контакт для поиска") },
                text = { ContactField(label) { label = it } },
                confirmButton = { TextButton(onClick = { scope.launch { archive.tag(row.id, label); refresh++; edit = null } }) { Text("Сохранить") } },
                dismissButton = { TextButton(onClick = { edit = null }) { Text("Отмена") } })
        }
        confirm?.let { n ->
            AlertDialog(onDismissRequest = { confirm = null },
                title = { Text(if (n < 0) "Удалить весь архив запросов?" else "Изменить срок хранения?") },
                text = { Text("Записи за пределами срока будут удалены безвозвратно. Исходные разговоры в истории голосового помощника хранятся отдельно.") },
                confirmButton = { TextButton(onClick = {
                    scope.launch {
                        if (n < 0) archive.delete() else { settings.archiveMonths = n; months = n; archive.cloud.schedule() }
                        chosen = emptyMap(); refresh++; confirm = null
                    }
                }) { Text("Подтвердить") } },
                dismissButton = { TextButton(onClick = { confirm = null }) { Text("Отмена") } })
        }
    }
}
