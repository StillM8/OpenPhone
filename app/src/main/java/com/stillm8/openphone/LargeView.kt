package com.stillm8.openphone

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.os.Bundle
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.PathInterpolator
import kotlin.math.abs

/**
 * One picture at a time, as large as it fits. Two fingers or a double tap make it larger, a swipe goes to the next, and pulling it down closes it.
 * A sharper version of each is loaded while the small one shows.
 */
@SuppressLint("ViewConstructor")
class LargeView(context: Context, private val all: List<WebPicture>, first: Int, private val onPage: (Int) -> Unit, private val onClose: () -> Unit) : View(context) {
    var at = first
        private set
    private val sharp = HashMap<Int, Bitmap>()
    private val asked = HashSet<Int>()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val matrix = Matrix()
    private val d = resources.displayMetrics.density
    /** How much larger than fitting, and how far the picture is from the middle. */
    private var zoom = 1f
    private var dx = 0f
    private var dy = 0f
    /** How far the row of pictures is pulled aside. */
    private var pull = 0f
    private var moving: ValueAnimator? = null
    private val ease = PathInterpolator(0.22f, 1f, 0.3f, 1f)

    init { tell() }

    private fun tell() { contentDescription = "Picture ${at + 1} of ${all.size}" + if (all[at].caption.isEmpty()) "" else ": ${all[at].caption}" }
    fun open() = sharpen(at)

    private fun sharpen(i: Int) {
        if (!asked.add(i)) return
        Thread { WebPicture.large(all[i])?.let { b -> post { if (isAttachedToWindow) { sharp[i] = b; invalidate() } } } }.start()
    }

    private fun picture(i: Int) = sharp[i] ?: all[i].image

    /** What makes [b] fit, with room left for the buttons above and below. */
    private fun fit(b: Bitmap) = minOf(width.toFloat() / b.width, (height - 150 * d) / b.height)

    private fun draw(c: Canvas, i: Int, x: Float, size: Float, y: Float) {
        val b = picture(i) ?: return
        val s = fit(b) * size
        matrix.setScale(s, s); matrix.postTranslate(width / 2f - b.width * s / 2 + x, height / 2f - b.height * s / 2 + y)
        c.drawBitmap(b, matrix, paint)
    }

    override fun onDraw(c: Canvas) {
        val step = width + 16 * d
        draw(c, at, pull + dx, zoom, dy)
        if (pull < 0 && at < all.size - 1) draw(c, at + 1, pull + step, 1f, 0f)
        if (pull > 0 && at > 0) draw(c, at - 1, pull - step, 1f, 0f)
    }

    /** No further than its own edge. */
    private fun hold() {
        val b = picture(at) ?: return; val s = fit(b) * zoom
        val x = maxOf(0f, (b.width * s - width) / 2); val y = maxOf(0f, (b.height * s - height) / 2)
        dx = dx.coerceIn(-x, x); dy = dy.coerceIn(-y, y)
    }

    private fun glide(run: (Float) -> Unit, end: () -> Unit = {}) {
        moving?.cancel()
        var stopped = false
        moving = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260; interpolator = ease
            addUpdateListener { run(it.animatedValue as Float); invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationCancel(a: android.animation.Animator) { stopped = true }
                override fun onAnimationEnd(a: android.animation.Animator) { if (!stopped) { end(); invalidate() } }
            })
            start()
        }
    }

    private fun turn(to: Int) {
        val from = pull
        if (to !in all.indices || to == at) return glide({ pull = from * (1 - it) })
        val goal = (width + 16 * d) * if (to > at) -1 else 1
        // The next one counts at once, so the buttons below never mean the one before.
        at = to; zoom = 1f; dx = 0f; dy = 0f; pull = from - goal
        tell(); onPage(to); sharpen(to)
        glide({ pull = (from - goal) * (1 - it) })
    }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(g: ScaleGestureDetector): Boolean {
            val to = (zoom * g.scaleFactor).coerceIn(1f, 6f); val by = to / zoom
            // What is between the fingers stays there.
            val x = g.focusX - width / 2f; val y = g.focusY - height / 2f
            dx = x - (x - dx) * by; dy = y - (y - dy) * by; zoom = to; pull = 0f
            hold(); invalidate(); return true
        }
    })

    private var along = 0
    private val moves = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            // A touch while it still turns finishes that first.
            if (moving?.isRunning == true) { moving?.end() }
            along = 0; return true
        }
        override fun onScroll(a: MotionEvent?, b: MotionEvent, x: Float, y: Float): Boolean {
            if (pinch.isInProgress || b.pointerCount > 1) return true
            if (zoom > 1.01f) { dx -= x; dy -= y; hold() }
            else {
                if (along == 0) along = if (abs(x) >= abs(y)) 1 else 2
                if (along == 1) pull -= if (pull > 0 && at == 0 || pull < 0 && at == all.size - 1) x / 3 else x
                else dy = maxOf(0f, dy - y)
            }
            invalidate(); return true
        }
        override fun onFling(a: MotionEvent?, b: MotionEvent, vx: Float, vy: Float): Boolean {
            if (zoom > 1.01f || pinch.isInProgress) return false
            if (along == 1 && abs(vx) > 500 * d / 2) { turn(at + if (vx < 0) 1 else -1); flung = true }
            else if (along == 2 && vy > 900 * d) { flung = true; onClose() }
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            val from = zoom; val x0 = dx; val y0 = dy; val to = if (zoom > 1.01f) 1f else 2.6f
            val x = e.x - width / 2f; val y = e.y - height / 2f
            glide({ zoom = from + (to - from) * it; val by = zoom / from; dx = x - (x - x0) * by; dy = y - (y - y0) * by; hold() })
            return true
        }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            // Beside the picture closes it, like anywhere else.
            val b = picture(at) ?: return true; val s = fit(b) * zoom
            if (abs(e.x - width / 2f - dx) > b.width * s / 2 || abs(e.y - height / 2f - dy) > b.height * s / 2) onClose()
            return true
        }
    })
    private var flung = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) flung = false
        pinch.onTouchEvent(e); moves.onTouchEvent(e)
        if ((e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) && !flung) {
            if (along == 1 && pull != 0f) turn(if (abs(pull) > width / 3f) at + (if (pull < 0) 1 else -1) else at)
            else if (along == 2 && zoom <= 1.01f && dy > 0) { if (dy > 110 * d) onClose() else { val y = dy; glide({ dy = y * (1 - it) }) } }
        }
        return true
    }

    // For screen readers and keyboards, which can't swipe.
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (at < all.size - 1) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (at > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }
    override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean = when (action) {
        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { turn(at + 1); true }
        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { turn(at - 1); true }
        else -> super.performAccessibilityAction(action, args)
    }
}
