package com.davnozdu.openvision.ui

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.PowerManager
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import androidx.core.content.ContextCompat
import com.davnozdu.openvision.R
import com.davnozdu.openvision.Settings
import kotlin.math.hypot

/** Her button over the other apps, to ask about what is seen in them. It keeps out of the way: left alone for a few seconds, or pushed to its edge, it becomes
 * a thin strip there, and a touch or a pull at the strip brings it back. It goes wherever it is dragged. While a game or a film has the whole screen, and over
 * the lock screen, there is nothing of it to be seen or touched. The one of Android can do none of this. */
class AskButton(private val service: AccessibilityService, private val settings: Settings, private val pressed: () -> Unit) {
    private val windows = service.getSystemService(WindowManager::class.java)
    private val lock = service.getSystemService(KeyguardManager::class.java)
    private val power = service.getSystemService(PowerManager::class.java)
    private val dock = Dock(settings.buttonRight, settings.buttonHeight)
    private val place = LayoutParams(1, 1, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, FLAGS, PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        setFitInsetsTypes(0)
        title = "Кнопка Раи"
    }
    private var shown = false
    private var folded = false
    /** The status bar is seen: nothing has the whole screen. */
    private var bars = true
    private var asleep = lock.isKeyguardLocked
    private val face = Face(service)
    private val fold = Runnable { folded = true; lay() }
    private val again = Runnable { check() }
    private val late = Runnable { check() }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) { asleep = true; lay(); return }
            // Whole for a moment, or nobody would know where its strip is.
            if (intent.action == Intent.ACTION_USER_PRESENT) { folded = false; lay(); later() }
            // Nobody promises in which order these two come, or that the lock is gone by then: the phone itself is asked, and again a little later.
            look()
        }
    }

    fun show() {
        if (shown) return
        try { windows.addView(face, place) } catch (e: RuntimeException) { Log.w(TAG, "not shown", e); return }
        shown = true
        ContextCompat.registerReceiver(service, screen, IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT) }, ContextCompat.RECEIVER_NOT_EXPORTED)
        look()
        lay()
        later()
    }

    fun hide() {
        if (!shown) return
        shown = false
        face.removeCallbacks(fold); face.removeCallbacks(again); face.removeCallbacks(late)
        service.unregisterReceiver(screen)
        try { windows.removeViewImmediate(face) } catch (e: RuntimeException) { Log.w(TAG, "gone already", e) }
    }

    /** Some window has come or gone: is the status bar still there? The system is asked itself: a window that stands above that bar, like this one, is not told. */
    fun look() {
        check()
        // A bar on its way out or in is told of a moment too early.
        face.removeCallbacks(again)
        face.postDelayed(again, 600)
        face.removeCallbacks(late)
        if (asleep) face.postDelayed(late, 2500)
    }

    private fun check() {
        val now = windows.maximumWindowMetrics.windowInsets.isVisible(WindowInsets.Type.statusBars())
        val away = !power.isInteractive || lock.isKeyguardLocked
        if (now == bars && away == asleep) return
        bars = now
        asleep = away
        Log.i(TAG, "whole screen taken: ${!now}, locked: $away")
        lay()
    }

    /** At its edge, as large as it is now. Also after the phone was turned. */
    fun lay() {
        val none = asleep || !bars
        val w = if (none) 1 else dp(if (folded) 20 else 60)
        val h = if (none) 1 else dp(if (folded) 72 else 60)
        val all = windows.maximumWindowMetrics.bounds
        val (x, y) = dock.corner(w, h, all.width(), all.height())
        place.width = w; place.height = h; place.x = x; place.y = y
        place.flags = if (none) FLAGS or LayoutParams.FLAG_NOT_TOUCHABLE else FLAGS
        move()
        face.invalidate()
    }

    private fun move() { if (shown) try { windows.updateViewLayout(face, place) } catch (e: RuntimeException) { Log.w(TAG, "not moved", e) } }

    private fun later() { face.removeCallbacks(fold); if (!folded) face.postDelayed(fold, IDLE_MS) }

    private fun dp(n: Int) = (n * service.resources.displayMetrics.density).toInt()

    private inner class Face(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val icon = context.getDrawable(R.drawable.ic_glasses)
        private var fromX = 0f; private var fromY = 0f
        private var atX = 0; private var atY = 0
        private var moved = false
        /** The finger came down on the strip. */
        private var strip = false

        init {
            contentDescription = "Спросить Раю о том, что на экране"
            setOnClickListener { folded = true; pressed() }
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { systemGestureExclusionRects = listOf(Rect(0, 0, w, h)) }

        override fun onDraw(canvas: Canvas) {
            if (width <= 1) return
            val x = width / 2f; val y = height / 2f
            paint.style = Paint.Style.FILL
            if (folded) {
                val left = if (dock.right) width - dp(10).toFloat() else dp(2).toFloat()
                val round = dp(4).toFloat()
                paint.color = 0xFF29D978.toInt()
                canvas.drawRoundRect(left, y - dp(26), left + dp(8), y + dp(26), round, round, paint)
                // To be seen on a light page too.
                paint.style = Paint.Style.STROKE; paint.strokeWidth = dp(1).toFloat(); paint.color = 0xB3101612.toInt()
                canvas.drawRoundRect(left, y - dp(26), left + dp(8), y + dp(26), round, round, paint)
                return
            }
            paint.color = 0xF2101612.toInt()
            canvas.drawCircle(x, y, dp(25).toFloat(), paint)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = dp(2).toFloat(); paint.color = 0xFF29D978.toInt()
            canvas.drawCircle(x, y, dp(25).toFloat(), paint)
            icon?.run { setBounds(width / 2 - dp(14), height / 2 - dp(14), width / 2 + dp(14), height / 2 + dp(14)); draw(canvas) }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val dx = event.rawX - fromX; val dy = event.rawY - fromY
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    fromX = event.rawX; fromY = event.rawY; atX = place.x; atY = place.y
                    moved = false; strip = folded
                    removeCallbacks(fold)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!moved && hypot(dx, dy) < dp(8)) return true
                    moved = true
                    if (!strip) { place.x = atX + dx.toInt(); place.y = atY + dy.toInt(); move() }
                    else if (folded && dock.back(dx, dp(8))) unfold()
                }
                MotionEvent.ACTION_UP -> {
                    if (strip) { if (!moved) unfold() }
                    else if (!moved) performClick()
                    else if (dock.away(dx, dy, dp(12))) folded = true
                    else {
                        val all = windows.maximumWindowMetrics.bounds
                        dock.drop(place.x + width / 2, place.y + height / 2, all.width(), all.height())
                        settings.buttonRight = dock.right; settings.buttonHeight = dock.height
                    }
                    lay(); later()
                }
                MotionEvent.ACTION_CANCEL -> { lay(); later() }
            }
            return true
        }

        private fun unfold() {
            folded = false
            lay()
            alpha = 0.3f
            animate().alpha(1f).duration = 150
        }
    }

    private companion object {
        const val TAG = "AskButton"
        const val IDLE_MS = 4_000L
        const val FLAGS = LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL or LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS
    }
}
