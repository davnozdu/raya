package com.davnozdu.openvision

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.davnozdu.openvision.text.PageNode
import com.davnozdu.openvision.text.PageText
import com.davnozdu.openvision.tools.WebPage
import com.davnozdu.openvision.ui.AskButton
import java.lang.ref.WeakReference
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** No event history: Android tells her only that some window has come or gone, for her button to keep out of the way. Takes one snapshot of the text only when the
 * owner asks for it: of a page or anything else that scrolls the whole, not only what is seen of it. It is asked for by her button over the other apps, by the
 * tile of the quick settings, or aloud. */
class ScreenReader : AccessibilityService() {
    @Volatile private var busy = false
    private val settings by lazy { Settings(this) }
    private var button: AskButton? = null
    private val locked get() = getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun arrange() {
        if (settings.askButton) (button ?: AskButton(this, settings) { if (!locked) ask() }.also { button = it }).show()
        else { button?.hide(); button = null }
    }

    /** The text of the app in front, and where it is on the internet if it is a page. */
    class Page(val text: String, val link: String?)

    /** Not for the main thread: every piece is asked of the other app, and a long page has thousands. */
    private fun read(shade: Boolean): Page {
        var text = ""; var link: String? = null
        try {
            val root = front(shade)
            if (root != null && root.packageName != packageName) {
                val began = SystemClock.elapsedRealtime()
                val look = Look(began + PATIENCE_MS)
                text = look.at(root).take(MOST)
                link = address(root, look.links)
                Log.i(TAG, "${text.length} characters of ${look.count} pieces in ${SystemClock.elapsedRealtime() - began} ms, web ${look.web}, address ${link != null}")
            } else Log.i(TAG, "nothing to read, own window ${root != null}")
        } catch (e: RuntimeException) { Log.w(TAG, "not read to the end", e) }
        return Page(text, link)
    }

    /** [shade]: the quick settings are still open. */
    private fun ask(shade: Boolean = false) {
        if (busy) return
        busy = true
        thread(name = "page") {
            val page = read(shade)
            mainExecutor.execute {
                busy = false
                startActivity(Intent(this, AskRayaActivity::class.java).setAction(Intent.ACTION_SEND)
                    .setType("text/plain").putExtra(Intent.EXTRA_TEXT, page.text).putExtra(AskRayaActivity.LINK, page.link)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            }
        }
    }

    /** The app in front. The quick settings take a moment to go up from before it. */
    private fun front(shade: Boolean): AccessibilityNodeInfo? {
        val began = SystemClock.elapsedRealtime()
        var back = false
        while (true) {
            rootInActiveWindow?.takeIf { it.packageName != "com.android.systemui" }?.let { return it }
            val waited = SystemClock.elapsedRealtime() - began
            // Those of OnePlus stay open when they are told to close, but go like any window by «back».
            if (shade && !back && waited > 700) { back = true; performGlobalAction(GLOBAL_ACTION_BACK) }
            if (waited > SHADE_MS) return null
            SystemClock.sleep(60)
        }
    }

    private class Look(private val until: Long) {
        var count = 0; private set
        var web = false; private set
        /** Into the page itself, among others: they tell where it is. */
        val links = ArrayList<String>()
        private var size = 0

        fun at(root: AccessibilityNodeInfo): String {
            val shown = piece(root, 0, false) ?: return ""
            // The page alone, without the browser around it.
            return PageText.of(page(shown) ?: shown)
        }

        private fun page(node: PageNode): PageNode? = if (node.role == WEB) node else node.children.firstNotNullOfOrNull(::page)

        /** [whole]: it is inside something that scrolls, so what is not seen now is text all the same. */
        private fun piece(node: AccessibilityNodeInfo, depth: Int, whole: Boolean): PageNode? {
            if (++count > PIECES || depth > 90 || size > MOST || SystemClock.elapsedRealtime() > until || node.isPassword || node.isEditable ||
                (Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive)) return null
            val kind = node.className?.toString().orEmpty()
            val outer = !web && kind == "android.webkit.WebView"
            if (outer) web = true
            val all = whole || outer || kind.endsWith("ScrollView")
            val text = if (all || node.isVisibleToUser) node.text?.toString()?.trim().orEmpty().takeUnless { it.contains("dictator://clipboard/") }.orEmpty() else ""
            size += text.length
            if (web) node.extras.getCharSequence("AccessibilityNodeInfo.targetUrl")?.toString()?.let { if ('#' in it && links.size < 1_000) links += it }
            val children = (0 until node.childCount).mapNotNull { i -> node.getChild(i)?.let { piece(it, depth + 1, all) } }
            val role = if (outer) WEB else node.extras.getCharSequence("AccessibilityNodeInfo.chromeRole")?.toString().orEmpty()
            // The page as a whole carries its title, and what has pieces inside is told by them.
            return if (text.isNotEmpty() && children.isNotEmpty() && (outer || children.any { it.text.isNotEmpty() || it.children.isNotEmpty() })) PageNode(role, "", children)
                else PageNode(role, text, children)
        }
    }

    /** Where the page is on the internet. Edge shows only the site, and the rest is in the links of the page. */
    private fun address(root: AccessibilityNodeInfo, links: List<String>): String? {
        val shown = BARS.firstNotNullOfOrNull { id -> root.findAccessibilityNodeInfosByViewId("${root.packageName}:id/$id").firstOrNull()?.text?.toString() }.orEmpty()
        return WebPage.address(shown) ?: WebPage.own(links, shown)
    }

    companion object {
        /** The service as long as Android keeps it. */
        @Volatile private var serving: WeakReference<ScreenReader>? = null
        /** Android lets her see the text of other apps. */
        val on get() = serving?.get() != null

        /** The owner wants her button, or does not want it any more. */
        fun arrange() { serving?.get()?.arrange() }

        /** Without the button. [shade]: from the quick settings. Returns what keeps her from it, in words for the owner; empty: she is at it. */
        fun call(shade: Boolean = false): String {
            val service = serving?.get() ?: return "Android ещё не разрешил мне видеть экран. Откройте мои настройки, там есть «Вопрос об экране»."
            if (service.locked) return "Сначала разблокируйте телефон."
            if (shade) service.performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            service.ask(shade)
            return ""
        }

        /** What is on the screen now, for a question that is answered without leaving it; null: she must not see it, or there is no text. */
        suspend fun page(): Page? = withContext(Dispatchers.IO) { serving?.get()?.takeUnless { it.locked }?.read(false)?.takeIf { it.text.isNotBlank() } }

        private const val TAG = "ScreenReader"
        private const val WEB = "web"
        private const val MOST = 120_000
        private const val PIECES = 15_000
        private const val PATIENCE_MS = 3_000L
        private const val SHADE_MS = 2_000L
        /** Chrome, Edge and their kin; Firefox; the browser of Samsung. */
        private val BARS = listOf("url_bar", "mozac_browser_toolbar_url_view", "location_bar_edit_text")
    }

    override fun onServiceConnected() {
        serving = WeakReference(this)
        arrange()
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        button?.lay()
    }
    override fun onDestroy() {
        if (serving?.get() === this) serving = null
        button?.hide()
        super.onDestroy()
    }
    override fun onInterrupt() {}
    override fun onAccessibilityEvent(event: AccessibilityEvent?) { if (event?.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) button?.look() }
}
