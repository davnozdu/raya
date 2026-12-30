package com.davnozdu.openvision.ui

import kotlin.math.abs

/** Where the button over the other apps stands: at the [right] or the left edge, [height] thousandths of the way down. */
class Dock(right: Boolean, height: Int) {
    var right = right; private set
    var height = height.coerceIn(HIGHEST, LOWEST); private set

    /** The left top corner of a window of [w] by [h] at its edge of a screen of [wide] by [tall]. */
    fun corner(w: Int, h: Int, wide: Int, tall: Int): Pair<Int, Int> = (if (right) wide - w else 0) to (tall * height / 1000 - h / 2).coerceIn(0, maxOf(0, tall - h))

    /** Let go of with its middle at [x], [y]: it goes to the nearer edge. */
    fun drop(x: Int, y: Int, wide: Int, tall: Int) {
        right = x * 2 >= wide
        height = (y * 1000L / tall).toInt().coerceIn(HIGHEST, LOWEST)
    }

    /** The finger has gone [dx], [dy] out over the edge, and not along it: put away. */
    fun away(dx: Float, dy: Float, enough: Int) = (if (right) dx else -dx) >= enough && abs(dx) > abs(dy)

    /** The finger has pulled it from the edge into the screen. */
    fun back(dx: Float, enough: Int) = (if (right) -dx else dx) >= enough

    private companion object { const val HIGHEST = 80; const val LOWEST = 920 }
}
