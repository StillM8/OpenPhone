package com.stillm8.openphone

/** Works out the shape that sits around a notch or camera hole. All numbers are pixels. */
object Notch {
    data class Shape(val left: Int, val top: Int, val width: Int, val height: Int) {
        val center get() = left + width / 2
    }

    /**
     * [holeLeft], [holeRight] and [holeBottom] are what the phone reports; a phone without a notch passes the middle of
     * the screen and its status bar height. The rest is the user's own fitting. There is always room for a button on each side.
     */
    fun shape(
        holeLeft: Int, holeRight: Int, holeBottom: Int, screen: Int, side: Int,
        wider: Int = 0, taller: Int = 0, across: Int = 0, down: Int = 0,
    ): Shape {
        val width = (holeRight - holeLeft + 2 * side + wider).coerceIn(2 * side, screen)
        val height = maxOf(holeBottom + taller, side)
        val left = ((holeLeft + holeRight) / 2 + across - width / 2).coerceIn(0, screen - width)
        return Shape(left, maxOf(0, down), width, height)
    }
}
