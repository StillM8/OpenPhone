package com.stillm8.openphone

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** A picture of the screen, [scale] times as large as the screen itself. */
class Scene(private val image: Bitmap, val scale: Float) {
    val width get() = image.width
    val height get() = image.height

    /** A coarse version in grey, to compare with. */
    val grey: IntArray by lazy {
        val small = Bitmap.createScaledBitmap(image, WIDE, tall, true)
        IntArray(WIDE * tall).also { small.getPixels(it, 0, WIDE, 0, 0, WIDE, tall) }.let { p -> IntArray(p.size) { i -> (Color.red(p[i]) * 3 + Color.green(p[i]) * 6 + Color.blue(p[i])) / 10 } }
    }
    private val tall = maxOf(1, WIDE * image.height / image.width)

    /** One colour nearly all over. */
    val flat get() = flat(grey)

    /** How much is different around [x],[y] since [before], 0 to 1. Both in pixels of the picture. */
    fun changed(before: Scene, x: Int, y: Int) = if (before.tall != tall) 1f else change(before.grey, grey, WIDE, x * WIDE / image.width, y * WIDE / image.width, NEAR)

    fun changed(before: Scene) = if (before.tall != tall) 1f else change(before.grey, grey, WIDE, WIDE / 2, tall / 2, tall)

    private fun around(x: Int, y: Int, r: Int): IntArray {
        // Eight by eight points are enough to tell one piece from another, and quick.
        val step = maxOf(1f, r * 2 / 8f)
        return IntArray(64) { image.getPixel((x - r + it % 8 * step + step / 2).toInt().coerceIn(0, width - 1), (y - r + it / 8 * step + step / 2).toInt().coerceIn(0, height - 1)) }
    }

    fun color(x: Int, y: Int) = around(x, y, 3).let { l -> intArrayOf(l.sumOf(Color::red) / 64, l.sumOf(Color::green) / 64, l.sumOf(Color::blue) / 64) }

    /** How different the piece at [x],[y] looks from the one at [u],[v] in [other], 0 to 1. */
    fun differs(x: Int, y: Int, other: Scene, u: Int, v: Int, r: Int): Float {
        val a = around(x, y, r.coerceIn(2, 200)); val b = other.around(u, v, r.coerceIn(2, 200))
        return a.indices.sumOf { abs(Color.red(a[it]) - Color.red(b[it])) + abs(Color.green(a[it]) - Color.green(b[it])) + abs(Color.blue(a[it]) - Color.blue(b[it])) } / (64f * 765)
    }

    fun jpeg(quality: Int): String = encode(image, quality)

    /** The picture with every one of [moves] drawn on it, so the AI can see where it really touched. */
    fun marked(moves: List<Move>, quality: Int): String {
        val copy = image.copy(Bitmap.Config.ARGB_8888, true); val c = Canvas(copy)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        val word = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = width / 26f; isFakeBoldText = true; textAlign = Paint.Align.CENTER }
        val r = width / 34f
        moves.forEachIndexed { i, m ->
            val x = m.x.toFloat(); val y = m.y.toFloat()
            for ((color, wide) in listOf(Color.WHITE to r * 0.42f, Color.rgb(255, 0, 170) to r * 0.22f)) {
                line.color = color; line.strokeWidth = wide
                c.drawCircle(x, y, r, line)
                if (m.toX != null && m.toY != null) {
                    val far = maxOf(1f, hypot(m.toX - x, m.toY - y)); val ux = (m.toX - x) / far; val uy = (m.toY - y) / far
                    c.drawLine(x + ux * r, y + uy * r, m.toX.toFloat(), m.toY.toFloat(), line)
                    for (side in listOf(-1, 1)) c.drawLine(m.toX.toFloat(), m.toY.toFloat(), m.toX - (ux + side * uy * 0.6f) * r * 1.2f, m.toY - (uy - side * ux * 0.6f) * r * 1.2f, line)
                }
            }
            val ty = if (y > r * 4) y - r * 1.6f else y + r * 2.8f
            word.style = Paint.Style.STROKE; word.strokeWidth = r * 0.5f; word.color = Color.WHITE; c.drawText("${i + 1}", x, ty, word)
            word.style = Paint.Style.FILL; word.color = Color.rgb(200, 0, 130); c.drawText("${i + 1}", x, ty, word)
        }
        return encode(copy, quality)
    }

    /** A touch by position: a tap, or a drag when there is somewhere it goes [toX],[toY]. In pixels of the picture. */
    data class Move(val x: Int, val y: Int, val toX: Int? = null, val toY: Int? = null)

    companion object {
        private const val WIDE = 96
        /** How far around a touch to look, in the coarse picture. About a finger's width to each side. */
        private const val NEAR = 6
        /** Up to here it is only the game's own flicker. */
        const val STILL = 0.03f
        const val CLEAR = 0.12f

        fun of(screen: Bitmap, wide: Int): Scene {
            val scale = minOf(1f, wide.toFloat() / minOf(screen.width, screen.height))
            return Scene(Bitmap.createScaledBitmap(screen, (screen.width * scale).roundToInt(), (screen.height * scale).roundToInt(), true), scale)
        }

        private fun encode(b: Bitmap, quality: Int) = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, quality, it) }.let { Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP) }

        /** The share of points within [near] of [x],[y] that became clearly lighter or darker. */
        fun change(a: IntArray, b: IntArray, wide: Int, x: Int, y: Int, near: Int): Float {
            var all = 0; var other = 0
            for (v in maxOf(0, y - near)..minOf(a.size / wide - 1, y + near)) for (u in maxOf(0, x - near)..minOf(wide - 1, x + near)) {
                all++; if (abs(a[v * wide + u] - b[v * wide + u]) > 22) other++
            }
            return if (all == 0) 0f else other.toFloat() / all
        }

        /** Puts what is [alike] together. Every number from 0 to [n] is in exactly one group, and has to be like the first of it. */
        fun groups(n: Int, alike: (Int, Int) -> Boolean): List<List<Int>> {
            val out = ArrayList<MutableList<Int>>()
            for (i in 0 until n) (out.firstOrNull { alike(it[0], i) } ?: ArrayList<Int>().also { out += it }).add(i)
            return out
        }

        /** Leaves a little out, such as the clock at the top. */
        fun flat(grey: IntArray): Boolean = grey.sorted().let { it[it.size * 98 / 100] - it[it.size * 2 / 100] < 10 }

        /** What to tell about a tap. In a picture where other things moved, a button that looks as before may well have worked. */
        fun tapped(there: Float, whole: Float) = if (there > STILL || whole < 0.01f) say(there) else "it looks the same there, as most buttons do; whether it worked shows in what it was for"

        /** The part [area] of the [screen] in full detail, enlarged. [area] is left, top, right and bottom in a picture [scale] times as large as the screen. */
        fun close(screen: Bitmap, area: List<Int>, scale: Float): String? {
            if (area.size != 4) return null
            val l = (area[0] / scale).toInt().coerceIn(0, screen.width - 1); val t = (area[1] / scale).toInt().coerceIn(0, screen.height - 1)
            val w = (area[2] / scale).toInt().coerceAtMost(screen.width) - l; val h = (area[3] / scale).toInt().coerceAtMost(screen.height) - t
            if (w < 60 || h < 60) return null
            val by = minOf(3f, 1200f / maxOf(w, h))
            return encode(Bitmap.createScaledBitmap(Bitmap.createBitmap(screen, l, t, w, h), (w * by).roundToInt(), (h * by).roundToInt(), true), 82)
        }

        fun say(change: Float) = if (change <= STILL) "nothing changed there" else if (change < CLEAR) "hardly anything changed there" else "it changed there"

        /** Several pictures next to each other, numbered from [first]. */
        fun sheet(pictures: List<Scene>, first: Int, across: Int = 3): String {
            val w = pictures.maxOf { it.width }; val h = pictures.maxOf { it.height }; val rows = (pictures.size + across - 1) / across
            val all = Bitmap.createBitmap(w * minOf(across, pictures.size), h * rows, Bitmap.Config.ARGB_8888); val c = Canvas(all)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = w / 9f; isFakeBoldText = true }
            pictures.forEachIndexed { i, p ->
                val x = (i % across * w).toFloat(); val y = (i / across * h).toFloat()
                c.drawBitmap(p.image, x, y, null)
                paint.color = Color.rgb(200, 0, 130); c.drawRect(x, y, x + w / 6f, y + w / 7.5f, paint)
                paint.color = Color.WHITE; c.drawText("${first + i}", x + w / 40f, y + w / 9.5f, paint)
            }
            return encode(all, 62)
        }
    }
}
