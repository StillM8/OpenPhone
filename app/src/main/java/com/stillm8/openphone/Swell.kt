package com.stillm8.openphone

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * Carries a panel up from below the screen the way a wave lifts something that floats, or lets it sink again.
 * A window can't draw outside itself, so this draws the panel on its way and the real one shows once it has settled.
 */
class Swell(context: Context, private val panel: View) : View(context) {
    private val at = IntArray(2)
    private val mine = IntArray(2)
    private var part = 0f
    private var up = true
    private var run: ValueAnimator? = null

    fun go(up: Boolean, ms: Long, done: () -> Unit) {
        this.up = up
        run = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms; interpolator = LinearInterpolator()
            addUpdateListener { part = it.animatedValue as Float; invalidate() }
            addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(animation: Animator) { run = null; done() } })
            start()
        }
    }

    fun halt() { run?.removeAllListeners(); run?.cancel(); run = null }

    override fun onDraw(c: Canvas) {
        if (panel.width == 0) return
        // Asked every time, because the keyboard may move the panel meanwhile.
        panel.getLocationOnScreen(at); getLocationOnScreen(mine)
        val x = (at[0] - mine[0]).toFloat(); val y = (at[1] - mine[1]).toFloat()
        val away = (height - y).coerceAtLeast(panel.height.toFloat())
        c.translate(x, y + away * if (up) rise(part) else sink(part))
        c.rotate(sway(part) * if (up) 1f else 0.5f, panel.width / 2f, panel.height / 2f)
        panel.draw(c)
    }

    companion object {
        /** How far below its place it still is, 1 to 0. It goes a little past, like on the top of a wave, and settles. */
        fun rise(part: Float): Float {
            val t = part.toDouble().pow(1.25)
            return (exp(-5 * t) * cos(5.2 * t) * (1 - t)).toFloat()
        }

        /** The other way: a small lift first, then down. */
        fun sink(part: Float) = part * part * part - 0.05f * sin(PI * part).toFloat()

        /** Degrees it leans while the wave passes under it. */
        fun sway(part: Float) = (1.6 * sin(2 * PI * part) * (1 - part)).toFloat()
    }
}
