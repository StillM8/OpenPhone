package com.stillm8.openphone

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/** How a panel comes and goes. [top] and [bottom] say where it can be chosen; times are in milliseconds. */
enum class Motion(val title: String, val about: String, val top: Boolean, val bottom: Boolean, val opens: Long, val closes: Long) {
    LIQUID("Liquid", "What sits at the notch stretches, lets go and becomes the pill", true, false, 480, 400),
    WAVE("Wave", "Rises and settles like something floating", false, true, 900, 460),
    SPRING("Spring", "Comes in quickly with a soft bounce", true, true, 700, 300),
    SLIDE("Slide", "Straight in, without a bounce", true, true, 420, 300),
    GROW("Grow", "Opens up from a small pill", true, true, 420, 280),
    FADE("Fade", "Just appears softly", true, true, 260, 200),
    NONE("None", "There at once", true, true, 0, 0);

    /** How far away from its place a panel still is, 1 to 0, when opening. */
    fun away(part: Float): Float {
        val p = part.toDouble()
        return when (this) {
            // It goes a little past, like on the top of a wave, and settles.
            WAVE -> p.pow(1.25).let { exp(-5 * it) * cos(5.2 * it) * (1 - it) }
            SPRING -> exp(-6 * p) * cos(9 * p) * (1 - p)
            SLIDE -> (1 - p).pow(3)
            else -> 0.0
        }.toFloat()
    }

    /** The same for closing, 0 to 1. The wave lifts it a little first. */
    fun leaves(part: Float): Float = when (this) {
        WAVE -> part * part * part - 0.05f * sin(PI * part).toFloat()
        SPRING, SLIDE -> part * part
        else -> 0f
    }

    /** Degrees it leans on the way. */
    fun lean(part: Float) = if (this == WAVE) (1.6 * sin(2 * PI * part) * (1 - part)).toFloat() else 0f

    /** Its size while opening. */
    fun size(part: Float) = if (this == GROW) 1 - 0.7f * (1 - part).pow(3) else 1f

    /** How clearly it shows while opening. */
    fun seen(part: Float) = when (this) { FADE -> part; GROW -> (part * 2.5f).coerceAtMost(1f); else -> 1f }

    companion object {
        fun at(bottom: Boolean) = entries.filter { if (bottom) it.bottom else it.top }
    }
}
