package com.stillm8.openphone

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Calm waves that swell at the bottom of the screen while a panel comes up through them, and then run out. */
class SeaView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var part = 0f
    private var ms = 0L
    private var run: ValueAnimator? = null

    /** The furthest back first. */
    private val waves = listOf(
        Wave(1f, 0.85f, 0.0, 0.30, Tone.ICE, 110), Wave(0.82f, 1.15f, 2.1, -0.24, Tone.SKY, 170), Wave(0.62f, 0.95f, 4.0, 0.36, Tone.INDIGO, 235),
    )
    private class Wave(val high: Float, val long: Float, val start: Double, val speed: Double, val color: Int, val alpha: Int)

    fun swell(ms: Long, done: () -> Unit) {
        this.ms = ms
        run = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms; interpolator = LinearInterpolator()
            addUpdateListener { part = it.animatedValue as Float; invalidate() }
            addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(animation: Animator) { run = null; done() } })
            start()
        }
    }

    fun halt() { run?.removeAllListeners(); run?.cancel(); run = null }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val seconds = part * ms / 1000.0
        waves.forEachIndexed { i, wave ->
            // Each one follows the one before it, so they come in like real ones.
            val level = level(part - i * 0.05f)
            if (level <= 0f) return@forEachIndexed
            val rise = 9 * d * level
            val top = h - (h - 2 * 9 * d) * wave.high * level
            path.rewind(); path.moveTo(0f, h)
            var x = 0f
            while (x <= w + STEP) {
                val a = 2 * PI * (x / (w * wave.long) + wave.speed * seconds) + wave.start
                path.lineTo(x, top + rise * (sin(a) + 0.35 * sin(2.3 * a)).toFloat())
                x += STEP
            }
            path.lineTo(w + STEP, h); path.close()
            val clear = Color.argb((wave.alpha * level).toInt(), Color.red(wave.color), Color.green(wave.color), Color.blue(wave.color))
            paint.shader = LinearGradient(0f, top - rise, 0f, h, clear, Color.argb((minOf(255, wave.alpha + 20) * level).toInt(), 10, 24, 66), Shader.TileMode.CLAMP)
            c.drawPath(path, paint)
        }
        paint.shader = null
    }

    companion object {
        private const val STEP = 10f

        /** How high the water stands, 0 to 1: up quickly, then slowly out again. */
        fun level(part: Float): Float = when {
            part <= 0f || part >= 1f -> 0f
            part < UP -> (0.5 - 0.5 * cos(PI * part / UP)).toFloat()
            else -> (0.5 + 0.5 * cos(PI * (part - UP) / (1 - UP))).toFloat()
        }
        private const val UP = 0.32f
    }
}
