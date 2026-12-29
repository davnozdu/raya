package com.davnozdu.openvision

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/** No event history. Take one text snapshot only on the user's accessibility button click. */
class ScreenReader : AccessibilityService() {
    private val button = object : AccessibilityButtonController.AccessibilityButtonCallback() {
        override fun onClicked(controller: AccessibilityButtonController) {
            if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
            val root = rootInActiveWindow
            val lines = linkedSetOf<String>()
            var size = 0
            var budget = 500
            fun visit(node: AccessibilityNodeInfo, depth: Int) {
                if (--budget < 0 || depth > 28 || size >= 23500 || node.isPassword || node.isEditable ||
                    (Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive)) return
                if (node.isVisibleToUser) {
                    val t = node.text?.toString()?.trim().orEmpty()
                    if (t.isNotBlank() && !t.contains("dictator://clipboard/") && lines.add(t.take(23500-size))) size += t.length + 1
                }
                for (i in 0 until node.childCount) {
                    if (budget <= 0 || size >= 23500) break
                    node.getChild(i)?.let { visit(it, depth + 1) }
                }
            }
            if (root != null && root.packageName != packageName && root.packageName != "com.android.systemui")
                runCatching { visit(root, 0) }
            startActivity(Intent(this@ScreenReader, AskRayaActivity::class.java).setAction(Intent.ACTION_SEND)
                .setType("text/plain").putExtra(Intent.EXTRA_TEXT, lines.joinToString("\n"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        }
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
