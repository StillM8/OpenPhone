package com.stillm8.openphone

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * Carries a panel in from the edge of the screen it belongs to, or out again, in the [motion] the user chose.
 * A window can't draw outside itself, so this draws the panel on its way and the real one shows once it is there.
 */
@SuppressLint("ViewConstructor")
class Swell(context: Context, private val panel: View, private val motion: Motion, private val fromTop: Boolean) : View(context) {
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
        }
        // The real panel is still there at first when it closes, so this covers it until it is hidden.
        val moving = run ?: return
        if (up) moving.start() else postDelayed({ if (run === moving) moving.start() }, 50)
    }

    fun halt() { run?.removeAllListeners(); run?.cancel(); run = null }

    override fun onDraw(c: Canvas) {
        if (panel.width == 0) return
        // Asked every time, because the keyboard may move the panel meanwhile.
        panel.getLocationOnScreen(at); getLocationOnScreen(mine)
        val x = (at[0] - mine[0]).toFloat(); val y = (at[1] - mine[1]).toFloat()
        val away = if (fromTop) -(y + panel.height) else (height - y).coerceAtLeast(panel.height.toFloat())
        // Closing is opening backwards, but for how far it is.
        val open = if (up) part else 1 - part
        val w = panel.width.toFloat(); val h = panel.height.toFloat()
        c.translate(x, y + away * if (up) motion.away(part) else motion.leaves(part))
        c.rotate(motion.lean(part) * if (up) 1f else 0.5f, w / 2, h / 2)
        motion.size(open).let { c.scale(it, it, w / 2, if (fromTop) 0f else h) }
        val seen = (255 * motion.seen(open)).toInt()
        val layer = if (seen < 255) c.saveLayerAlpha(0f, 0f, w, h, seen) else c.save()
        panel.draw(c)
        c.restoreToCount(layer)
    }
}
