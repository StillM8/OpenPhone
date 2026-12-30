package com.stillm8.openphone

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

/** Plays a [Motion] in small, over and over: the pill comes, stays a moment and goes. */
class MiniPill(private val d: Float) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val at = RectF()
    private val clip = Path()

    fun place(area: RectF, low: Boolean): RectF {
        val w = area.width() * 0.74f; val h = area.width() * 0.2f; val x = area.centerX() - w / 2
        val y = if (low) area.bottom - h - area.width() * 0.09f else area.top + area.width() * 0.2f
        return RectF(x, y, x + w, y + h)
    }

    /** [time] runs through one round of [ROUND] milliseconds. */
    fun draw(c: Canvas, area: RectF, corner: Float, motion: Motion, low: Boolean, time: Long) {
        val goes = ROUND - 700L
        val opens = (motion.opens * 1.25f).coerceAtLeast(1f); val closes = (motion.closes * 1.25f).coerceAtLeast(1f)
        val opening = time < goes
        val part = (if (opening) time / opens else (time - goes) / closes).coerceIn(0f, 1f)
        if (!opening && part >= 1f) return
        val open = if (opening) part else 1 - part
        val to = place(area, low)
        c.save()
        clip.rewind(); clip.addRoundRect(area, corner, corner, Path.Direction.CW); c.clipPath(clip)
        if (motion == Motion.LIQUID) {
            // Soft at both ends, as the real one is.
            val p = open * open * (3 - 2 * open)
            val r = area.width() * 0.055f; val cy = area.top + area.width() * 0.09f
            val down = Notch.down(p); val wide = p * p
            fun mix(a: Float, b: Float, q: Float) = a + (b - a) * q
            at.set(mix(area.centerX() - r, to.left, wide), mix(cy - r, to.top, down), mix(area.centerX() + r, to.right, wide), mix(cy - r, to.top, down) + mix(2 * r, to.height(), p))
            val left = Notch.left(p)
            paint.shader = null; paint.color = Color.rgb(8, 14, 32)
            if (left > 0f) {
                c.drawCircle(area.centerX(), cy, r * left, paint)
                val thin = r * (2 * left - 1)
                if (thin > 0) c.drawRect(area.centerX() - thin, cy, area.centerX() + thin, at.centerY(), paint)
            }
            pill(c, at, ((p - 0.6f) / 0.4f).coerceIn(0f, 1f))
        } else {
            val away = if (low) area.bottom - to.top else area.top - to.bottom
            c.translate(0f, away * if (opening) motion.away(part) else motion.leaves(part))
            c.rotate(motion.lean(part) * 2, to.centerX(), to.centerY())
            motion.size(open).let { c.scale(it, it, to.centerX(), if (low) to.bottom else to.top) }
            val layer = c.saveLayerAlpha(area.left - area.width(), area.top - area.height(), area.right + area.width(), area.bottom + area.height(), (255 * motion.seen(open)).toInt())
            pill(c, to, 1f)
            c.restoreToCount(layer)
        }
        c.restore()
    }

    fun pill(c: Canvas, r: RectF, words: Float) {
        val round = minOf(r.width(), r.height()) / 2
        paint.style = Paint.Style.FILL
        paint.color = Color.BLACK; paint.shader = LinearGradient(0f, r.top, 0f, r.bottom, Color.rgb(12, 22, 50), Color.rgb(24, 44, 92), Shader.TileMode.CLAMP)
        c.drawRoundRect(r, round, round, paint); paint.shader = null
        paint.style = Paint.Style.STROKE; paint.strokeWidth = d; paint.color = Color.argb(90, 124, 196, 255); c.drawRoundRect(r, round, round, paint)
        paint.style = Paint.Style.FILL
        if (words <= 0f) return
        val a = (255 * words).toInt(); val u = r.height()
        paint.color = Tone.SKY; paint.alpha = a; c.drawRoundRect(r.left + u * 0.24f, r.top + u * 0.24f, r.left + u * 0.76f, r.bottom - u * 0.24f, u * 0.16f, u * 0.16f, paint)
        paint.color = Color.WHITE; paint.alpha = a * 3 / 4
        c.drawRoundRect(r.left + u * 1f, r.centerY() - u * 0.07f, r.right - u * 1.15f, r.centerY() + u * 0.07f, u * 0.07f, u * 0.07f, paint)
        paint.alpha = a; c.drawCircle(r.right - u * 0.5f, r.centerY(), u * 0.27f, paint)
    }

    companion object { const val ROUND = 3600L }
}

/** One motion to choose, playing by itself. */
@SuppressLint("ViewConstructor")
class MotionTile(context: Context, private val motion: Motion, private val low: Boolean, private val on: Boolean) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pill = MiniPill(d)
    private val area = RectF()

    override fun onDraw(c: Canvas) {
        val round = 18 * d
        area.set(d, d, width - d, height - d)
        paint.style = Paint.Style.FILL
        paint.color = Color.BLACK; paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), if (on) Color.rgb(40, 96, 190) else Color.rgb(26, 48, 98), Color.rgb(14, 26, 60), Shader.TileMode.CLAMP)
        c.drawRoundRect(area, round, round, paint); paint.shader = null
        if (!low) { paint.color = Color.rgb(4, 8, 20); c.drawCircle(area.centerX(), area.top + area.width() * 0.09f, area.width() * 0.045f, paint) }
        pill.draw(c, area, round, motion, low, SystemClock.uptimeMillis() % MiniPill.ROUND)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = (if (on) 2 else 1) * d; paint.color = if (on) Tone.ICE else Tone.LINE
        c.drawRoundRect(area, round, round, paint)
        postInvalidateOnAnimation()
    }
}

/**
 * The phone in small, showing how OpenPhone is set up: what sits at the camera, whether the bubble is there, and where and how
 * the pill comes. The pill can be dragged to the top or the bottom, which is the setting.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class PhoneView(context: Context, private val config: Config, private val onMoved: () -> Unit, private val onNotch: () -> Unit, private val onPill: () -> Unit) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pill = MiniPill(d)
    private val body = RectF()
    private var began = SystemClock.uptimeMillis()
    /** While a finger holds the pill, or it glides to its place: how far down it is, 0 to 1. */
    private var held: Float? = null
    private var downY = 0f
    private var moved = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    init { tell() }

    private fun tell() {
        contentDescription = "Opens at the ${if (config.low) "bottom" else "top"}. Drag, or double tap to change how it moves"
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val high = h - 12 * d; val wide = minOf(high * 0.52f, w - 12 * d)
        body.set(w / 2f - wide / 2, 6 * d, w / 2f + wide / 2, 6 * d + high)
    }

    private fun between(part: Float): RectF {
        val a = pill.place(body, false); val b = pill.place(body, true)
        return RectF(a).apply { offset(0f, (b.top - a.top) * part) }
    }

    override fun onDraw(c: Canvas) {
        val round = body.width() * 0.15f; val u = body.width()
        // A soft light behind it, breathing slowly.
        val breath = (0.5 + 0.5 * sin(SystemClock.uptimeMillis() / 1900.0)).toFloat()
        paint.style = Paint.Style.FILL
        paint.color = Color.BLACK; paint.shader = RadialGradient(width / 2f, height * 0.5f, minOf(width, height) * 0.5f, Color.argb((if (config.glow == Glow.OFF) 34f else 46 + 26 * breath).toInt(), 80, 170, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.color = Color.BLACK; paint.shader = LinearGradient(0f, body.top, 0f, body.bottom, intArrayOf(Color.rgb(20, 40, 92), Color.rgb(38, 92, 176), Color.rgb(92, 160, 222)), floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(body, round, round, paint); paint.shader = null
        hills(c, round)
        // Whatever sits at the camera.
        val style = if (config.notch) config.notchStyle else NotchStyle.HIDDEN
        val hole = u * 0.045f; val cy = body.top + u * 0.09f
        val halfW = if (style.buttons) u * 0.2f else u * 0.075f
        c.save(); c.clipRect(body)
        NotchLook(style, d * 0.6f, style != NotchStyle.CIRCLE, config.glow).apply {
            if (style == NotchStyle.CIRCLE) setBounds((body.centerX() - u * 0.07f).toInt(), (cy - u * 0.07f).toInt(), (body.centerX() + u * 0.07f).toInt(), (cy + u * 0.07f).toInt())
            else setBounds((body.centerX() - halfW).toInt(), body.top.toInt(), (body.centerX() + halfW).toInt(), (cy + u * 0.07f).toInt())
        }.draw(c)
        c.restore()
        paint.style = Paint.Style.FILL; paint.color = Color.rgb(4, 8, 20); c.drawCircle(body.centerX(), cy, hole, paint)
        if (!config.hideBubble) {
            val s = u * 0.15f; val x = if (config.anchorRight) body.right - s * 1.15f else body.left + s * 0.15f; val y = body.top + body.height() * config.anchorY.coerceIn(0.25f, 0.7f)
            paint.color = Color.BLACK; paint.shader = if (config.glow == Glow.OFF) LinearGradient(x, y, x + s, y + s, Color.rgb(74, 98, 146), Color.rgb(34, 50, 86), Shader.TileMode.CLAMP) else LinearGradient(x, y, x + s, y + s, Tone.ICE, Tone.INDIGO, Shader.TileMode.CLAMP)
            c.drawRoundRect(x, y, x + s, y + s, s * 0.3f, s * 0.3f, paint); paint.shader = null
        }
        val h = held
        if (h != null) pill.pill(c, between(h), 1f)
        else pill.draw(c, body, round, if (config.low) config.motionBottom else config.motionTop, config.low, (SystemClock.uptimeMillis() - began) % MiniPill.ROUND)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 2.5f * d; paint.color = Color.argb(150, 190, 220, 255)
        c.drawRoundRect(body, round, round, paint)
        postInvalidateOnAnimation()
    }

    private val hill = Path()
    private fun hills(c: Canvas, round: Float) {
        c.save(); hill.rewind(); hill.addRoundRect(body, round, round, Path.Direction.CW); c.clipPath(hill)
        for ((i, color) in listOf(Color.argb(110, 40, 84, 160), Color.argb(200, 18, 44, 104)).withIndex()) {
            hill.rewind(); hill.moveTo(body.left, body.bottom)
            var x = body.left
            while (x <= body.right + 4) { hill.lineTo(x, body.bottom - body.height() * (0.1f - 0.03f * i + 0.2f * Ridge.at((x - body.left) / body.width() * 2.2, 3.0 + i * 11).toFloat())); x += 4 }
            hill.lineTo(body.right, body.bottom); hill.close()
            paint.style = Paint.Style.FILL; paint.color = color; c.drawPath(hill, paint)
        }
        c.restore()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!body.contains(e.x, e.y)) return false
                parent.requestDisallowInterceptTouchEvent(true)
                downY = e.y; moved = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!moved && abs(e.y - downY) > slop) { moved = true; performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                if (moved) {
                    val a = pill.place(body, false).centerY(); val b = pill.place(body, true).centerY()
                    held = ((e.y - a) / (b - a)).coerceIn(-0.05f, 1.05f)
                }
            }
            MotionEvent.ACTION_UP -> if (!moved) { if (e.y < body.top + body.height() * 0.2f) onNotch() else performClick() } else settle()
            MotionEvent.ACTION_CANCEL -> if (moved) settle()
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); onPill(); return true }

    /** The pill glides to the nearer end, and that is where it opens from now on. */
    private fun settle() {
        val from = held ?: return
        val low = from > 0.5f
        val change = low != config.low
        config.low = low; tell()
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        ValueAnimator.ofFloat(from, if (low) 1f else 0f).apply {
            duration = 420; interpolator = android.view.animation.OvershootInterpolator(1.4f)
            addUpdateListener { held = it.animatedValue as Float }
            start()
        }
        // It rests there a moment and then shows how it comes and goes.
        postDelayed({ held = null; began = SystemClock.uptimeMillis() - 900 }, 700)
        if (change) onMoved()
    }
}

/** A ridge to climb: the further up, the longer the AI thinks. The climber is dragged from quick to deep. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class ClimbView(context: Context, private val levels: List<String>, picked: String, private val onPick: (String) -> Unit) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var index = levels.indexOf(picked).coerceAtLeast(0)
    private var at = spot(index)
    private var run: ValueAnimator? = null

    init { tell() }
    private fun tell() { contentDescription = "Thinking, ${Thinking.name(levels[index])}" }
    private fun spot(i: Int) = if (levels.size < 2) 0.5f else 0.06f + 0.88f * i / (levels.size - 1)

    /** The height of the ridge, 0 to 1. It gets higher and steeper towards the end. */
    private fun high(x: Float) = (0.2f + 0.5f * x + (0.24f + 0.2f * x) * (Ridge.at(x * 6.4, 21.0).toFloat() - 0.55f)).coerceIn(0.06f, 1f)

    private fun ridge(to: Float) {
        val base = height - 2 * d; val room = height - 26 * d
        path.rewind(); path.moveTo(0f, height.toFloat())
        var x = 0f
        while (x <= to) { path.lineTo(x, base - room * high(x / width)); x += 2 * d }
        path.lineTo(to, base - room * high(to / width)); path.lineTo(to, height.toFloat()); path.close()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val x = w * at
        paint.style = Paint.Style.FILL
        ridge(w); paint.shader = null; paint.color = Color.argb(58, 150, 195, 255); c.drawPath(path, paint)
        ridge(x)
        paint.color = Color.BLACK; paint.shader = LinearGradient(0f, 0f, w, 0f, Tone.ICE, Tone.INDIGO, Shader.TileMode.CLAMP); c.drawPath(path, paint); paint.shader = null
        // Where one can stop.
        for (i in levels.indices) { val p = spot(i); paint.color = Color.argb(if (p <= at) 0 else 130, 255, 255, 255); c.drawCircle(w * p, height - 2 * d - (height - 26 * d) * high(p), 2 * d, paint) }
        val y = height - 2 * d - (height - 26 * d) * high(at)
        paint.color = Color.BLACK; paint.shader = RadialGradient(x, y, 26 * d, Color.argb(150, 124, 210, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP); c.drawCircle(x, y, 26 * d, paint); paint.shader = null
        paint.color = Color.WHITE; c.drawCircle(x, y, 9 * d, paint)
        paint.color = Tone.ACCENT; c.drawCircle(x, y, 4 * d, paint)
    }

    private fun pick(i: Int) {
        if (i == index) return
        index = i; tell(); performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); onPick(levels[i])
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) { parent.requestDisallowInterceptTouchEvent(true); run?.cancel() }
                at = (e.x / width).coerceIn(spot(0), spot(levels.size - 1)); invalidate()
                pick(levels.indices.minByOrNull { abs(spot(it) - at) } ?: 0)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> glide()
        }
        return true
    }

    private fun glide() {
        run = ValueAnimator.ofFloat(at, spot(index)).apply { duration = 320; interpolator = android.view.animation.OvershootInterpolator(1.6f); addUpdateListener { at = it.animatedValue as Float; invalidate() }; start() }
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.SeekBar"
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD); info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }
    override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean {
        val by = when (action) { AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 1; AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -1; else -> return super.performAccessibilityAction(action, args) }
        pick((index + by).coerceIn(levels.indices)); glide(); return true
    }
}

/** Small moving pictures for the tiles, each saying something about the setting behind it. */
@SuppressLint("ViewConstructor")
class Glyph(context: Context, private val kind: Kind, private val count: Int = 0, private val on: Boolean = true) : View(context) {
    /** Voice waves, a shield that closes when it asks about everything, a star for each memory, steps already taken, a path that is drawn again and again, and things that hang together. */
    enum class Kind { VOICE, GUARD, MEMORY, TRAIL, SKILL, LINK }
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val path = Path()

    override fun onDraw(c: Canvas) {
        val t = SystemClock.uptimeMillis() / 1000.0; val h = height.toFloat(); val w = width.toFloat()
        val tint = if (on) Tone.ICE else Tone.OFF
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 3 * d; paint.color = tint
        when (kind) {
            Kind.VOICE -> for (i in 0 until 9) {
                val a = if (on) (0.18 + 0.32 * (0.5 + 0.5 * sin(t * 2.6 + i * 0.75)) * (1 - abs(i - 4) / 6.0)).toFloat() else 0.05f
                val x = 3 * d + i * 7 * d
                paint.color = if (on) Color.rgb(102 - i * 6, 215 - i * 8, 255) else tint
                c.drawLine(x, h / 2 - h * a, x, h / 2 + h * a, paint)
            }
            Kind.GUARD -> {
                val s = h * 0.46f; val cx = s + 2 * d; val cy = h / 2
                path.rewind(); path.moveTo(cx, cy - s); path.cubicTo(cx + s * 0.4f, cy - s * 0.7f, cx + s * 0.7f, cy - s * 0.65f, cx + s * 0.8f, cy - s * 0.62f)
                path.cubicTo(cx + s * 0.85f, cy + s * 0.25f, cx + s * 0.4f, cy + s * 0.75f, cx, cy + s); path.cubicTo(cx - s * 0.4f, cy + s * 0.75f, cx - s * 0.85f, cy + s * 0.25f, cx - s * 0.8f, cy - s * 0.62f)
                path.cubicTo(cx - s * 0.7f, cy - s * 0.65f, cx - s * 0.4f, cy - s * 0.7f, cx, cy - s); path.close()
                paint.style = Paint.Style.FILL; paint.color = Color.BLACK; paint.shader = LinearGradient(0f, cy - s, 0f, cy + s, Color.argb(120, 102, 215, 255), Color.argb(if (count > 0) 200 else 30, 56, 68, 223), Shader.TileMode.CLAMP); c.drawPath(path, paint); paint.shader = null
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 2 * d; paint.color = tint; c.drawPath(path, paint)
                val beat = (0.8 + 0.2 * sin(t * 1.6)).toFloat()
                paint.style = Paint.Style.FILL; paint.color = Color.WHITE; c.drawCircle(cx, cy - s * 0.05f, s * 0.2f * beat, paint)
            }
            Kind.MEMORY -> {
                val n = count.coerceIn(0, 12)
                var lx = 0f; var ly = 0f
                for (i in 0 until maxOf(n, 5)) {
                    val x = (0.06 + 0.88 * Ridge.hash(i * 3.7 + 1)).toFloat() * w * 0.8f; val y = (0.12 + 0.76 * Ridge.hash(i * 5.3 + 2)).toFloat() * h
                    if (i in 1 until n) { paint.strokeWidth = d; paint.color = Color.argb(90, 150, 210, 255); c.drawLine(lx, ly, x, y, paint) }
                    paint.style = Paint.Style.FILL
                    val glow = (0.6 + 0.4 * sin(t * 1.4 + i * 1.9)).toFloat()
                    paint.color = if (i < n && on) Color.argb((255 * glow).toInt(), 190, 235, 255) else Color.argb(60, 170, 200, 240)
                    c.drawCircle(x, y, (if (i < n && on) 3f else 1.6f) * d, paint); paint.style = Paint.Style.STROKE
                    lx = x; ly = y
                }
            }
            Kind.SKILL -> {
                // Once found, the way is walked in one go.
                val go = ((t * 0.45) % 1.0).toFloat()
                fun x(p: Float) = 6 * d + p * w * 0.8f
                fun y(p: Float) = h * (0.5f - 0.32f * sin(p * 9.0).toFloat() * (1 - p * 0.35f))
                path.rewind(); path.moveTo(x(0f), y(0f)); for (i in 1..40) path.lineTo(x(i / 40f), y(i / 40f))
                paint.strokeWidth = 2 * d; paint.color = Color.argb(70, 170, 200, 240); c.drawPath(path, paint)
                if (on && count > 0) {
                    path.rewind(); path.moveTo(x(0f), y(0f)); for (i in 1..(40 * go).toInt()) path.lineTo(x(i / 40f), y(i / 40f))
                    paint.strokeWidth = 3 * d; paint.color = tint; c.drawPath(path, paint)
                    paint.style = Paint.Style.FILL; paint.color = Color.WHITE; c.drawCircle(x(go), y(go), 4 * d, paint)
                }
                paint.style = Paint.Style.FILL; paint.color = tint; c.drawCircle(x(0f), y(0f), 4 * d, paint); c.drawCircle(x(1f), y(1f), 4 * d, paint)
            }
            Kind.LINK -> {
                // A light goes from the middle to each thing that is connected.
                val cx = w * 0.4f; val n = 6; val r = h * 0.4f
                for (i in 0 until n) {
                    val lit = i < count
                    val x = cx + (i - (n - 1) / 2f) * w * 0.145f; val y = if (i % 2 == 0) h / 2 - r else h / 2 + r
                    paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.5f * d; paint.color = if (lit) Color.argb(120, 102, 215, 255) else Color.argb(45, 170, 200, 240)
                    c.drawLine(cx, h / 2, x, y, paint)
                    paint.style = Paint.Style.FILL
                    val go = ((t * 0.5 + i * 0.37) % 1.0).toFloat()
                    if (lit) { paint.color = Color.WHITE; c.drawCircle(cx + (x - cx) * go, h / 2 + (y - h / 2) * go, 1.8f * d, paint) }
                    paint.color = if (lit) tint else Color.argb(90, 170, 200, 240); c.drawCircle(x, y, (if (lit) 3.6f else 2.4f) * d, paint)
                }
                paint.color = if (count > 0) Color.WHITE else tint; c.drawCircle(cx, h / 2, 5 * d, paint)
            }
            Kind.TRAIL -> {
                paint.style = Paint.Style.FILL
                val n = 8; val walk = (t * 1.3) % (n + 3)
                for (i in 0 until n) {
                    val x = 4 * d + i * w * 0.72f / n; val y = h * (0.72f - 0.5f * i / n) + (sin(i * 1.3) * 4 * d).toFloat()
                    val lit = i < count.coerceAtMost(n)
                    val near = (1 - abs(walk - i) / 1.5).coerceIn(0.0, 1.0).toFloat()
                    paint.color = if (lit) Tone.ICE else Color.argb(60, 170, 200, 240)
                    c.drawCircle(x, y, (2.2f + if (lit) 2.2f * near else 0f) * d, paint)
                }
            }
        }
        postInvalidateOnAnimation()
    }
}

/** A small phone with the place lit up that one of the ways to open is at. */
@SuppressLint("ViewConstructor")
class DoorView(context: Context, private val door: Door, on: Boolean) : View(context) {
    enum class Door { BUBBLE, NOTCH, NOTE, ASSISTANT, PANEL, BAR }
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lit = if (on) 1f else 0f
    /** The light goes on or off softly. */
    fun light(on: Boolean) = ValueAnimator.ofFloat(lit, if (on) 1f else 0f).apply { duration = 320; addUpdateListener { lit = it.animatedValue as Float; invalidate() } }.start()

    override fun onDraw(c: Canvas) {
        val h = height.toFloat(); val w = h * 0.56f
        val b = RectF(d, d, w - d, h - d); val r = 7 * d
        paint.style = Paint.Style.FILL; paint.shader = null; paint.color = Color.argb((50 + 60 * lit).toInt(), 90, 150, 240); c.drawRoundRect(b, r, r, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.5f * d; paint.color = Color.argb((110 + 120 * lit).toInt(), 190, 225, 255); c.drawRoundRect(b, r, r, paint)
        paint.style = Paint.Style.FILL
        val s = when (door) {
            Door.BUBBLE -> RectF(b.right - w * 0.32f, h * 0.42f, b.right - w * 0.06f, h * 0.42f + w * 0.26f)
            Door.NOTCH -> RectF(w * 0.36f, d * 3, w * 0.64f, d * 3 + w * 0.16f)
            Door.NOTE -> RectF(w * 0.14f, h * 0.16f, w * 0.86f, h * 0.3f)
            Door.ASSISTANT -> RectF(w * 0.3f, h - 6 * d, w * 0.7f, h - 3.5f * d)
            Door.PANEL -> RectF(w * 0.16f, h * 0.14f, w * 0.46f, h * 0.14f + w * 0.3f)
            Door.BAR -> RectF(w * 0.14f, h * 0.6f, w * 0.86f, h * 0.74f)
        }
        if (lit > 0f) {
            val far = hypot(s.width(), s.height()) * 0.9f
            paint.color = Color.BLACK; paint.shader = RadialGradient(s.centerX(), s.centerY(), far, Color.argb((150 * lit).toInt(), 102, 215, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP); c.drawCircle(s.centerX(), s.centerY(), far, paint); paint.shader = null
        }
        paint.color = Color.argb((90 + 165 * lit).toInt(), 235, 248, 255); val k = minOf(s.width(), s.height()) * 0.4f; c.drawRoundRect(s, k, k, paint)
    }
}

/** The line that joins what was done, with a light at each task. */
@SuppressLint("ViewConstructor")
class Rail(context: Context, private val first: Boolean, private val last: Boolean) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val x = 7 * d; val y = 13 * d
        paint.color = Color.argb(80, 150, 205, 255); paint.strokeWidth = 1.5f * d
        c.drawLine(x, if (first) y else 0f, x, if (last) y else height.toFloat(), paint)
        if (first) { paint.shader = RadialGradient(x, y, 7 * d, Color.argb(170, 102, 215, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP); c.drawCircle(x, y, 7 * d, paint); paint.shader = null }
        paint.color = if (first) Color.WHITE else Tone.ICE; c.drawCircle(x, y, (if (first) 4 else 3) * d, paint)
    }
}
