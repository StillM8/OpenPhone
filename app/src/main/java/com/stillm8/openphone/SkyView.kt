package com.stillm8.openphone

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Color
import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * The view behind the app: night at the foot of the mountains, dawn higher up.
 * It only draws while climbing, so a still screen costs nothing.
 * Adapted from Opensky's sky.js (MIT, see NOTICE.md).
 */
class SkyView(context: Context) : View(context) {
    private class Row(val y: Float, val tall: Float, rate: Double, seed: Double) {
        val heights = FloatArray(241) { Ridge.at(it * 3 * rate, seed).toFloat() }
    }

    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var up = 0f
    private var climb: ValueAnimator? = null

    fun climb(to: Float, animate: Boolean = true) {
        climb?.cancel()
        if (!animate || !ValueAnimator.areAnimatorsEnabled()) { up = to; invalidate(); return }
        climb = ValueAnimator.ofFloat(up, to).apply {
            duration = 900; interpolator = DecelerateInterpolator(2f)
            addUpdateListener { up = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun mix(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt(),
    )
    private fun fade(c: Int, a: Float) = Color.argb((a * 255).toInt().coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))

    override fun onDraw(c: Canvas) {
        val w = width / d; val h = height / d
        if (w <= 0) return
        val (top, middle, horizon, ink) = NIGHT.zip(DAWN) { a, b -> mix(a, b, up) }
        c.save(); c.scale(d, d)
        paint.style = Paint.Style.FILL
        paint.color = Color.BLACK
        paint.shader = LinearGradient(0f, 0f, 0f, h * 0.79f, intArrayOf(top, middle, horizon), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        for (i in 0 until 130) {
            val y = Ridge.hash(i + 9.0).toFloat() * h * 0.57f
            val size = if (Ridge.hash(i + 200.0) > 0.93) 1.9f else 1.05f
            val a = (1 - up) * (0.2f + 0.7f * Ridge.hash(i + 50.0).toFloat()) * (1 - y / (h * 0.67f))
            paint.color = fade(Color.rgb(225, 240, 255), a)
            val x = Ridge.hash(i.toDouble()).toFloat() * w
            c.drawRect(x, y + up * 60, x + size, y + up * 60 + size, paint)
        }
        val gx = w * 0.75f; val gy = h * (0.55f - up * 0.08f)
        paint.color = Color.BLACK
        paint.shader = RadialGradient(gx, gy, 380f, fade(mix(horizon, Color.WHITE, 0.5f), 0.45f), fade(horizon, 0f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, paint)
        for ((depth, row) in ROWS.withIndex()) {
            val y = row.y / 596f * h + up * 20 * depth
            val color = mix(mix(horizon, middle, 0.35f), ink, DEPTH[depth])
            path.rewind(); path.moveTo(0f, h)
            for (i in 0..240) path.lineTo(i * maxOf(3f, w / 240f), y - (row.heights[i] - 0.42f) * row.tall * 1.5f)
            path.lineTo(maxOf(720f, w), h); path.close()
            paint.style = Paint.Style.FILL
            paint.color = Color.BLACK
        paint.shader = LinearGradient(0f, y - 80, 0f, y + 130, color, mix(color, horizon, if (depth < 4) 0.42f - depth * 0.08f else 0f), Shader.TileMode.CLAMP)
            c.drawPath(path, paint)
            paint.shader = null
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 1f
            paint.color = fade(mix(color, Color.WHITE, 0.5f), 0.34f - depth * 0.06f)
            c.drawPath(path, paint)
        }
        c.restore()
    }

    private companion object {
        fun colors(vararg s: String) = s.map(Color::parseColor)
        val NIGHT = colors("#050a1c", "#0e2554", "#3a72b4", "#040819")
        val DAWN = colors("#08205a", "#1d5dc0", "#8fcbf6", "#051233")
        val DEPTH = floatArrayOf(0.2f, 0.42f, 0.63f, 0.83f, 0.97f)
        val ROWS = listOf(
            Row(292f, 150f, 0.011, 3.0), Row(342f, 140f, 0.0125, 41.0), Row(396f, 128f, 0.0105, 87.0),
            Row(462f, 112f, 0.0095, 133.0), Row(540f, 96f, 0.008, 211.0),
        )
    }
}
