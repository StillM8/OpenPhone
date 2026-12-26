package com.stillm8.openphone

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator

/** One pill that changes its size and what it says, while underneath one panel takes over from another. */
@SuppressLint("ViewConstructor")
class Reshape(context: Context, private val old: ViewGroup, private val new: ViewGroup) : View(context) {
    private val radius = 24 * resources.displayMetrics.density
    private val from = rect(old)
    private val to = RectF()
    private val now = RectF()
    private val clip = Path()
    private val mine = IntArray(2)
    private var back: Drawable? = old.background?.constantState?.newDrawable()
    private var part = 0f
    private var run: ValueAnimator? = null

    private fun rect(v: View) = IntArray(2).also { v.getLocationOnScreen(it) }.let { RectF(it[0].toFloat(), it[1].toFloat(), (it[0] + v.width).toFloat(), (it[1] + v.height).toFloat()) }

    /** Once the new panel knows its size. */
    fun go(done: () -> Unit) {
        run = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 380; interpolator = PathInterpolator(0.3f, 0f, 0.1f, 1f)
            addUpdateListener { part = it.animatedValue as Float; invalidate() }
            addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(animation: Animator) { run = null; done() } })
            start()
        }
    }

    fun halt() { run?.removeAllListeners(); run?.cancel(); run = null }

    override fun onDraw(c: Canvas) {
        getLocationOnScreen(mine)
        c.translate(-mine[0].toFloat(), -mine[1].toFloat())
        // Asked every time, because the keyboard may move the new one meanwhile.
        if (new.width > 0) to.set(rect(new)) else to.set(from)
        fun at(a: Float, b: Float) = a + (b - a) * part
        now.set(at(from.left, to.left), at(from.top, to.top), at(from.right, to.right), at(from.bottom, to.bottom))
        back?.setBounds(now.left.toInt(), now.top.toInt(), now.right.toInt(), now.bottom.toInt())
        back?.draw(c)
        clip.rewind(); clip.addRoundRect(now, radius, radius, Path.Direction.CW)
        c.clipPath(clip)
        // Held to the left edge, so that the logo stays where it is.
        words(c, old, now.left, now.top, 1 - (part - 0.2f) / 0.4f)
        words(c, new, now.left, now.top, part / 0.6f)
    }
}

/** Draws what is in [v], without its background, with its corner at [x],[y] and as clear as [seen], 0 to 1. */
fun words(c: Canvas, v: ViewGroup, x: Float, y: Float, seen: Float) {
    if (seen <= 0f || v.width == 0) return
    val all = c.saveLayerAlpha(x, y, x + v.width, y + v.height, (255 * seen.coerceAtMost(1f)).toInt())
    c.translate(x, y)
    for (i in 0 until v.childCount) v.getChildAt(i).takeIf { it.visibility == View.VISIBLE }?.let { child ->
        val one = c.save()
        c.translate(child.left.toFloat(), child.top.toFloat())
        child.draw(c)
        c.restoreToCount(one)
    }
    c.restoreToCount(all)
}
