package com.davnozdu.openvision.tools

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.ContactsContract.CommonDataKinds.Phone as Numbers
import android.provider.ContactsContract.PhoneLookup
import android.provider.CallLog.Calls
import android.provider.Telephony.Sms
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.util.Log
import com.davnozdu.openvision.Settings
import com.davnozdu.openvision.text.Whom
import com.davnozdu.openvision.text.Whom.Entry
import com.davnozdu.openvision.text.Whom.asksToCall
import com.davnozdu.openvision.text.Whom.declines
import com.davnozdu.openvision.text.Whom.no
import com.davnozdu.openvision.text.Whom.same
import com.davnozdu.openvision.text.Whom.stem
import com.davnozdu.openvision.text.Whom.words
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Contacts, calls and messages, for an owner who allowed it. A call is placed only when the owner's own words lead to
 * one contact or the owner has said «да»: the app checks that, not the model, which may mishear or be talked into it by a message that it reads. */
class Phone(private val context: Context, private val settings: Settings) {
    private var question = ""
    /** Asked about in the last answer: one person for «да», several to choose from. */
    private var offered = listOf<Entry>()
        set(value) { field = value; offeredAt = SystemClock.elapsedRealtime() }
    private var offeredAt = 0L
    /** To be dialled as soon as the talk has freed the glasses' microphone. */
    private var dial: Entry? = null

    /** She has asked whom to call or whether to. */
    val asking get() = offered.isNotEmpty()

    val on get() = Access.PHONE.on(context, settings)

    /** Every question passes here before the model sees it. */
    fun heard(question: String) {
        // «Позвони маме. — По какому номеру? — По чешскому»: the two belong together.
        val clarifies = asksToCall(this.question) && !asksToCall(question) && words(question).let { all -> all.size <= 6 && all.none { it in no } }
        this.question = if (clarifies) this.question + " " + question else question
        offered = emptyList()
        dial = null
    }

    enum class Reply { CALL, NO, ELSE }

    /** The very next words after her question about a call are understood on the phone, without the AI. For [Reply.CALL] see [takeCall]. */
    fun replied(text: String): Reply {
        // A «да» long after the question is about something else.
        val asked = offered.takeIf { SystemClock.elapsedRealtime() - offeredAt < OFFER_MS }.orEmpty()
        offered = emptyList()
        dial = null
        if (asked.isEmpty()) return Reply.ELSE
        if (declines(text)) return Reply.NO
        dial = if (asked.size == 1) asked[0].takeIf { Whom.agrees(text, it) } else Whom.choose(text, asked)
        return if (dial != null) Reply.CALL else Reply.ELSE
    }

    /** The question about several people, which [replied] waits for. */
    fun choice(text: String, people: List<Entry>): String {
        question = text
        offered = people
        return "Кому позвонить: " + people.dropLast(1).joinToString(", ") { it.name } + " или " + people.last().name + "?"
    }

    /** The call agreed to in this turn, once. */
    fun takeCall(): Entry? = dial.also { dial = null }

    suspend fun run(name: String, args: JSONObject): String = withContext(Dispatchers.IO) {
        if (!on) return@withContext "Доступ к звонкам и SMS выключен. Его включают в настройках «Раи», раздел «Доступ к телефону»"
        when (name) {
            "find_contact" -> contacts(args.optString("name")).ifEmpty { listOf("Такого контакта нет") }.joinToString("\n")
            "call" -> call(args.optString("number"), args.optString("name"))
            "recent_calls" -> calls(args.optBoolean("missed"))
            else -> messages(args.optString("from"), args.optBoolean("unread"), args.optInt("count", 5).coerceIn(1, 10))
        }
    }

    private fun call(text: String, name: String): String {
        val number = number(text) ?: return "Это не номер телефона. Найди его через find_contact"
        // The name comes from the contacts, so that the owner hears who will really be called.
        val known = nameOf(number)
        val one = Entry(known ?: name.ifBlank { number }, number)
        if (meant(question).singleOrNull()?.let { Whom.sameNumber(it.number, number) } == true) { dial = one; return "Набираю" }
        offered = listOf(one)
        // Nobody knows the numbers of the contacts by heart; one that was dictated is read back, for it may be misheard.
        return "Ещё не набрано. Спроси одной короткой фразой, позвонить ли: ${one.name}" + (if (known != null) ". Номер не называй" else ", номер $number") + ". После согласия вызови call ещё раз с номером $number"
    }

    @SuppressLint("MissingPermission") // [on] has checked it
    suspend fun place(number: String) {
        val card = withContext(Dispatchers.IO) { card(number) }
        Log.i("Phone", if (card == null) "the phone chooses the SIM card" else "the SIM card of the last call to this number")
        val how = Bundle().apply { if (card != null) putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, card) }
        context.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", number, null), how)
    }

    /** With two SIM cards the phone may stop and ask which one. It is told the one that this number was last called with. A number never
     * called before is left to the main card of the settings, and a card that is no longer there the phone itself passes over. */
    private fun card(number: String): PhoneAccountHandle? = try {
        val order = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${Calls.DATE} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, 500)
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${Calls.TYPE} = ${Calls.OUTGOING_TYPE}")
        }
        context.contentResolver.query(Calls.CONTENT_URI, arrayOf(Calls.NUMBER, Calls.PHONE_ACCOUNT_COMPONENT_NAME, Calls.PHONE_ACCOUNT_ID), order, null)?.use {
            var found: PhoneAccountHandle? = null
            while (found == null && it.moveToNext()) {
                if (!Whom.sameNumber(it.getString(0).orEmpty(), number)) continue
                // Calls of messengers stand in the same list.
                val service = ComponentName.unflattenFromString(it.getString(1).orEmpty())?.takeIf { s -> s.packageName == "com.android.phone" } ?: continue
                found = it.getString(2)?.let { id -> PhoneAccountHandle(service, id) }
            }
            found
        }
    } catch (e: RuntimeException) { Log.w("Phone", "the SIM card not found out", e); null }

    private fun contacts(name: String): List<String> {
        // «Позвони Маме»: the ending of a name changes, its beginning hardly does.
        val found = find(name.trim()).ifEmpty { words(name).firstNotNullOfOrNull { w -> find(stem(w)).ifEmpty { null } }.orEmpty() }
        return found.take(10).map { "${it.name}: ${it.number} (${it.type})" }
    }

    private fun meant(question: String): List<Entry> {
        if (!asksToCall(question)) return emptyList()
        val near = Whom.said(question).flatMap { find(stem(it)) }.distinct()
        return Whom.pick(question, near, ::lastNumbers)
    }

    fun ordered(question: String) = asksToCall(question)

    /** One: this one is called. Several: the owner is asked. None: the phone cannot tell by itself. */
    suspend fun whom(question: String): List<Entry> = withContext(Dispatchers.IO) {
        val began = System.nanoTime()
        (if (on) meant(question) else emptyList()).also { Log.i("Phone", "people found for the call: ${it.size}, ${(System.nanoTime() - began) / 1_000_000} ms") }
    }

    private fun lastNumbers(): List<String> {
        val out = mutableListOf<String>()
        val order = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${Calls.DATE} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, 300)
        }
        context.contentResolver.query(Calls.CONTENT_URI, arrayOf(Calls.NUMBER), order, null)?.use { while (it.moveToNext() && out.size < 300) it.getString(0)?.let(out::add) }
        return out
    }

    suspend fun missedAloud(): String = withContext(Dispatchers.IO) {
        val out = mutableListOf<String>()
        val order = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${Calls.DATE} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, 5)
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${Calls.TYPE} = ${Calls.MISSED_TYPE}")
        }
        context.contentResolver.query(Calls.CONTENT_URI, arrayOf(Calls.NUMBER, Calls.CACHED_NAME, Calls.DATE), order, null)?.use {
            while (it.moveToNext() && out.size < 5)
                out += "${it.getString(1).orEmpty().ifEmpty { it.getString(0).orEmpty().ifEmpty { "номер скрыт" } }}, ${Device.whenAloud(it.getLong(2))}"
        }
        if (out.isEmpty()) "Пропущенных звонков нет." else "Последние пропущенные: ${out.joinToString("; ")}."
    }

    /** Read on the phone, so nothing of it goes to the AI. */
    suspend fun newMessagesAloud(): String = withContext(Dispatchers.IO) {
        val out = mutableListOf<String>()
        val order = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${Sms.DATE} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, 3)
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${Sms.READ} = 0")
        }
        context.contentResolver.query(Sms.Inbox.CONTENT_URI, arrayOf(Sms.ADDRESS, Sms.DATE, Sms.BODY), order, null)?.use {
            while (it.moveToNext() && out.size < 3) {
                val address = it.getString(0).orEmpty()
                val sender = if (address.any(Char::isLetter)) address else nameOf(address) ?: address
                out += "От $sender, ${Device.whenAloud(it.getLong(1))}: ${it.getString(2).orEmpty().take(400)}"
            }
        }
        out.joinToString("\n").ifEmpty { "Новых SMS нет." }
    }

    private fun find(text: String): List<Entry> {
        if (text.isEmpty()) return emptyList()
        val out = LinkedHashMap<Pair<String, String>, Entry>()
        context.contentResolver.query(Uri.withAppendedPath(Numbers.CONTENT_FILTER_URI, Uri.encode(text)),
            arrayOf(Numbers.DISPLAY_NAME, Numbers.NUMBER, Numbers.TYPE, Numbers.LABEL, Numbers.IS_SUPER_PRIMARY), null, null, null)?.use {
            while (it.moveToNext() && out.size < 300) {
                val number = number(it.getString(1).orEmpty()) ?: continue
                val name = it.getString(0).orEmpty()
                out.putIfAbsent(name to number, Entry(name, number, Numbers.getTypeLabel(context.resources, it.getInt(2), it.getString(3)).toString(), it.getInt(4) != 0))
            }
        }
        return out.values.toList()
    }

    private fun calls(missed: Boolean): String {
        val out = mutableListOf<String>()
        val order = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${Calls.DATE} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, 10)
            if (missed) putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${Calls.TYPE} = ${Calls.MISSED_TYPE}")
        }
        context.contentResolver.query(Calls.CONTENT_URI, arrayOf(Calls.NUMBER, Calls.CACHED_NAME, Calls.DATE, Calls.TYPE), order, null)?.use {
            while (it.moveToNext() && out.size < 10) {
                val kind = when (it.getInt(3)) { Calls.MISSED_TYPE -> "пропущенный"; Calls.OUTGOING_TYPE -> "исходящий"; Calls.REJECTED_TYPE -> "отклонённый"; else -> "входящий" }
                val number = it.getString(0).orEmpty().ifEmpty { "номер скрыт" }
                out += "${Device.time(it.getLong(2))}, $kind: ${it.getString(1).orEmpty().ifEmpty { "нет в контактах" }}, $number"
            }
        }
        return out.joinToString("\n").ifEmpty { "Таких звонков нет" }
    }

    private fun nameOf(number: String): String? = context.contentResolver.query(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
        arrayOf(PhoneLookup.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }

    private fun messages(from: String, unread: Boolean, count: Int): String {
        val names = HashMap<String, String>()
        val wanted = words(from)
        val out = mutableListOf<String>()
        val order = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${Sms.DATE} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, 300)
            if (unread) putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${Sms.READ} = 0")
        }
        context.contentResolver.query(Sms.Inbox.CONTENT_URI, arrayOf(Sms.ADDRESS, Sms.DATE, Sms.BODY), order, null)?.use {
            while (it.moveToNext() && out.size < count) {
                val address = it.getString(0).orEmpty()
                val sender = names.getOrPut(address) { if (address.any(Char::isLetter)) address else nameOf(address) ?: address }
                if (wanted.any { w -> words(sender).none { same(it, w) } && w !in address }) continue
                out += "${Device.time(it.getLong(1))}, $sender: ${withoutCodes(it.getString(2).orEmpty()).take(600)}"
            }
        }
        if (out.isEmpty()) return if (unread) "Непрочитанных SMS нет" else "Таких SMS нет"
        return Device.FOREIGN + out.joinToString("\n\n")
    }

    companion object {
        private const val OFFER_MS = 60_000L
        /** Digits only: codes with * and # do things to the phone and the bill. */
        internal fun number(text: String): String? = text.filterNot { it.isWhitespace() || it in "-().\u00a0" }.takeIf { Regex("\\+?\\d{3,15}").matches(it) }

        /** Codes from banks and sites open accounts: they do not leave the phone. */
        internal fun withoutCodes(text: String): String {
            if (!secret.containsMatchIn(text)) return text
            return Regex("(?<![\\p{L}\\p{N}])(?=[A-Z0-9-]*\\d)[A-Z0-9]{2,}(?:[- ]?\\d{2,})*(?![\\p{L}\\p{N}])").replace(text, "[скрыто]")
        }
        private val secret = Regex("код|парол|\\bcode\\b|passw|\\bOTP\\b|\\bPIN\\b|пин|kód|heslo|verif", RegexOption.IGNORE_CASE)

        val LIST = """[
{"type":"function","function":{"name":"find_contact","description":"Найти номер телефона в контактах.","parameters":{"type":"object","properties":{"name":{"type":"string","description":"Имя в именительном падеже"}},"required":["name"]}}},
{"type":"function","function":{"name":"call","description":"Позвонить по номеру из find_contact или продиктованному пользователем. Если понятно, о каком контакте речь, звонок начнётся сразу, иначе инструмент попросит согласие.","parameters":{"type":"object","properties":{"number":{"type":"string"},"name":{"type":"string"}},"required":["number"]}}},
{"type":"function","function":{"name":"read_sms","description":"Прочитать полученные SMS, новые первыми.","parameters":{"type":"object","properties":{"from":{"type":"string","description":"От кого: имя или номер. Пусто: от всех"},"unread":{"type":"boolean","description":"Только непрочитанные"},"count":{"type":"integer"}}}}},
{"type":"function","function":{"name":"recent_calls","description":"Последние звонки: кто звонил, кому звонили, пропущенные.","parameters":{"type":"object","properties":{"missed":{"type":"boolean","description":"Только пропущенные"}}}}}
]"""
    }
}
