package com.stillm8.openphone

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.Interpolator

/** One black piece that widens from what rests at the camera into a panel, or shrinks back. It only draws; the panel itself appears at the end. */
class Morph(context: Context, private val small: Notch.Shape) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density
    private val now = RectF()
    private val at = IntArray(2)
    private var big: Notch.Shape? = null
    private var neck = 0
    private var part = 0f
    private var run: ValueAnimator? = null

    /** Goes to or from [to]. A panel further down stays joined to the camera by a piece [neck] pixels wide. */
    fun go(to: Notch.Shape, neck: Int, open: Boolean, ms: Long, ease: Interpolator, done: () -> Unit) {
        big = to; this.neck = neck
        part = if (open) 0f else 1f
        run = ValueAnimator.ofFloat(part, 1f - part).apply {
            duration = ms; interpolator = ease
            addUpdateListener { part = it.animatedValue as Float; invalidate() }
            addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(animation: Animator) { run = null; done() } })
            start()
        }
    }

    /** Without this, an end that comes after the window is gone would still change what is on screen. */
    fun halt() { run?.removeAllListeners(); run?.cancel(); run = null }

    override fun onDraw(c: Canvas) {
        getLocationOnScreen(at)
        c.translate(-at[0].toFloat(), -at[1].toFloat())
        val b = big ?: small
        val box = Notch.between(small, b, part)
        val round = 24 * d
        // What touches the top edge has no upper corners.
        fun top(s: Notch.Shape) = if (s.top == 0) -round else s.top.toFloat()
        now.set(box.left.toFloat(), top(small) + (top(b) - top(small)) * part, (box.left + box.width).toFloat(), (box.top + box.height).toFloat())
        paint.style = Paint.Style.FILL; paint.shader = null; paint.color = Color.BLACK
        if (neck > 0 && box.top > small.top) {
            val half = (small.width + (neck - small.width) * part) / 2
            c.drawRoundRect(small.center - half, top(small), small.center + half, box.top + box.height / 2f, minOf(half, round) * (1 - part), minOf(half, round) * (1 - part), paint)
        }
        val r = minOf(now.width(), now.height(), 2 * round) / 2
        // The panel gets its blue at the end, so that it doesn't change when it takes over.
        val low = Color.rgb((16 * part).toInt(), (28 * part).toInt(), (58 * part).toInt())
        paint.shader = LinearGradient(0f, box.top.toFloat(), 0f, now.bottom, Color.BLACK, low, Shader.TileMode.CLAMP)
        c.drawRoundRect(now, r, r, paint)
        paint.shader = null
    }
}
