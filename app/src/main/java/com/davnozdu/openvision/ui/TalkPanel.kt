package com.davnozdu.openvision.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.PowerManager
import android.app.KeyguardManager
import android.provider.Settings.canDrawOverlays
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.davnozdu.openvision.Assistant
import com.davnozdu.openvision.AssistantService
import com.davnozdu.openvision.AssistantState
import com.davnozdu.openvision.Keyboard
import com.davnozdu.openvision.MainActivity
import com.davnozdu.openvision.Settings
import com.davnozdu.openvision.Stage
import com.davnozdu.openvision.text.PanelWords
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** The talk in a small window over whatever is on the screen: what she has heard, and what she answers. Plain views and no activity of
 * its own, so it is there at once and holds nothing up. Never over the lock screen: Android keeps such windows under it. */
class TalkPanel(private val context: Context, private val scope: CoroutineScope, private val settings: Settings) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val words = PanelWords()
    private var talking = false
    private var closed = false
    private var shown = false
    private var answered = false
    private var more = false
    private var leaving: Job? = null
    /** Called by the button of the keyboard: whoever types goes on with that, so touches beside the window do not put it away, and an answer stays long enough to be used. */
    var typing = false
    /** It stands at the top: at the bottom the keyboard would cover it, and above the keyboard it would cover the field. */
    private var high = false
    /** The answer stands in the field already. */
    private var used = false

    private lateinit var status: TextView
    private lateinit var question: TextView
    private lateinit var answer: TextView
    private lateinit var insert: TextView
    private lateinit var scroll: ScrollView
    private val view by lazy(LazyThreadSafetyMode.NONE) { build() }

    private val watch = scope.launch { combine(Assistant.state, MainActivity.visible) { s, own -> s to own }.collect { (s, own) -> follow(s, own) } }

    private fun follow(s: AssistantState, own: Boolean) {
        // What is recorded for hours needs no window.
        val now = !s.meeting && s.dictating == 0L && (s.stage == Stage.LISTENING || s.stage == Stage.THINKING || s.stage == Stage.SPEAKING || s.looking)
        if (now && !talking) { words.begin(s.lines); closed = false; used = false; leaving?.cancel(); leaving = null }
        val ended = talking && !now
        if (ended) typing = false
        talking = now
        val waited = more
        more = now && s.more
        if (own || closed) { hide(); seen = own; return }
        if (now) { if (!shown && !show()) return } else if (!shown) return
        val said = words.next(s.lines, s.live, s.stage == Stage.LISTENING, s.translating)
        if (!used || now) set(status, when {
            s.error.isNotEmpty() -> s.error
            !now -> "Рая"
            s.translating && s.stage == Stage.LISTENING -> "Перевожу"
            s.stage == Stage.LISTENING && s.more -> "Спрашивайте дальше или скажите «спасибо»"
            s.stage == Stage.LISTENING -> if (s.microphone.isEmpty()) "Открываю микрофон…" else "Слушаю"
            s.looking && s.stage == Stage.WAITING -> "Смотрю на снимок…"
            else -> s.stage.title
        })
        set(question, said.question)
        if (set(answer, said.answer)) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        scroll.visibility = answer.visibility
        answered = said.answer.isNotEmpty()
        insert.visibility = if (high && answered && !used && !s.translating && Keyboard.here(context)) View.VISIBLE else View.GONE
        // The answer has been heard to its end by now: the window has nothing more to say. Only a trouble is left to be read.
        if (ended && high && answered) leaving = scope.launch { delay(READ_MS); hide() }
        else if (ended) { if (s.error.isEmpty() && (waited || said.question.isEmpty() && !answered)) hide() else leaving = scope.launch { delay(if (s.error.isEmpty()) AFTER_MS else TROUBLE_MS); hide() } }
    }

    /** true: it is another text now. */
    private fun set(to: TextView, text: String): Boolean {
        if (to.text.toString() == text) return false
        to.text = text
        to.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        return true
    }

    private fun show(): Boolean {
        if (!settings.panel || !canDrawOverlays(context) || !context.getSystemService(PowerManager::class.java).isInteractive ||
            context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return false
        val screen = context.resources.displayMetrics
        val place = WindowManager.LayoutParams(minOf(screen.widthPixels - dp(24), dp(480)), WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // The keyboard and every touch beside it stay with the app underneath.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.CENTER_HORIZONTAL; title = "Рая" }
        high = typing || windows.maximumWindowMetrics.windowInsets.isVisible(WindowInsets.Type.ime())
        place.gravity = place.gravity or if (high) Gravity.TOP else Gravity.BOTTOM
        place.y = dp(if (high) 8 else 16)
        return try { windows.addView(view, place); shown = true; seen = true; true } catch (e: RuntimeException) { Log.w("TalkPanel", "not shown", e); closed = true; false }
    }

    private fun hide() {
        leaving?.cancel(); leaving = null
        seen = false
        if (!shown) return
        shown = false
        try { windows.removeViewImmediate(view) } catch (e: RuntimeException) { Log.w("TalkPanel", "gone already", e) }
    }

    /** The answer goes into the field that is open; nothing is sent. */
    private fun put() {
        val text = PanelWords.useful(answer.text.toString())
        used = true
        // She need not read on what stands there already.
        if (talking) AssistantService.tap(context)
        scope.launch {
            val there = Keyboard.write(context, text, instead = false)
            leaving?.cancel()
            insert.visibility = View.GONE
            status.text = if (there) "Вставила, проверьте и отправьте" else "Поле закрыто, ответ в буфере обмена"
            leaving = scope.launch { delay(TROUBLE_MS); hide() }
        }
    }

    /** Not wanted any more. She waits only for a next question: then she need not listen either. */
    private fun away() {
        val waits = more
        closed = true; hide()
        if (waits) AssistantService.tap(context)
    }

    fun close() { watch.cancel(); hide() }

    private fun dp(n: Int) = (n * context.resources.displayMetrics.density).toInt()

    private fun build(): View {
        fun text(size: Float, color: Int, lines: Int) = TextView(context).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, size); setTextColor(color); maxLines = lines }
        status = text(13f, 0xFF29D978.toInt(), 2)
        question = text(18f, Color.WHITE, 6).apply { visibility = View.GONE; ellipsize = android.text.TextUtils.TruncateAt.START }
        answer = text(16f, 0xFF9EFAA8.toInt(), Int.MAX_VALUE).apply { visibility = View.GONE }
        scroll = object : ScrollView(context) {
            override fun onMeasure(width: Int, height: Int) = super.onMeasure(width, View.MeasureSpec.makeMeasureSpec(dp(132), View.MeasureSpec.AT_MOST))
        }.apply { visibility = View.GONE; addView(answer, MATCH_PARENT, WRAP_CONTENT) }
        val cross = text(18f, 0xFF93A099.toInt(), 1).apply {
            text = "✕"; contentDescription = "Убрать окно"; gravity = Gravity.CENTER
            setOnClickListener { away() }
        }
        insert = text(15f, 0xFF04291A.toInt(), 1).apply {
            text = "Вставить"; contentDescription = "Вставить ответ в поле"; gravity = Gravity.CENTER; visibility = View.GONE
            setPadding(dp(14), 0, dp(14), 0)
            background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(0xFF29D978.toInt()) }
            setOnClickListener { put() }
        }
        val head = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(status, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(insert, LinearLayout.LayoutParams(WRAP_CONTENT, dp(36)).apply { leftMargin = dp(8) })
            addView(cross, LinearLayout.LayoutParams(dp(48), dp(44)))
        }
        val open = View.OnClickListener {
            try { context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: RuntimeException) { Log.w("TalkPanel", "not opened", e) }
        }
        answer.setOnClickListener(open)
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(2), dp(6), dp(16))
            background = GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(0xF2101612.toInt()); setStroke(dp(1), 0xFF1F2822.toInt()) }
            setOnClickListener(open)
            // The owner goes on with something else: the answer is still spoken, but not in the way. While she listens the window stays.
            setOnTouchListener { _, event -> (event.action == MotionEvent.ACTION_OUTSIDE).also { if (it && answered && !high) away() } }
            val wide = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { rightMargin = dp(12) }
            addView(head, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(question, wide)
            addView(scroll, LinearLayout.LayoutParams(wide).apply { topMargin = dp(8) })
        }
    }

    companion object {
        private const val AFTER_MS = 1_000L
        private const val TROUBLE_MS = 4_000L
        /** Beside the keyboard the answer is read and used, not only heard. */
        private const val READ_MS = 15_000L
        /** The owner sees the talk now, in the window or in the app itself. */
        @Volatile var seen = false
            private set
    }
}
