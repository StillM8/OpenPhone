package com.stillm8.openphone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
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
    BUTTONS("Buttons", true), SKY("Sky", true), RING("Ring"), LINE("Line"), HIDDEN("Hidden")
}

/** Draws a style, without its buttons. [d] is pixels per dp, and [hangs] is true when it touches the top of the screen. */
class NotchLook(private val style: NotchStyle, private val d: Float, private val hangs: Boolean) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun draw(c: Canvas) {
        val b = RectF(bounds)
        when (style) {
            NotchStyle.BUTTONS, NotchStyle.SKY -> {
                val low = minOf(16 * d, b.height() / 2); val top = if (hangs) 0f else low
                path.rewind(); path.addRoundRect(b, floatArrayOf(top, top, top, top, low, low, low, low), Path.Direction.CW)
                paint.style = Paint.Style.FILL; paint.color = Color.BLACK
                if (style == NotchStyle.SKY) paint.shader = LinearGradient(b.left, 0f, b.right, b.bottom, Tone.INDIGO, Tone.SKY, Shader.TileMode.CLAMP)
                c.drawPath(path, paint); paint.shader = null
            }
            NotchStyle.RING -> {
                val line = 2 * d
                b.inset(line / 2, line / 2)
                if (hangs) b.top = -line
                val low = minOf(b.width(), b.height()) / 2; val top = if (hangs) 0f else low
                path.rewind(); path.addRoundRect(b, floatArrayOf(top, top, top, top, low, low, low, low), Path.Direction.CW)
                paint.style = Paint.Style.FILL; paint.color = Color.BLACK; c.drawPath(path, paint)
                paint.style = Paint.Style.STROKE; paint.strokeWidth = line
                paint.shader = LinearGradient(b.left, b.top, b.right, b.bottom, Tone.ICE, Tone.SKY, Shader.TileMode.CLAMP)
                c.drawPath(path, paint); paint.shader = null
            }
            NotchStyle.LINE -> {
                paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
                val y = b.bottom - 3.5f * d; val from = b.left + 6 * d; val to = b.right - 6 * d
                paint.color = Tone.SKY; paint.alpha = 90; paint.strokeWidth = 6 * d; c.drawLine(from, y, to, y, paint)
                paint.color = Color.WHITE; paint.strokeWidth = 2.5f * d; c.drawLine(from, y, to, y, paint)
            }
            NotchStyle.HIDDEN -> Unit
        }
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Draws [look] turned with the phone, hanging from the left or the [right] edge. */
class Turned(private val look: Drawable, private val right: Boolean) : Drawable() {
    override fun draw(c: Canvas) {
        val b = bounds
        look.setBounds(0, 0, b.height(), b.width())
        c.save()
        if (right) { c.translate(b.right.toFloat(), b.top.toFloat()); c.rotate(90f) } else { c.translate(b.left.toFloat(), b.bottom.toFloat()); c.rotate(-90f) }
        look.draw(c)
        c.restore()
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** A small picture of one style, to choose from. */
@SuppressLint("ViewConstructor")
class NotchTile(context: Context, private val style: NotchStyle, private val on: Boolean) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val r = 12 * d
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, 0f, 0f, h, Color.rgb(74, 124, 196), Color.rgb(30, 52, 104), Shader.TileMode.CLAMP)
        c.drawRoundRect(0f, 0f, w, h, r, r, paint); paint.shader = null
        val half = (if (style.buttons) 23 else 13) * d; val low = 23 * d
        NotchLook(style, d * 0.75f, true).apply { setBounds((w / 2 - half).toInt(), 0, (w / 2 + half).toInt(), low.toInt()) }.draw(c)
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
