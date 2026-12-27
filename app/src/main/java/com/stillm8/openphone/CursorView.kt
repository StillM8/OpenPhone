package com.stillm8.openphone

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.CornerPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import android.view.animation.PathInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Shows where OpenPhone is about to act. It glides between places, presses, drags along with a scroll,
 * and bursts like a drop when the task is over. It fills the screen but never takes a touch.
 * It only draws while something moves, so a waiting cursor costs nothing.
 */
class CursorView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val ease = PathInterpolator(0.3f, 0f, 0.1f, 1f)
    private val at = IntArray(2)

    /** The tip, in screen pixels. */
    var tipX = 0f; private set
    var tipY = 0f; private set

    private var size = 0f
    private var lean = 0f
    private var press = 0f
    private var ripple = -1f
    private var burst = -1f
    private var move: ValueAnimator? = null
    private var grow: ValueAnimator? = null
    private var tap: ValueAnimator? = null
    private var end: ValueAnimator? = null

    /** One of several fingers at work at once: it comes down at [x],[y], goes along when it drags, and fades. */
    class Finger(val x: Float, val y: Float, val toX: Float, val toY: Float, val ms: Long) { var from = 0L; var hue = 0 }
    private val fingers = ArrayList<Finger>()
    private var hue = 0

    /** Shows [more] fingers at once, each its own cursor. The usual one keeps out of it until it is needed again. */
    fun show(more: List<Finger>) {
        val now = android.os.SystemClock.uptimeMillis()
        more.forEach { it.from = now; it.hue = hue++ % HUES.size; fingers += it }
        while (fingers.size > 24) fingers.removeAt(0)
        move?.cancel(); size = 0f
        invalidate()
    }

    private fun drawFingers(c: Canvas) {
        val now = android.os.SystemClock.uptimeMillis()
        fingers.removeAll { now - it.from > it.ms + LINGER }
        for (f in fingers) {
            val t = (now - f.from).toFloat()
            // A drag rests at both ends, as the finger itself does.
            val p = ((t / f.ms - 0.17f) / 0.66f).coerceIn(0f, 1f)
            val x = f.x + (f.toX - f.x) * p; val y = f.y + (f.toY - f.y) * p
            val left = 1 - ((t - f.ms) / LINGER).coerceIn(0f, 1f)
            val hue = HUES[f.hue]
            if (f.toX != f.x || f.toY != f.y) {
                paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND; paint.strokeWidth = 4 * d; paint.color = hue; paint.alpha = (150 * left).toInt()
                c.drawLine(f.x, f.y, x, y, paint)
            }
            val ring = (t / 380f).coerceIn(0f, 1f)
            c.save(); c.translate(f.x, f.y); c.scale(d, d)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 3f * (1 - ring) + 0.4f; paint.color = hue; paint.alpha = (230 * (1 - ring)).toInt()
            c.drawCircle(0f, 0f, 5 + 22 * ring, paint)
            c.restore()
            c.save(); c.translate(x, y); c.scale(d, d)
            tint.color = hue; tint.alpha = (255 * left).toInt(); edge.alpha = (255 * left).toInt()
            val s = (0.7f + 0.3f * (t / 90f).coerceAtMost(1f)) * (0.75f + 0.25f * left); c.scale(s, s)
            c.drawPath(shape, edge); c.drawPath(shape, tint)
            edge.alpha = 255
            c.restore()
        }
        if (fingers.isNotEmpty()) postInvalidateOnAnimation()
    }

    private val shape = Path().apply {
        moveTo(0f, 0f); lineTo(21f, 8.4f); lineTo(11.6f, 12.1f); lineTo(8f, 21.4f); close()
    }
    private val round = CornerPathEffect(3.4f)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        pathEffect = round
        shader = LinearGradient(0f, 0f, 16f, 19f, intArrayOf(Tone.ICE, Tone.SKY, Tone.ACCENT), floatArrayOf(0f, 0.38f, 1f), Shader.TileMode.CLAMP)
    }
    private val tint = Paint(Paint.ANTI_ALIAS_FLAG).apply { pathEffect = round }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        pathEffect = round; style = Paint.Style.STROKE; strokeWidth = 3.4f; strokeJoin = Paint.Join.ROUND; color = Color.WHITE
        setShadowLayer(5f, 0f, 2f, Color.argb(110, 4, 16, 44))
    }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(0f, 0f, 30f, intArrayOf(Color.argb(105, 38, 139, 255), Color.argb(0, 38, 139, 255)), null, Shader.TileMode.CLAMP)
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun run(ms: Long, curve: android.animation.TimeInterpolator?, step: (Float) -> Unit, done: () -> Unit = {}) =
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms; interpolator = curve
            addUpdateListener { step(it.animatedValue as Float); invalidate() }
            addListener(object : AnimatorListenerAdapter() {
                private var stopped = false
                override fun onAnimationCancel(a: Animator) { stopped = true }
                override fun onAnimationEnd(a: Animator) { if (!stopped) done() }
            })
            start()
        }

    /** Comes out of [x],[y], which is where OpenPhone itself sits on screen. */
    fun appear(x: Float, y: Float) {
        tipX = x; tipY = y
        grow = run(220, PathInterpolator(0.2f, 1.5f, 0.4f, 1f), { size = it })
    }

    /** How long a move takes: quick, but slow enough to follow with the eye. */
    fun glideTime(x: Float, y: Float) = time(hypot(x - tipX, y - tipY) / d)

    fun glide(x: Float, y: Float) {
        move?.cancel()
        if (size == 0f && grow?.isRunning != true) size = 1f
        val fromX = tipX; val fromY = tipY
        val far = hypot(x - fromX, y - fromY)
        if (far < d) { tipX = x; tipY = y; invalidate(); return }
        // A slight curve reads as a hand moving instead of a slide.
        val bend = minOf(far * 0.12f, 46 * d) * if (x >= fromX) -1 else 1
        val sideX = -(y - fromY) / far * bend; val sideY = (x - fromX) / far * bend
        val tilt = ((x - fromX) / (170 * d)).coerceIn(-1f, 1f) * 13
        // It may set off while a flick is still running out.
        val held = press; val leant = lean
        move = run(glideTime(x, y), ease, { t ->
            val arc = sin(t * PI).toFloat()
            tipX = fromX + (x - fromX) * t + sideX * arc
            tipY = fromY + (y - fromY) * t + sideY * arc
            lean = tilt * arc + leant * (1 - t)
            press = held * (1 - t)
        }, { tipX = x; tipY = y; lean = 0f; press = 0f })
    }

    fun click() {
        tap?.cancel()
        tap = run(420, null, { t ->
            press = if (t < 0.22f) t / 0.22f else maxOf(0f, 1 - (t - 0.22f) / 0.3f)
            ripple = t
        }, { press = 0f; ripple = -1f })
    }

    /**
     * Goes along with a finger that pushes the page to [x],[y] in [ms], at the very same speed, and then runs out on its own like the page
     * does: fast first, slower and slower, never a jolt. It moves in a bow, and the way back in [glide] bows to the other side, so
     * scrolling on and on is one round movement.
     */
    fun drag(x: Float, y: Float, ms: Long) {
        move?.cancel(); tap?.cancel()
        val fromX = tipX; val fromY = tipY
        // Not off the screen at the end.
        val reach = Flick.reach(ms).toFloat()
        val goX = ((x - fromX) * reach).coerceIn(-fromX, width - fromX); val goY = ((y - fromY) * reach).coerceIn(-fromY, height - fromY)
        val far = maxOf(1f, hypot(goX, goY))
        val bow = -minOf(far * 0.12f, 36 * d)
        val sideX = -goY / far * bow; val sideY = goX / far * bow
        val tilt = (if (sideX < 0) -1 else 1) * 8f
        val total = Flick.total(ms)
        ripple = -1f; lean = 0f
        move = run(total, null, { t ->
            val p = Flick.along((t * total).toDouble(), ms).toFloat()
            val arc = sin(p * PI).toFloat()
            tipX = fromX + goX * p + sideX * arc
            tipY = fromY + goY * p + sideY * arc
            lean = tilt * arc
            // Down with the finger, and up again just after it.
            press = (if (t * total < ms) t * total / 40 else 1 - (t * total - ms) / 160).coerceIn(0f, 1f)
        }, { lean = 0f; press = 0f })
    }

    /** Draws in, swells and bursts. Calls [done] when nothing is left to see. */
    fun pop(done: () -> Unit) {
        if (end != null) return
        fingers.clear()
        move?.cancel(); grow?.cancel(); tap?.cancel()
        press = 0f; ripple = -1f; lean = 0f
        end = run(620, null, { burst = it }, done)
    }

    override fun onDetachedFromWindow() {
        listOf(move, grow, tap, end).forEach { it?.cancel() }
        super.onDetachedFromWindow()
    }

    /** For still pictures of a single moment. */
    fun freeze(x: Float, y: Float, press: Float = 0f, ripple: Float = -1f, burst: Float = -1f) {
        tipX = x; tipY = y; size = 1f
        this.press = press; this.ripple = ripple; this.burst = burst
    }

    override fun onDraw(c: Canvas) {
        getLocationOnScreen(at)
        c.save(); c.translate(-at[0].toFloat(), -at[1].toFloat()); drawFingers(c); c.restore()
        c.save()
        c.translate(tipX - at[0], tipY - at[1]); c.scale(d, d)
        if (burst >= 0) drawBurst(c) else {
            if (ripple >= 0) {
                val out = 1 - (1 - ripple) * (1 - ripple)
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 3f * (1 - ripple) + 0.5f
                paint.color = Tone.SKY; paint.alpha = (230 * (1 - ripple)).toInt()
                c.drawCircle(0f, 0f, 5 + 23 * out, paint)
                paint.style = Paint.Style.FILL; paint.alpha = (70 * (1 - ripple)).toInt()
                c.drawCircle(0f, 0f, 5 + 23 * out, paint)
            }
            drawArrow(c, size * (1 - 0.2f * press))
        }
        c.restore()
    }

    private fun drawArrow(c: Canvas, scale: Float) {
        if (scale <= 0) return
        c.save(); c.scale(scale, scale); c.rotate(lean)
        c.save(); c.translate(9f, 9f); c.drawCircle(0f, 0f, 30f, halo); c.restore()
        c.drawPath(shape, edge); c.drawPath(shape, fill)
        c.restore()
    }

    private fun drawBurst(c: Canvas) {
        c.translate(9f, 9f)
        if (burst < POP) {
            // Draw in first, then swell. The little pause before the burst is what makes it feel good.
            val t = burst / POP
            val s = if (t < 0.45f) 1 - 0.22f * sin(t / 0.45f * PI / 2).toFloat() else 0.78f + 0.6f * ((t - 0.45f) / 0.55f).let { it * it }
            c.save(); c.scale(s, s); c.rotate(-16 * t); c.translate(-9f, -9f); drawArrow(c, 1f); c.restore()
            return
        }
        val t = (burst - POP) / (1 - POP)
        val out = 1 - (1 - t) * (1 - t) * (1 - t)
        val left = 1 - t
        paint.style = Paint.Style.STROKE
        paint.color = Color.WHITE; paint.alpha = (200 * left * left).toInt(); paint.strokeWidth = 5f * left * left + 0.3f
        c.drawCircle(0f, 0f, 9 + 25 * out, paint)
        paint.color = Tone.SKY; paint.alpha = (255 * left).toInt(); paint.strokeWidth = 3f * left + 0.3f
        c.drawCircle(0f, 0f, 7 + 25 * out, paint)
        paint.style = Paint.Style.FILL
        for (i in 0 until DROPS) {
            val far = 0.78f + 0.36f * Ridge.hash(i + 3.0).toFloat()
            val angle = 2 * PI * i / DROPS + Ridge.hash(i + 40.0) * 0.35
            val r = (10 + 32 * out) * far
            val size = (if (i % 2 == 0) 3.7f else 2.5f) * (1 - t * t)
            val x = cos(angle).toFloat() * r; val y = sin(angle).toFloat() * r + 7 * t * t
            // A pale edge keeps the drops visible on blue and dark pages alike.
            paint.color = Color.WHITE; paint.alpha = (190 * (1 - t * t)).toInt()
            c.drawCircle(x, y, size + 0.9f, paint)
            paint.color = COLORS[i % COLORS.size]; paint.alpha = (255 * (1 - t * t)).toInt()
            c.drawCircle(x, y, size, paint)
        }
    }

    companion object {
        private const val POP = 0.36f
        private const val DROPS = 10
        /** How long a finger stays to be seen after it has let go. */
        private const val LINGER = 420f
        private val HUES = intArrayOf(Tone.SKY, Color.rgb(150, 110, 255), Color.rgb(40, 214, 190), Color.rgb(255, 122, 190), Color.rgb(255, 190, 80))
        private val COLORS = intArrayOf(Tone.SKY, Tone.ICE, Tone.ACCENT, Tone.ICE, Tone.INDIGO)

        fun time(dp: Float): Long = (150 + dp * 0.3f).toLong().coerceIn(150, 340)
    }
}
