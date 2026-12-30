package com.stillm8.openphone

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.ViewGroup
import android.view.animation.Interpolator

/**
 * What rests at the camera, in any [style], turns into a panel: it stretches down like something liquid, lets go of the camera
 * and spreads into a pill. Backwards, the pill flows in again. It only draws; the panel itself appears at the end.
 */
@SuppressLint("ViewConstructor")
class Morph(context: Context, private val style: NotchStyle, private val small: Notch.Shape, private val panel: View, private val glow: Glow = Glow.BRIGHT) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density
    private val now = RectF()
    private val whole = Path()
    private val piece = Path()
    private val at = IntArray(2)
    private var big: Notch.Shape? = null
    private var part = 0f
    private var run: ValueAnimator? = null

    /** Goes to or from [to]. */
    fun go(to: Notch.Shape, open: Boolean, ms: Long, ease: Interpolator, done: () -> Unit) {
        big = to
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
        val down = Notch.down(part)
        now.set(box.left.toFloat(), top(small) + (top(b) - top(small)) * down, (box.left + box.width).toFloat(), (box.top + box.height).toFloat())
        val r = minOf(now.width(), now.height(), 2 * round) / 2
        whole.rewind(); whole.addRoundRect(now, r, r, Path.Direction.CW)
        // What is still at the camera gets smaller, and a neck joins the two until it is too thin to hold.
        val left = Notch.left(part)
        val cx = small.center.toFloat(); val fromY = (maxOf(0f, top(small)) + small.top + small.height) / 2
        if (left > 0f && b.top > small.top) {
            val half = small.width / 2f * left; val high = small.height / 2f * left
            piece.rewind(); piece.addRoundRect(cx - half, if (small.top == 0) -round else fromY - high, cx + half, fromY + high, minOf(half, high), minOf(half, high), Path.Direction.CW)
            whole.op(piece, Path.Op.UNION)
            val toY = now.centerY()
            if (toY > fromY) {
                val low = minOf(now.width() / 2, half * 1.3f) * 0.9f; val waist = half * (2 * left - 1); val mid = (fromY + toY) / 2
                if (waist > 0f) {
                    piece.rewind(); piece.moveTo(cx - half * 0.96f, fromY); piece.quadTo(cx - waist, mid, cx - low, toY)
                    piece.lineTo(cx + low, toY); piece.quadTo(cx + waist, mid, cx + half * 0.96f, fromY); piece.close()
                    whole.op(piece, Path.Op.UNION)
                }
            }
        }
        // The panel gets its blue on the way, so that nothing changes when it takes over.
        val low = Color.rgb((16 * part).toInt(), (28 * part).toInt(), (58 * part).toInt())
        paint.style = Paint.Style.FILL; paint.alpha = 255
        paint.shader = LinearGradient(0f, box.top.toFloat(), 0f, now.bottom, Color.BLACK, low, Shader.TileMode.CLAMP)
        c.drawPath(whole, paint)
        // The colors of the style go along and fade.
        val fade = (255 * (1 - part) * (1 - part)).toInt()
        when (style) {
            NotchStyle.SKY -> {
                paint.shader = LinearGradient(now.left, 0f, now.right, now.bottom, glow.shade(Tone.INDIGO, NAVY), glow.shade(Tone.SKY, NAVY_LOW), Shader.TileMode.CLAMP); paint.alpha = fade
                c.drawPath(whole, paint)
            }
            NotchStyle.LINE -> { paint.shader = null; paint.color = Color.WHITE; paint.alpha = fade; c.drawPath(whole, paint) }
            NotchStyle.RING, NotchStyle.CIRCLE -> {
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 2 * d
                paint.shader = LinearGradient(now.left, small.top.toFloat(), now.right, now.bottom, glow.shade(Tone.ICE, RIM), glow.shade(Tone.SKY, RIM), Shader.TileMode.CLAMP); paint.alpha = (255 * (1 - part * part)).toInt()
                c.drawPath(whole, paint)
            }
            else -> Unit
        }
        paint.shader = null; paint.alpha = 255
        // The words come in while the pill is still opening.
        if (part > 0.55f && panel is ViewGroup) {
            c.clipPath(whole)
            words(c, panel, b.left.toFloat(), b.top - (1 - part) * 14 * d, (part - 0.55f) / 0.4f)
        }
    }

    companion object {
        /** What the drawing starts from: the shape the eye sees at rest, which for a line or nothing isn't the room it takes. */
        fun seen(style: NotchStyle, s: Notch.Shape, d: Float): Notch.Shape {
            fun px(dp: Float) = (dp * d).toInt()
            return when (style) {
                NotchStyle.RING, NotchStyle.CIRCLE -> Notch.Shape(s.left + px(1f), if (s.top == 0) 0 else s.top + px(1f), s.width - 2 * px(1f), s.height - if (s.top == 0) px(1f) else 2 * px(1f))
                NotchStyle.LINE -> Notch.Shape(s.left + px(5f), s.top + s.height - px(5f), s.width - 2 * px(5f), px(3f))
                else -> s
            }
        }
    }
}
