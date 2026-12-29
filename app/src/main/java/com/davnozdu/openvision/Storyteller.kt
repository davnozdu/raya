package com.davnozdu.openvision

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.davnozdu.openvision.llm.LlmClient
import com.davnozdu.openvision.speech.Skaz
import com.davnozdu.openvision.speech.Speaker
import com.davnozdu.openvision.text.BookTalk
import com.davnozdu.openvision.text.Frost
import com.davnozdu.openvision.text.SentenceSplitter
import com.davnozdu.openvision.text.SpeechText
import com.davnozdu.openvision.text.Story
import com.davnozdu.openvision.text.Story.Wish
import com.davnozdu.openvision.tools.Player
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException
import org.json.JSONObject

/** The magic book: offers tales of the catalogue, reads them with a voice of Skaz, listens when it is touched, and knows tomorrow where it stopped. */
class Storyteller(context: Context, scope: CoroutineScope, settings: Settings) : PhoneTalk(context, scope, settings) {
    val tales = Tales(File(context.filesDir, "tales"))
    val skaz = Skaz(context)
    private val reader = Reader(context)
    /** The tale that KOReader is reading now, handed over in this talk. */
    var away: Tales.Tale? = null
        private set
    /** What KOReader has read last: the text of its books is not known here. */
    private var last = ""
    /** A grown-up talks about a book of KOReader: neither a child nor a magic book here. */
    private var about: Reader.Back? = null

    val grown get() = about != null
    private val history = mutableListOf<JSONObject>()
    private var reading: Tales.Tale? = null
    /** It has said already in this talk that it is a book. */
    private var told = false
    /** The last answer was a question. */
    private var asks = false
    /** The letter that sounds now. */
    @Volatile private var place = -1
    /** The voice of Skaz has answered in this talk. Once it fails, the built-in one stays: two voices in turn would frighten. */
    @Volatile private var lent = false
    private val lender get() = Story.Lender.entries.firstOrNull { it.name == settings.storyLender } ?: Story.Lender.NOBODY

    override val quiet get() = if (about != null) "Не получилось ответить: нет связи с ИИ." else "Сейчас я тебя плохо понимаю. Позови, пожалуйста, взрослого."

    override suspend fun dress(speaker: Speaker) {
        // Ксения, when there is no other.
        if (about != null) { speaker.voice = settings.voice; speaker.speed = 1f; speaker.other = null; return }
        speaker.voice = 2
        speaker.speed = .95f
        val voice = settings.storyVoice
        if (!lent) { speaker.other = null; return }
        speaker.other = { text -> if (!lent) null else skaz.say(text, voice).also { if (it == null && skaz.refused) { lent = false; view.update { v -> v.copy(trouble = "«Сказ» не ответил, дальше читает голос «Раи».") } } } }
    }

    override fun broken() {
        reading?.let { if (place >= 0) tales.mark(it.id, place) }
        place = -1
        skaz.stop()
    }
    override fun close() { super.close(); skaz.close() }

    fun begin() = lead {
        reading = null
        away = null
        about = null
        last = ""
        history.clear()
        told = false
        // The first phrase of a voice takes seconds; it also shows whether the voice is there at all.
        lent = settings.storyVoice.isNotEmpty() && skaz.say("Здравствуй!", settings.storyVoice, WARM_MS) != null
        dress(speaker!!)
        if (!lent && settings.storyVoice.isNotEmpty()) view.update { it.copy(trouble = "«Сказ» не ответил, читает голос «Раи».") }
        say(Story.hello(child, lender, lent))
        val letter = settings.storyLetter.trim()
        if (letter.isNotEmpty() && settings.storyLetterRead != letter.hashCode()) { say(Story.letter(if (lent) lender else Story.Lender.NOBODY, letter)); settings.storyLetterRead = letter.hashCode() }
        val open = tales.open()
        say(Story.DAY)
        history += LlmClient.message("assistant", Story.DAY)
        choose(open, chat = true)
    }

    /** The screen was touched: the book falls silent and listens. */
    fun touched() = lead {
        about?.let { discuss(it, Step.LISTENING); return@lead }
        val tale = reading?.let { r -> tales.all().firstOrNull { it.id == r.id } }
        // KOReader reads on behind the screen.
        if (away != null) { Player.pause(context); away = null }
        if (tale == null) { choose(tales.open()); return@lead }
        talk(tale, called = false)
    }

    /** KOReader gives the talk back: the child has called, or the book is over. */
    fun back(from: Reader.Back) {
        val grown = from.id.isEmpty()
        if (grown && (about == null || about?.title != from.title)) history.clear()
        about = from.takeIf { grown }
        if (grown) lead { away = null; reading = null; discuss(from, Step.SPEAKING) } else tale(from)
    }

    /** [from] how it begins: with a word of hers, or she listens at once. */
    private suspend fun discuss(book: Reader.Back, from: Step) {
        view.update { it.copy(title = book.title) }
        if (book.missing) {
            val name = Reader.asked
            if (settings.catalogs.isEmpty() || name.isEmpty()) {
                say(BookTalk.MISSING)
                val again = listen(9_000)
                val order = if (again == null) null else reader.request(again, bookVoice)
                if (order == null) { say(BookTalk.GIVEN_UP); step(Step.WAITING) } else view.update { it.copy(step = Step.THINKING, order = order) }
            } else fetch(name)
            return
        }
        if (from == Step.SPEAKING) say(BookTalk.HELLO)
        var silent = 0
        var offered = false
        while (true) {
            val heard = listen()
            if (heard == null) {
                if (++silent > 1) { step(Step.WAITING); return }
                say(BookTalk.MORE); offered = true
                continue
            }
            silent = 0
            when (if (offered) Story.wish(heard) else Story.order(heard)) {
                Wish.ON, Wish.YES -> {
                    say(BookTalk.ON)
                    val order = reader.request("")
                    if (order == null) step(Step.WAITING) else view.update { it.copy(step = Step.TALE, said = "", order = order) }
                    return
                }
                Wish.ENOUGH, Wish.NO -> { say(BookTalk.LATER); view.value = View(); return }
                else -> Unit
            }
            offered = false
            step(Step.THINKING)
            history += LlmClient.message("user", heard)
            while (history.size > MEMORY) history.removeAt(0)
            val reply = aloud(BookTalk.prompt(book.title, book.percent, book.heard, settings.about), null)
            if (reply.content.isBlank()) { history.removeAt(history.lastIndex); say("Не расслышала. Повторите, пожалуйста.") } else history += LlmClient.message("assistant", reply.content)
        }
    }

    private val bookVoice get() = if (settings.storyVoiceAll) settings.storyVoice else ""

    /** Looks for the book in the catalogues of the owner; nothing is downloaded without a yes. */
    private suspend fun fetch(name: String) {
        say(BookTalk.SEARCHING)
        var asked = name
        repeat(2) { round ->
            step(Step.THINKING)
            val (found, trouble) = seek(asked)
            if (found.isEmpty() && trouble.isNotEmpty()) { view.update { it.copy(trouble = trouble) }; say("$trouble."); step(Step.WAITING); return }
            for ((i, book) in found.take(3).withIndex()) {
                say(BookTalk.offer(book.title, book.author, i == 0))
                var heard = listen(9_000)
                if (heard != null && BookTalk.takes(heard) == null && Story.wish(heard) != Wish.ENOUGH) { say("Скачать эту книгу?"); heard = listen(9_000) }
                if (heard == null || Story.wish(heard) == Wish.ENOUGH) { say("Хорошо, не скачиваю."); view.value = View(); return }
                if (BookTalk.takes(heard) != true) continue
                say(BookTalk.LOADING)
                step(Step.THINKING)
                val order = try { reader.downloaded(book, bookVoice) } catch (e: IOException) { Log.w(TAG, "the book does not come", e); say((e.message ?: "Книга не скачалась") + "."); continue }
                view.update { it.copy(step = Step.TALE, said = "", order = order) }
                return
            }
            if (round == 0) { say(BookTalk.NOWHERE); asked = listen(9_000) ?: run { step(Step.WAITING); return } }
        }
        say(BookTalk.GIVEN_UP)
        step(Step.WAITING)
    }

    /** What was found, and what went wrong when nothing was. All catalogues are asked at once. */
    private suspend fun seek(asked: String): Pair<List<Opds.Book>, String> = withContext(Dispatchers.IO) {
        suspend fun everywhere(query: String, wanted: String) = coroutineScope {
            settings.catalogs.map { c -> async { try { Opds.find(c, query, wanted) to "" } catch (e: IOException) { Log.w(TAG, "a catalogue does not answer", e); emptyList<Opds.Book>() to (e.message ?: "Каталог не отвечает") } } }.awaitAll()
                .let { all -> Opds.rank(wanted, all.flatMap { it.first }) to (all.map { it.second }.firstOrNull { it.isNotEmpty() && all.none { a -> a.second.isEmpty() } } ?: "") }
        }
        val plain = everywhere(asked, asked)
        if (plain.first.isNotEmpty()) return@withContext plain
        val said = try { withTimeoutOrNull(12_000) { settings.client(false).reply(listOf(LlmClient.message("system", BookTalk.TITLE), LlmClient.message("user", asked)), null) {} }?.content.orEmpty() } catch (e: IOException) { "" } catch (e: org.json.JSONException) { "" } catch (e: IllegalStateException) { "" }
        val title = said.lineSequence().firstOrNull { it.isNotBlank() }?.substringBefore('|')?.trim(' ', '«', '»', '"', '.')?.take(120).orEmpty()
        if (title.isEmpty()) plain else everywhere(title, title)
    }

    private fun tale(from: Reader.Back) = lead {
        away = null
        last = from.heard
        val tale = tales.all().firstOrNull { it.id == from.id }
        if (!lent && settings.storyVoice.isNotEmpty()) { lent = skaz.say("Здравствуй!", settings.storyVoice, WARM_MS) != null; dress(speaker!!) }
        reading = tale
        if (tale == null) { choose(tales.open()); return@lead }
        if (from.ended) { over(tale); return@lead }
        val now = tale.copy(at = Story.letter(from.percent, tale.length))
        tales.mark(tale.id, now.at)
        view.update { it.copy(title = tale.title) }
        say(Story.CALLED)
        talk(now, called = true)
    }

    /** The book did not open there. */
    fun unopened() = lead { val tale = away; away = null; if (tale != null) here(tale) }
    fun leave() { away = null; about = null; stop() }
    fun handed() { view.update { it.copy(order = null) } }

    /** [called]: the reading goes on in another program, so it is asked about and does not simply go on. */
    private suspend fun talk(tale: Tales.Tale, called: Boolean) {
        view.update { it.copy(title = tale.title) }
        var heard = listen(7_000)
        var wish = heard?.let(Story::wish)
        var next: Next = Next.Same
        // The book has asked something itself: it waits for the answer before it reads on, and «завтра» in it ends nothing.
        while (heard != null && wish == null) {
            next = answer(heard, tale)
            if (called && next == Next.Same && !asks) {
                say(Story.ON_NOW)
                heard = listen(9_000)
                wish = heard?.let(Story::wish)
                if (wish == Wish.NO) wish = Wish.ENOUGH
                continue
            }
            heard = if (next == Next.Same && asks) listen(9_000) else null
            wish = heard?.let(Story::order)
        }
        when (wish) {
            Wish.ENOUGH -> goodnight()
            Wish.OTHER, Wish.NO -> other()
            Wish.ON, Wish.YES -> read(tale)
            null -> follow(next) { read(tale) }
        }
    }

    /** For a grown-up who tries the voice. */
    fun sample() = lead {
        lent = settings.storyVoice.isNotEmpty() && skaz.say("Проба.", settings.storyVoice, WARM_MS) != null
        dress(speaker!!)
        if (!lent) { view.update { it.copy(step = Step.IDLE, trouble = "«Сказ» этим голосом не ответил.") }; return@lead }
        say("В некотором царстве, в некотором государстве жила-была девочка, и были у неё серебряные коньки.")
        step(Step.IDLE)
    }

    /** A tale is written beforehand and lies in the catalogue. */
    suspend fun make(about: String): Tales.Tale {
        val text = settings.client(false).reply(listOf(LlmClient.message("user", Frost.tale(child, about))), null) {}.content.trim()
        if (text.length < 200) throw IOException("ИИ не прислал сказку")
        return tales.add(text.lineSequence().first().trim('#', '*', ' ', '«', '»', '.'), text.substringAfter('\n'))
    }

    private sealed interface Next { data object Same : Next; data object Over : Next; data object Wait : Next; class Read(val tale: Tales.Tale) : Next }

    private suspend fun follow(next: Next, same: suspend () -> Unit) = when (next) { Next.Same -> same(); Next.Over -> goodnight(); Next.Wait -> step(Step.WAITING); is Next.Read -> read(next.tale) }

    private suspend fun other() {
        val now = reading?.id
        reading = null
        say(Story.offer(tales.all().filter { it.id != now }.sortedBy { it.read }.map { it.title }))
        choose(null)
    }

    /** [offered]: what «да» means; [chat]: one talks freely, and a tale begins only when it is asked for. */
    private suspend fun choose(offered: Tales.Tale?, chat: Boolean = false) {
        var one = offered
        var free = chat
        var silent = 0
        while (true) {
            val heard = listen()
            if (heard == null) {
                if (++silent > 1) { step(Step.WAITING); return }
                val open = one
                // The talk has run dry: time for a tale.
                say(if (!free) Story.AGAIN else if (open != null) recall(open) + " " + Story.GO_ON else Story.offer(tales.all().sortedBy { it.read }.map { it.title }))
                free = false
                continue
            }
            silent = 0
            val all = tales.all()
            val wish = if (free) Story.order(heard) else Story.wish(heard)
            val named = if (Story.question(heard) || free && !Story.reads(heard)) null else Story.pick(heard, all.map { it.title })
            if (named != null && wish != Wish.ENOUGH) return read(all[named])
            when (wish) {
                Wish.ENOUGH -> return goodnight()
                Wish.OTHER, Wish.NO -> { val not = one?.id; one = null; free = false; say(Story.offer(all.filter { it.id != not }.sortedBy { it.read }.map { it.title })) }
                Wish.ON, Wish.YES -> { val tale = one ?: all.singleOrNull(); if (tale != null) return read(tale); free = false; say(Story.offer(all.map { it.title })) }
                null -> when (val next = answer(heard, null)) { Next.Same -> free = true; Next.Over -> return goodnight(); Next.Wait -> return step(Step.WAITING); is Next.Read -> return read(next.tale) }
            }
        }
    }

    private suspend fun read(tale: Tales.Tale) {
        if ((settings.storyReader || tale.closed) && hand(tale)) return
        here(tale)
    }

    private suspend fun hand(tale: Tales.Tale): Boolean {
        if (!reader.installed) return false
        step(Step.THINKING)
        val order = reader.order(tale, tales, if (lent) settings.storyVoice else "") ?: return false
        reading = tale
        say(Story.HAND)
        // It is begun, even if nobody comes back to tell how far it went.
        tales.mark(tale.id, if (tale.done) 1 else tale.at.coerceAtLeast(1))
        away = tale
        view.update { it.copy(step = Step.TALE, title = tale.title, said = "", order = order) }
        return true
    }

    /** The book reads it itself. */
    private suspend fun here(tale: Tales.Tale) {
        if (tale.closed) { reading = null; say(Story.SHUT); step(Step.WAITING); return }
        last = ""
        reading = tale
        val text = tales.text(tale.id)
        var from = if (tale.at >= text.length) 0 else tale.at
        view.update { it.copy(step = Step.TALE, title = tale.title, said = "") }
        if (from == 0) speaker?.say(SpeechText.prepare(tale.title + "."))
        val began = SystemClock.elapsedRealtime()
        while (from < text.length) {
            val start = from
            from = Story.piece(text, start)
            speaker?.say(SpeechText.prepare(text.substring(start, from))) { place = start }
            // One sounds, one is ready, one is being made.
            speaker?.awaitRoom(2)
            if (SystemClock.elapsedRealtime() - began > ASK_MS && from < text.length) {
                // The child may have fallen asleep: then nobody answers, and the place is kept.
                speaker?.awaitSilence()
                tales.mark(tale.id, from)
                place = -1
                say(Story.STILL)
                val heard = listen() ?: return step(Step.WAITING)
                val now = tale.copy(at = from)
                return when (Story.wish(heard)) {
                    Wish.ON, Wish.YES -> read(now)
                    Wish.ENOUGH, Wish.NO -> goodnight()
                    Wish.OTHER -> other()
                    null -> follow(answer(heard, now)) { read(now) }
                }
            }
        }
        speaker?.awaitSilence()
        place = -1
        over(tale)
    }

    private suspend fun over(tale: Tales.Tale) {
        reading = null
        last = ""
        tales.mark(tale.id, tale.length)
        view.update { it.copy(title = "") }
        say(Story.END)
        choose(null)
    }

    private suspend fun goodnight() {
        say(Story.good(child, reading != null || tales.open() != null))
        reading = null
        view.value = View()
        if (settings.storyKeeps) remember()
    }

    private suspend fun remember() {
        val talk = history.joinToString("\n") { (if (it.optString("role") == "user") "Ребёнок: " else "Книга: ") + it.optString("content") }
        if (history.count { it.optString("role") == "user" } < 2) return
        try {
            settings.storyMemory = settings.client(false).reply(listOf(LlmClient.message("user", Story.remember(settings.storyMemory, talk))), null) {}.content.trim().take(1_500)
        } catch (e: IOException) { Log.i(TAG, "nothing remembered", e) } catch (e: JSONException) { Log.i(TAG, "nothing remembered", e) }
        history.clear()
    }

    private suspend fun recall(tale: Tales.Tale): String {
        val before = tales.text(tale.id).take(tale.at).takeLast(BEFORE)
        // Without the text there is nothing to recall, and nothing is made up.
        if (before.length < 200) return Story.left(tale.title)
        val what = try { withTimeoutOrNull(RECALL_MS) { settings.client(false).reply(listOf(LlmClient.message("user", Story.recap(tale.title, before))), null) {}.content.trim() } }
            catch (e: IOException) { Log.i(TAG, "no recap", e); null } catch (e: JSONException) { null }
        return (Story.left(tale.title) + " " + what.orEmpty()).trim()
    }

    private suspend fun answer(heard: String, tale: Tales.Tale?): Next {
        // After such a question the tale does not simply go on.
        asks = false
        val heavy = Frost.heavy(heard)
        // That it is a book, it says plainly once; after that the talk goes on in its own words.
        if (heavy || !told) Story.fixed(heard, lender)?.let {
            say(it)
            if (heavy) return Next.Wait
            told = true; asks = true
            history += LlmClient.message("user", heard); history += LlmClient.message("assistant", it)
            return Next.Same
        }
        step(Step.THINKING)
        val all = tales.all()
        history += LlmClient.message("user", heard)
        while (history.size > MEMORY) history.removeAt(0)
        val before = if (tale == null) "" else last.takeLast(BEFORE).ifEmpty { tales.text(tale.id).take(tale.at).takeLast(BEFORE) }
        val order = Story.prompt(child, lender, settings.storyOrders, all.take(40).map { t -> "«${t.title}»" + if (t.begun) " (прочитано ${t.percent}%)" else if (t.done) " (прочитана)" else "" }, tale?.title.orEmpty(), before, if (settings.storyKeeps) settings.storyMemory else "")
        val reply = aloud(order, Story.TOOLS)
        val call = reply.toolCalls().firstOrNull()
        if (call == null) {
            if (reply.content.isBlank()) { history.removeAt(history.lastIndex); say(Story.AGAIN) } else { history += LlmClient.message("assistant", reply.content); asks = reply.content.trimEnd().endsWith("?") }
            return Next.Same
        }
        history += LlmClient.message("assistant", reply.content.ifBlank { "Хорошо." })
        return when (call.name) {
            Story.ENOUGH -> { speaker?.awaitSilence(); Next.Over }
            Story.READ -> {
                speaker?.awaitSilence()
                val title = call.arguments.optString("title")
                (all.firstOrNull { it.title.equals(title.trim('«', '»', ' '), ignoreCase = true) } ?: Story.pick(title, all.map { it.title })?.let { all[it] })?.let { Next.Read(it) } ?: run { say(Story.offer(all.map { it.title })); Next.Same }
            }
            // It is written while the book speaks.
            Story.MAKE -> Next.Read(coroutineScope {
                val made = async { make(call.arguments.optString("about")) }
                say("Хорошо, такая сказка у меня сейчас появится. Ложись поудобнее.")
                step(Step.THINKING)
                made.await()
            })
            else -> Next.Same
        }
    }

    /** The answer sounds while it is being written. */
    private suspend fun aloud(orders: String, tools: org.json.JSONArray?): com.davnozdu.openvision.llm.StreamedReply {
        val splitter = SentenceSplitter()
        val said = StringBuilder()
        fun speak(parts: List<String>) = parts.forEach { part ->
            said.append(part).append(' ')
            view.update { it.copy(step = Step.SPEAKING, said = said.toString().trim()) }
            speaker?.say(SpeechText.prepare(part))
        }
        val reply = settings.client(false).reply(listOf(LlmClient.message("system", orders)) + history, tools) { speak(splitter.feed(it)) }
        speak(splitter.finish())
        if (reply.toolCalls().isEmpty()) speaker?.awaitSilence()
        return reply
    }

    private companion object {
        const val TAG = "Storyteller"
        const val WARM_MS = 40_000L
        const val RECALL_MS = 8_000L
        const val ASK_MS = 15 * 60_000L
        const val BEFORE = 3_000
        const val MEMORY = 40
    }
}
