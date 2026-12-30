package com.stillm8.openphone

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.hypot

/**
 * The top of this phone, enlarged, with its camera and the shape around it. The dots change the size, the shape itself moves.
 * [onChange] is called while the finger moves, so the real one at the top of the screen follows along.
 */
@SuppressLint("ViewConstructor")
class NotchFitView(context: Context, private val config: Config, private val place: Notch.Place, private val onChange: () -> Unit) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val logo get() = config.glow.logo(context)
    private val outline = Notch.outline(context)
    private val mic = context.getDrawable(R.drawable.ic_mic)!!.mutate().apply { setTint(Color.WHITE) }
    private val guide = DashPathEffect(floatArrayOf(4 * d, 4 * d), 0f)

    /** The top of the screen as it is now, with its clock and icons, once there is a picture of it. */
    var real: Bitmap? = null
        set(v) { field = v; under = v?.let(::below) ?: NONE; invalidate() }
    private var under = NONE

    /** The color right below the bar, so the picture has no edge there. */
    private fun below(b: Bitmap): Int {
        val y = b.height - 1; val some = (0 until 16).map { b.getPixel((it * b.width / 16 + 3).coerceAtMost(b.width - 1), y) }
        return Color.rgb(some.sumOf { Color.red(it) } / 16, some.sumOf { Color.green(it) } / 16, some.sumOf { Color.blue(it) } / 16)
    }

    private var zoom = 0f
    private var held: Notch.Part? = null
    private var from = Notch.Fitting()
    private var downX = 0f
    private var downY = 0f
    private var centered = false
    private var zooming: ValueAnimator? = null

    init {
        contentDescription = "The shape around your notch. Use the actions menu to change its size and place."
        isFocusable = true
    }

    private fun shape() = place.shape(config.fitting, d)

    private fun wantedZoom(): Float {
        val s = shape()
        return minOf(2.6f, width * 0.8f / s.width, height * 0.7f / (s.top + s.height)).coerceAtLeast(width.toFloat() / place.screen)
    }

    /** The screen pixel at the left edge of this view. It keeps the camera in the middle until the edge of the phone is reached. */
    private fun origin(): Float {
        val seen = width / zoom
        return (place.hole.centerX() - seen / 2).coerceIn(0f, maxOf(0f, place.screen - seen))
    }

    /** The shape in this view's own coordinates. */
    private fun box(): RectF {
        val s = shape().of(config.notchStyle, d); val o = origin()
        return RectF((s.left - o) * zoom, s.top * zoom, (s.left + s.width - o) * zoom, (s.top + s.height) * zoom)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { zoom = wantedZoom() }

    /** Shows settings that were changed elsewhere, such as by Reset. */
    fun refit() {
        zooming?.cancel()
        zooming = ValueAnimator.ofFloat(zoom, wantedZoom()).apply {
            duration = 220; addUpdateListener { zoom = it.animatedValue as Float; invalidate() }; start()
        }
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        if (zoom == 0f) return
        val w = width.toFloat(); val h = height.toFloat(); val r = 22 * d
        c.save()
        path.rewind(); path.addRoundRect(RectF(0f, 0f, w, h), r, r, Path.Direction.CW); c.clipPath(path)
        val strip = real?.let { it.height * zoom * place.screen / it.width }
        paint.shader = if (strip == null) LinearGradient(0f, 0f, 0f, h, Color.rgb(74, 124, 196), Color.rgb(30, 52, 104), Shader.TileMode.CLAMP)
            else LinearGradient(0f, strip, 0f, h, under, Color.rgb(16, 28, 58), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, paint); paint.shader = null
        statusBar(c)
        val b = box()
        if (held == Notch.Part.ALL && centered) {
            paint.color = Tone.ICE; paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.5f * d; paint.pathEffect = guide
            c.drawLine(b.centerX(), b.bottom, b.centerX(), h, paint); paint.pathEffect = null; paint.style = Paint.Style.FILL
        }
        // The same look that Overlay draws. Hidden, the outline still shows where it opens.
        val style = config.notchStyle
        if (style == NotchStyle.HIDDEN) {
            val low = minOf(16 * d, b.height() / 2)
            paint.color = Tone.FILL_ON; c.drawRoundRect(b, low, low, paint)
            paint.color = Color.WHITE; paint.style = Paint.Style.STROKE; paint.strokeWidth = 2 * d; paint.pathEffect = guide
            c.drawRoundRect(RectF(b).apply { inset(d, d) }, low, low, paint); paint.pathEffect = null; paint.style = Paint.Style.FILL
        } else NotchLook(style, d * zoom, b.top == 0f, config.glow).apply { setBounds(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt()) }.draw(c)
        val side = Notch.SIDE * d * zoom
        fun end(x: Float, size: Float, i: android.graphics.drawable.Drawable) {
            val half = size * d * zoom / 2; val y = b.centerY()
            i.setBounds((x - half).toInt(), (y - half).toInt(), (x + half).toInt(), (y + half).toInt()); i.draw(c)
        }
        if (style.buttons) { end(b.left + side / 2, 19f, logo); end(b.right - side / 2, 17f, mic) }
        camera(c)
        for (p in DOTS) {
            val (x, y) = dot(b, p); val big = if (held == p) 12 * d else 9 * d
            paint.color = Color.WHITE; c.drawCircle(x, y, big, paint)
            paint.color = Tone.SKY; c.drawCircle(x, y, big - 2.5f * d, paint)
        }
        c.restore()
    }

    /** Where the clock and the battery sit, to see whether the shape would cover them. */
    private fun statusBar(c: Canvas) {
        val o = origin()
        real?.let { b -> c.drawBitmap(b, null, RectF(-o * zoom, 0f, (place.screen - o) * zoom, b.height * zoom * place.screen / b.width), paint); return }
        val y = maxOf(place.hole.centerY().toFloat(), 14 * d) * zoom
        paint.color = Color.WHITE; paint.textSize = 14 * d * zoom; paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
        c.drawText(android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date()), (24 * d - o) * zoom, y + 5 * d * zoom, paint)
        val right = (place.screen - 24 * d - o) * zoom; val u = d * zoom
        c.drawRoundRect(right - 22 * u, y - 5.5f * u, right, y + 5.5f * u, 3 * u, 3 * u, paint)
        for (i in 0..3) c.drawRoundRect(right - (44 - i * 4.5f) * u, y + (2 - i * 2.4f) * u, right - (41 - i * 4.5f) * u, y + 5.5f * u, u, u, paint)
    }

    private fun camera(c: Canvas) {
        val o = origin(); val hole = place.hole
        if (hole.width() == 0) return
        if (outline != null) {
            // The phone says exactly how it is cut out.
            c.save(); c.scale(zoom, zoom); c.translate(-o, 0f)
            paint.color = Color.rgb(9, 11, 17); c.drawPath(outline, paint); c.restore()
            if (hole.width() > hole.height() * 1.6f) return
        }
        // A wide notch is drawn as it is; a hole is what phones report as a square around the lens.
        val x = (hole.centerX() - o) * zoom
        val lens = minOf(hole.width(), hole.height()) * 0.36f * zoom
        val y = (hole.bottom * zoom - lens * 1.25f)
        paint.color = Color.rgb(24, 28, 40); c.drawCircle(x, y, lens, paint)
        paint.color = Color.rgb(9, 11, 17); c.drawCircle(x, y, lens * 0.82f, paint)
        paint.color = Color.rgb(30, 42, 84); c.drawCircle(x, y, lens * 0.36f, paint)
    }

    private fun dot(b: RectF, p: Notch.Part) = when (p) {
        // At the edge of the phone the dot stays far enough inside to be held.
        Notch.Part.LEFT -> maxOf(b.left, 14 * d) to b.centerY()
        Notch.Part.RIGHT -> minOf(b.right, width - 14 * d) to b.centerY()
        Notch.Part.TOP -> b.centerX() to maxOf(b.top, 13 * d)
        else -> b.centerX() to maxOf(b.bottom, maxOf(b.top, 13 * d) + 26 * d)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val b = box()
                val near = DOTS
                    .map { p -> p to dot(b, p).let { (x, y) -> hypot(e.x - x, e.y - y) } }.minByOrNull { it.second }!!
                held = when {
                    near.second < 26 * d -> near.first
                    b.apply { inset(-8 * d, -8 * d) }.contains(e.x, e.y) -> Notch.Part.ALL
                    else -> return false // Lets the page scroll.
                }
                zooming?.cancel()
                parent.requestDisallowInterceptTouchEvent(true)
                downX = e.x; downY = e.y; from = config.fitting; centered = from.across == 0
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> held?.let { change(place.drag(it, from, (e.x - downX) / zoom / d, (e.y - downY) / zoom / d, d)) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { held = null; refit() }
        }
        return true
    }

    private fun change(new: Notch.Fitting) {
        if (new == config.fitting) return
        val now = new.across == 0
        if (held == Notch.Part.ALL && now && !centered) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        centered = now
        config.fitting = new
        invalidate(); onChange()
    }

    // For screen readers and switches, which can't drag.
    private val moves = listOf<Triple<String, Notch.Part, Pair<Int, Int>>>(
        Triple("Wider", Notch.Part.BOTH, 4 to 0), Triple("Narrower", Notch.Part.BOTH, -4 to 0),
        Triple("Taller", Notch.Part.BOTTOM, 0 to 2), Triple("Shorter", Notch.Part.BOTTOM, 0 to -2),
        Triple("Lower the top edge", Notch.Part.TOP, 0 to 2), Triple("Raise the top edge", Notch.Part.TOP, 0 to -2),
        Triple("Move left", Notch.Part.ALL, -4 to 0), Triple("Move right", Notch.Part.ALL, 4 to 0),
        Triple("Move down", Notch.Part.ALL, 0 to 4), Triple("Move up", Notch.Part.ALL, 0 to -4),
    )

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        moves.forEachIndexed { i, m -> info.addAction(AccessibilityNodeInfo.AccessibilityAction(ACTION + i, m.first)) }
    }

    override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean {
        val m = moves.getOrNull(action - ACTION) ?: return super.performAccessibilityAction(action, args)
        change(place.drag(m.second, config.fitting, m.third.first.toFloat(), m.third.second.toFloat(), d, snap = false)); refit()
        return true
    }

    private companion object { const val ACTION = 0x01000000; const val NONE = 0; val DOTS = listOf(Notch.Part.LEFT, Notch.Part.RIGHT, Notch.Part.TOP, Notch.Part.BOTTOM) }
}
