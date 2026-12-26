package com.stillm8.openphone

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

/**
 * A scroll the way a thumb does it: a short, quick push, and then the page rolls on by itself and slows down. Android works out how far
 * it rolls from the speed at which the finger leaves, so this turns that around to land about where we want.
 */
object Flick {
    /** How long the finger is down, in milliseconds. */
    const val DOWN = 110L

    private const val FRICTION = 0.015
    private val DECAY = ln(0.78) / ln(0.9)
    private fun grip(density: Float) = FRICTION * 9.80665 * 39.37 * density * 160 * 0.84

    /** How far a page rolls after a finger leaves it at [speed] pixels a second. */
    fun roll(speed: Double, density: Float) = grip(density).let { it * (0.35 * speed / it).pow(DECAY / (DECAY - 1)) }

    /** How many milliseconds it rolls. */
    fun time(speed: Double, density: Float) = (1000 * exp(ln(0.35 * speed / grip(density)) / (DECAY - 1))).toLong()

    /** The speed that moves a page by [far] pixels in all, push and roll together. On a phone with its own way of scrolling it rolls [more] times as far. */
    fun speed(far: Float, density: Float, more: Double = 1.0): Double {
        var low = 1.0; var high = 30_000.0
        repeat(40) { val mid = (low + high) / 2; if (mid * DOWN / 1000 + more * roll(mid, density) < far) low = mid else high = mid }
        return low
    }

    /** What [more] turned out to be, after a page went [far] pixels. It follows slowly, as a page can also just have ended. */
    fun learn(more: Double, far: Float, speed: Double, density: Float) =
        (more + ((far - speed * DOWN / 1000) / roll(speed, density)).coerceIn(0.5, 3.0)) / 2

    /** How long a cursor that was pushed takes to run out, and how far it is, from 0 to 1, after [ms]. No jolt when the finger leaves. */
    const val TAIL = 90.0
    fun total(down: Long) = down + (TAIL * 6).toLong()
    fun along(ms: Double, down: Long) = (if (ms < down) ms / down else 1 + TAIL / down * (1 - exp(-(ms - down) / TAIL))) / reach(down)
    /** The whole way of the cursor, measured in ways of the finger. */
    fun reach(down: Long) = 1 + TAIL / down * (1 - exp(-6.0))
}
