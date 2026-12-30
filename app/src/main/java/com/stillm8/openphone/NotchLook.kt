package com.stillm8.openphone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View

/** What rests around the camera while nothing is going on. */
enum class NotchStyle(val title: String, val buttons: Boolean = false) {
    BUTTONS("Buttons", true), SKY("Sky", true), RING("Ring"), CIRCLE("Circle"), LINE("Line"), HIDDEN("Hidden")
}

/** What is left of the colors without any glow. */
val NAVY = Color.rgb(16, 28, 58)
val NAVY_LOW = Color.rgb(34, 54, 95)
val RIM = Color.rgb(74, 82, 98)

/** How brightly the bubble and what rests at the camera shine. */
enum class Glow(val title: String) {
    OFF("off"), SOFT("soft"), BRIGHT("bright");

    /** [color] as bright as this, down to [plain] without any. */
    fun shade(color: Int, plain: Int) = when (this) { OFF -> plain; BRIGHT -> color
        SOFT -> Color.rgb((Color.red(color) + Color.red(plain)) / 2, (Color.green(color) + Color.green(plain)) / 2, (Color.blue(color) + Color.blue(plain)) / 2) }

    /** The logo for something that is always in view. */
    fun logo(context: Context): Drawable = context.getDrawable(if (this == OFF) R.drawable.logo_calm else R.drawable.logo)!!.mutate().also {
        if (this == SOFT) it.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0.8f); postConcat(ColorMatrix().apply { setScale(0.72f, 0.72f, 0.76f, 1f) }) })
    }
}

/** Draws a style, without its buttons. [d] is pixels per dp, and [hangs] is true when it touches the top of the screen.
 * [guide] draws a dotted outline where there is nothing to see, so that it can be found and fitted. */
class NotchLook(private val style: NotchStyle, private val d: Float, private val hangs: Boolean, private val glow: Glow = Glow.BRIGHT, private val guide: Boolean = false) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun draw(c: Canvas) {
        val b = RectF(bounds)
        when (style) {
            NotchStyle.BUTTONS, NotchStyle.SKY -> {
                val low = minOf(16 * d, b.height() / 2); val top = if (hangs) 0f else low
                path.rewind(); path.addRoundRect(b, floatArrayOf(top, top, top, top, low, low, low, low), Path.Direction.CW)
                paint.style = Paint.Style.FILL; paint.color = Color.BLACK
                if (style == NotchStyle.SKY) paint.shader = LinearGradient(b.left, 0f, b.right, b.bottom, glow.shade(Tone.INDIGO, NAVY), glow.shade(Tone.SKY, NAVY_LOW), Shader.TileMode.CLAMP)
                c.drawPath(path, paint); paint.shader = null
            }
            NotchStyle.RING, NotchStyle.CIRCLE -> {
                val line = (if (glow == Glow.OFF) 1.2f else 2f) * d
                // The circle is whole, right around the lens. The ring reaches up to the edge.
                val hangs = hangs && style == NotchStyle.RING
                b.inset(line / 2, line / 2)
                if (hangs) b.top = -line
                val low = minOf(b.width(), b.height()) / 2; val top = if (hangs) 0f else low
                path.rewind(); path.addRoundRect(b, floatArrayOf(top, top, top, top, low, low, low, low), Path.Direction.CW)
                paint.style = Paint.Style.FILL; paint.color = Color.BLACK; c.drawPath(path, paint)
                paint.style = Paint.Style.STROKE; paint.strokeWidth = line
                paint.shader = LinearGradient(b.left, b.top, b.right, b.bottom, glow.shade(Tone.ICE, RIM), glow.shade(Tone.SKY, RIM), Shader.TileMode.CLAMP)
                c.drawPath(path, paint); paint.shader = null
            }
            NotchStyle.LINE -> {
                paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
                val y = b.bottom - 3.5f * d; val from = b.left + 6 * d; val to = b.right - 6 * d
                if (glow != Glow.OFF) { paint.color = Tone.SKY; paint.alpha = if (glow == Glow.SOFT) 45 else 90; paint.strokeWidth = 6 * d; c.drawLine(from, y, to, y, paint) }
                paint.color = Color.argb(when (glow) { Glow.OFF -> 130; Glow.SOFT -> 190; Glow.BRIGHT -> 255 }, 255, 255, 255); paint.strokeWidth = 2.5f * d; c.drawLine(from, y, to, y, paint)
            }
            NotchStyle.HIDDEN -> if (guide) {
                val line = 1.5f * d; val low = minOf(14 * d, b.height() / 2)
                b.inset(line, line)
                paint.style = Paint.Style.STROKE; paint.strokeWidth = line; paint.strokeCap = Paint.Cap.BUTT
                // Dark under white, so that it can be seen on any wallpaper.
                paint.color = Color.argb(110, 0, 0, 0); c.drawRoundRect(b, low, low, paint)
                paint.color = Color.WHITE; paint.pathEffect = DashPathEffect(floatArrayOf(4 * d, 3.5f * d), 0f)
                c.drawRoundRect(b, low, low, paint); paint.pathEffect = null
            }
        }
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** A small picture of one style, to choose from. */
@SuppressLint("ViewConstructor")
class NotchTile(context: Context, private val style: NotchStyle, private val on: Boolean, private val glow: Glow = Glow.BRIGHT) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val r = 12 * d
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, 0f, 0f, h, Color.rgb(74, 124, 196), Color.rgb(30, 52, 104), Shader.TileMode.CLAMP)
        c.drawRoundRect(0f, 0f, w, h, r, r, paint); paint.shader = null
        val half = (if (style.buttons) 23 else 13) * d; val low = 23 * d
        NotchLook(style, d * 0.75f, true, glow, guide = true).apply {
            if (style == NotchStyle.CIRCLE) setBounds((w / 2 - 9 * d).toInt(), d.toInt(), (w / 2 + 9 * d).toInt(), (19 * d).toInt())
            else setBounds((w / 2 - half).toInt(), 0, (w / 2 + half).toInt(), low.toInt())
        }.draw(c)
        if (style.buttons) {
            paint.color = Color.WHITE
            c.drawCircle(w / 2 - 15 * d, 11 * d, 3 * d, paint); c.drawCircle(w / 2 + 15 * d, 11 * d, 3 * d, paint)
        }
        paint.color = Color.BLACK; c.drawCircle(w / 2, 10 * d, 6 * d, paint)
        paint.color = Color.rgb(38, 48, 72); c.drawCircle(w / 2, 10 * d, 2.5f * d, paint)
        if (on) {
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 2 * d; paint.color = Tone.ICE
            c.drawRoundRect(d, d, w - d, h - d, r - d, r - d, paint)
        }
    }
}
