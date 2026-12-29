package com.davnozdu.openvision

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.davnozdu.openvision.text.PageNode
import com.davnozdu.openvision.text.PageText
import com.davnozdu.openvision.tools.WebPage
import kotlin.concurrent.thread

/** No event history. Takes one snapshot of the text only when the owner presses the accessibility button: of a page or anything else that scrolls the whole,
 * not only what is seen of it. */
class ScreenReader : AccessibilityService() {
    @Volatile private var busy = false
    private val button = object : AccessibilityButtonController.AccessibilityButtonCallback() {
        override fun onClicked(controller: AccessibilityButtonController) {
            if (busy || getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
            busy = true
            val root = rootInActiveWindow
            // Every piece is asked of the other app, and a long page has thousands.
            thread(name = "page") {
                var text = ""; var link: String? = null
                try {
                    if (root != null && root.packageName != packageName && root.packageName != "com.android.systemui") {
                        val began = SystemClock.elapsedRealtime()
                        val look = Look(began + PATIENCE_MS)
                        text = look.at(root).take(MOST)
                        link = address(root)
                        Log.i(TAG, "${text.length} characters of ${look.count} pieces in ${SystemClock.elapsedRealtime() - began} ms, web ${look.web}, address ${link != null}")
                    }
                } catch (e: RuntimeException) { Log.w(TAG, "not read to the end", e) }
                mainExecutor.execute {
                    busy = false
                    startActivity(Intent(this@ScreenReader, AskRayaActivity::class.java).setAction(Intent.ACTION_SEND)
                        .setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(AskRayaActivity.LINK, link)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                }
            }
        }
    }

    private class Look(private val until: Long) {
        var count = 0; private set
        var web = false; private set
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
            val children = (0 until node.childCount).mapNotNull { i -> node.getChild(i)?.let { piece(it, depth + 1, all) } }
            val role = if (outer) WEB else node.extras.getCharSequence("AccessibilityNodeInfo.chromeRole")?.toString().orEmpty()
            // The page as a whole carries its title, and what has pieces inside is told by them.
            return if (text.isNotEmpty() && children.isNotEmpty() && (outer || children.any { it.text.isNotEmpty() || it.children.isNotEmpty() })) PageNode(role, "", children)
                else PageNode(role, text, children)
        }
    }

    /** Where the page is on the internet, if the browser shows it. */
    private fun address(root: AccessibilityNodeInfo): String? = BARS.firstNotNullOfOrNull { id ->
        root.findAccessibilityNodeInfosByViewId("${root.packageName}:id/$id").firstOrNull()?.text?.let { WebPage.address(it.toString()) }
    }

    private companion object {
        const val TAG = "ScreenReader"
        const val WEB = "web"
        const val MOST = 120_000
        const val PIECES = 15_000
        const val PATIENCE_MS = 3_000L
        /** Chrome, Edge and their kin; Firefox; the browser of Samsung. */
        val BARS = listOf("url_bar", "mozac_browser_toolbar_url_view", "location_bar_edit_text")
    }

    override fun onServiceConnected() {
        accessibilityButtonController.registerAccessibilityButtonCallback(button)
    }
    override fun onDestroy() {
        accessibilityButtonController.unregisterAccessibilityButtonCallback(button)
        super.onDestroy()
    }
    override fun onInterrupt() {}
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
}
