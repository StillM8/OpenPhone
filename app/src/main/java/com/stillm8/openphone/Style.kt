package com.stillm8.openphone

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin

/**
 * Colors, sizes and parts shared by the overlay and the app.
 * The design language follows Opensky by Saad Kamal and contributors (MIT, see NOTICE.md).
 */
object Tone {
    const val TEXT = Color.WHITE
    val TEXT2 = Color.argb(217, 211, 227, 250)
    val TEXT3 = Color.argb(184, 201, 220, 248)
    val INK = Color.rgb(10, 35, 80)
    val TOP = Color.argb(247, 34, 54, 95)
    val BOTTOM = Color.argb(250, 16, 28, 58)
    val WELL = Color.argb(153, 4, 16, 44)
    val LINE = Color.argb(31, 255, 255, 255)
    val FILL = Color.argb(28, 255, 255, 255)
    val FILL_ON = Color.argb(48, 255, 255, 255)
    val ACCENT = Color.rgb(23, 99, 230)
    val SKY = Color.rgb(38, 139, 255)
    val ICE = Color.rgb(102, 215, 255)
    val INDIGO = Color.rgb(56, 68, 223)
    val OK = Color.rgb(79, 224, 176)
    val WARN = Color.rgb(255, 200, 97)
    val GLOW = Color.argb(128, 124, 196, 255)
    val OUTLINE = Color.argb(128, 255, 255, 255)
    val OFF = Color.rgb(89, 99, 122)
}

const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
const val FILL_WIDTH = LinearLayout.LayoutParams.MATCH_PARENT

/** Builds the shared parts. */
class Style(private val context: Context) {
    val ease = PathInterpolator(0.2f, 0.8f, 0.2f, 1f)
    val bold: Typeface = Typeface.create(Typeface.DEFAULT, 600, false)

    fun dp(v: Number) = (v.toFloat() * context.resources.displayMetrics.density).toInt()

    fun lp(w: Int, h: Int, weight: Float = 0f, left: Int = 0, top: Int = 0, right: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { setMargins(dp(left), dp(top), dp(right), dp(bottom)) }

    fun flat(color: Int, radius: Int, line: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat(); line?.let { setStroke(dp(1), it) }
    }

    fun surface(radius: Int = 22) = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Tone.TOP, Tone.BOTTOM)).apply {
        cornerRadius = dp(radius).toFloat(); setStroke(dp(1), Tone.LINE)
    }

    fun glow(radius: Int) = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Tone.ICE, Tone.SKY, Tone.INDIGO))
        .apply { cornerRadius = dp(radius).toFloat() }

    /** A dotted line along the bottom, for text that can be changed in place. */
    fun dotted(color: Int): Drawable = object : Drawable() {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color; style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND
            strokeWidth = dp(1) * 1.5f; pathEffect = android.graphics.DashPathEffect(floatArrayOf(0.1f, dp(4).toFloat()), 0f)
        }
        override fun draw(c: android.graphics.Canvas) {
            val y = bounds.bottom - paint.strokeWidth
            c.drawLine(bounds.left + paint.strokeWidth, y, bounds.right.toFloat(), y, paint)
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(filter: android.graphics.ColorFilter?) { paint.colorFilter = filter }
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    fun pressable(back: Drawable?, radius: Int, light: Boolean = false) =
        RippleDrawable(ColorStateList.valueOf(if (light) Color.argb(50, 10, 35, 80) else Tone.FILL_ON), back, flat(Color.WHITE, radius))

    fun text(s: CharSequence, size: Int = 14, color: Int = Tone.TEXT, strong: Boolean = false, lines: Int = 0) = TextView(context).apply {
        text = s; textSize = size.toFloat(); setTextColor(color)
        if (strong) { typeface = bold; letterSpacing = -0.015f }
        if (lines > 0) { maxLines = lines; ellipsize = TextUtils.TruncateAt.END }
    }

    fun icon(res: Int, size: Int = 18, color: Int = Tone.TEXT) = ImageView(context).apply {
        setImageResource(res); imageTintList = ColorStateList.valueOf(color)
        layoutParams = lp(dp(size), dp(size))
    }

    fun logo(size: Int = 28) = ImageView(context).apply {
        setImageResource(R.drawable.logo); layoutParams = lp(dp(size), dp(size))
        contentDescription = "OpenPhone"
    }

    enum class Kind { PLAIN, MIC, WHITE, BARE }

    /** A round button that is only an icon, so it always gets a spoken name. */
    fun round(res: Int, name: String, kind: Kind = Kind.PLAIN, size: Int = 36, onClick: () -> Unit) = ImageView(context).apply {
        setImageResource(res); contentDescription = name
        imageTintList = ColorStateList.valueOf(if (kind == Kind.WHITE) Tone.INK else Tone.TEXT)
        val r = size / 2
        background = pressable(
            when (kind) { Kind.PLAIN -> flat(Tone.FILL, r); Kind.MIC -> glow(r); Kind.WHITE -> flat(Color.WHITE, r); Kind.BARE -> null },
            r, kind == Kind.WHITE,
        )
        val p = dp((size - 18) / 2f); setPadding(p, p, p, p)
        layoutParams = lp(dp(size), dp(size), left = 6)
        setOnClickListener { onClick() }
    }

    fun button(s: String, primary: Boolean = false, height: Int = 44, onClick: () -> Unit) = text(s, 14, if (primary) Tone.INK else Tone.TEXT, true, 1).apply {
        gravity = Gravity.CENTER; minHeight = dp(height)
        setPadding(dp(18), 0, dp(18), 0)
        background = pressable(flat(if (primary) Color.WHITE else Tone.FILL, height / 2), height / 2, primary)
        layoutParams = lp(WRAP, WRAP)
        accessibilityDelegate = asButton
        setOnClickListener { onClick() }
    }

    val asButton = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = "android.widget.Button"
        }
    }

    fun row(vararg views: View) = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; views.forEach { addView(it) } }
    fun column(vararg views: View) = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; views.forEach { addView(it) } }
}

/** Status circle. The shape carries the meaning, not only the color. */
class StatusDot(context: Context, state: State) : View(context) {
    var state = state
        set(v) { field = v; invalidate() }
    enum class State { EMPTY, BUSY, OK, NEEDED, PICKED }
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val turn = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 900; repeatCount = ValueAnimator.INFINITE; interpolator = null; addUpdateListener { invalidate() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (state == State.BUSY) turn.start() }
    override fun onDetachedFromWindow() { turn.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val r = minOf(cx, cy) - d
        fun ring(color: Int, w: Float) { paint.style = Paint.Style.STROKE; paint.strokeWidth = w * d; paint.color = color }
        when (state) {
            State.EMPTY -> { ring(Tone.OUTLINE, 1.5f); c.drawCircle(cx, cy, r, paint) }
            State.PICKED -> { ring(Color.WHITE, 6f); c.drawCircle(cx, cy, r - 2.5f * d, paint) }
            State.BUSY -> {
                ring(Tone.FILL_ON, 2f); c.drawCircle(cx, cy, r, paint)
                ring(Color.WHITE, 2f); c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), turn.animatedValue as Float, 100f, false, paint)
            }
            State.OK, State.NEEDED -> {
                paint.style = Paint.Style.FILL; paint.color = if (state == State.OK) Tone.OK else Tone.WARN
                c.drawCircle(cx, cy, r, paint)
                ring(Tone.INK, 2.2f)
                val u = r / 9f
                if (state == State.NEEDED) c.drawLine(cx - 4 * u, cy, cx + 4 * u, cy, paint)
                else c.drawPath(Path().apply { moveTo(cx - 4 * u, cy + u * 0.3f); lineTo(cx - u, cy + 3.2f * u); lineTo(cx + 4.2f * u, cy - 3 * u) }, paint)
            }
        }
    }
}

/** A switch. The row around it is the button. */
class Toggle(context: Context, on: Boolean) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var at = if (on) 1f else 0f
    var on = on
        set(v) {
            field = v
            ValueAnimator.ofFloat(at, if (v) 1f else 0f).apply { duration = 200; addUpdateListener { at = it.animatedValue as Float; invalidate() } }.start()
        }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((40 * d).toInt(), (24 * d).toInt())
    override fun onDraw(c: Canvas) {
        paint.color = if (on) Tone.ACCENT else Tone.OFF
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), height / 2f, height / 2f, paint)
        paint.color = Color.WHITE
        c.drawCircle(12 * d + at * 16 * d, height / 2f, 10 * d, paint)
    }
}

/** The mountain shape used for the voice and the sky. */
object Ridge {
    fun hash(n: Double): Double { val s = sin(n * 127.1) * 43758.5453; return s - floor(s) }
    private fun noise(x: Double): Double {
        val i = floor(x); val f = x - i; val u = f * f * (3 - 2 * f)
        return hash(i) * (1 - u) + hash(i + 1) * u
    }
    fun at(x: Double, seed: Double): Double {
        var value = 0.0; var size = 0.56; var rate = 1.0
        for (octave in 0 until 6) {
            value += size * (1 - abs(2 * noise(x * rate + seed + octave * 17) - 1))
            size *= 0.46; rate *= 2.07
        }
        return value
    }
}

/** A ridge that rises with the microphone level while listening. */
class WaveView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var level = 0f
    var target = 0f
    private val began = System.currentTimeMillis()

    override fun onDraw(c: Canvas) {
        level += (target - level) * 0.22f
        val time = (System.currentTimeMillis() - began).toDouble()
        val w = width / d; val h = height / d
        c.save(); c.scale(d, d)
        for ((color, pace, stretch) in listOf(Triple(Color.argb(90, 102, 215, 255), 1.7, 1.12), Triple(Color.argb(242, 255, 255, 255), 1.0, 0.85))) {
            val base = h - 1.5
            path.rewind(); path.moveTo(0f, base.toFloat())
            var x = 0.0
            while (x <= w) {
                val edge = sin(PI * x / w)
                val peak = Ridge.at(x / w * 4.5 + time / (900 * pace), 5 + pace * 9)
                path.lineTo(x.toFloat(), (base - edge * (2 + peak * (4 + level * 19) * (h / 26)) * stretch).toFloat())
                x += 2
            }
            path.lineTo(w, base.toFloat()); path.close()
            paint.color = color; c.drawPath(path, paint)
        }
        c.restore()
        postInvalidateOnAnimation()
    }
}
