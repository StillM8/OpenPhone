package com.stillm8.openphone

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import android.view.WindowInsets
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.roundToInt

/** Works out the shape that sits around a notch or camera hole. All numbers are pixels. */
object Notch {
    data class Shape(val left: Int, val top: Int, val width: Int, val height: Int) {
        val center get() = left + width / 2

        /** Without buttons it only has to hold the camera. */
        fun of(style: NotchStyle, density: Float): Shape {
            val less = if (style.buttons || style == NotchStyle.HIDDEN) 0 else minOf(((SIDE - 7) * density).toInt(), width / 2 - (9 * density).toInt()).coerceAtLeast(0)
            val held = Shape(left + less, top, width - 2 * less, height + if (less > 0) (4 * density).toInt() else 0)
            if (style != NotchStyle.CIRCLE) return held
            // As wide as it is high, down where the lens is, and just clear of the edge.
            val size = minOf(held.width, held.height - (2 * density).toInt())
            return Shape(held.center - size / 2, held.top + held.height - size, size, size)
        }
    }

    /** The shape [part] of the way from [a] to [b]. It first comes down from the camera and then gets wide. */
    fun between(a: Shape, b: Shape, part: Float): Shape {
        val down = down(part); val wide = part * part
        fun at(x: Int, y: Int, p: Float) = (x + (y - x) * p).roundToInt()
        return Shape(at(a.left, b.left, wide), at(a.top, b.top, down), at(a.width, b.width, wide), at(a.height, b.height, part))
    }

    fun down(part: Float) = 1 - (1 - part) * (1 - part)

    /** How much is still at the camera [part] of the way, 1 to 0. */
    fun left(part: Float) = (1 - (part - 0.12f) / 0.5f).coerceIn(0f, 1f)

    /** The room each of the two buttons gets, in dp. */
    const val SIDE = 30
    /** The least it can be high, in dp, so that it can still be tapped. */
    const val LEAST = 22

    /** What the user changed, in dp, on top of what the phone reports. */
    data class Fitting(val wider: Int = 0, val taller: Int = 0, val across: Int = 0, val down: Int = 0)

    enum class Part { LEFT, RIGHT, BOTH, TOP, BOTTOM, ALL }

    data class Hole(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        fun width() = right - left
        fun height() = bottom - top
        fun centerX() = (left + right) / 2
        fun centerY() = (top + bottom) / 2
    }

    /** Where the camera is on a screen [screen] pixels wide. A [hole] without width means the phone didn't report one. */
    data class Place(val hole: Hole, val screen: Int, val bar: Int = 0) {
        /** Where a panel starts so that it covers neither [s] nor the clock and icons beside it. */
        fun below(s: Shape) = maxOf(bar, s.top + s.height)

        fun shape(f: Fitting, density: Float): Shape {
            fun px(dp: Int) = (dp * density).toInt()
            return shape(hole.left, hole.right, hole.bottom, screen, px(SIDE), px(f.wider), px(f.taller), px(f.across), px(f.down), px(LEAST))
        }

        /** The fitting after dragging [part] by [dx] and [dy] dp, starting at [from]. The opposite side stays where it is. */
        fun drag(part: Part, from: Fitting, dx: Float, dy: Float, density: Float, snap: Boolean = true): Fitting {
            val s = shape(from, density)
            val width = s.width / density
            val middle = hole.centerX() / density
            val offset = s.center / density - middle
            fun fit(v: Float, range: Config.Fit) = v.roundToInt().coerceIn(range.from, range.to)
            when (part) {
                Part.LEFT, Part.RIGHT, Part.BOTH -> {
                    val plain = hole.width() / density + 2 * SIDE
                    val room = when (part) { Part.LEFT -> s.left; Part.RIGHT -> screen - s.left - s.width; else -> screen - s.width } / density
                    val least = maxOf(2f * SIDE, plain + Config.Fit.WIDTH.from) - width
                    val most = maxOf(least, minOf(room, plain + Config.Fit.WIDTH.to - width))
                    val grow = (if (part == Part.LEFT) -dx else dx).coerceIn(least, most)
                    val move = when (part) { Part.LEFT -> -grow / 2; Part.RIGHT -> grow / 2; else -> 0f }
                    return from.copy(wider = fit(width + grow - plain, Config.Fit.WIDTH), across = fit(offset + move, Config.Fit.SIDE))
                }
                Part.BOTTOM -> {
                    val tall = maxOf(s.height / density + dy, LEAST.toFloat())
                    return from.copy(taller = fit(tall - hole.bottom / density, Config.Fit.HEIGHT))
                }
                Part.TOP -> {
                    // The lower edge stays where it is, so what goes down at the top comes off the height.
                    val low = LEAST - hole.bottom / density
                    val tall = maxOf(from.taller.toFloat(), low)
                    val least = maxOf(Config.Fit.DOWN.from - from.down.toFloat(), tall - Config.Fit.HEIGHT.to)
                    val most = maxOf(least, minOf(Config.Fit.DOWN.to - from.down.toFloat(), tall - maxOf(low, Config.Fit.HEIGHT.from.toFloat())))
                    var by = dy.coerceIn(least, most).roundToInt()
                    if (snap && from.down + by < 2 && -from.down >= least) by = -from.down
                    return from.copy(taller = fit(tall - by, Config.Fit.HEIGHT), down = fit(from.down + by.toFloat(), Config.Fit.DOWN))
                }
                Part.ALL -> {
                    val least = width / 2 - middle
                    val across = (offset + dx).coerceIn(least, maxOf(least, screen / density - width / 2 - middle))
                    val down = s.top / density + dy
                    return from.copy(
                        across = if (snap && abs(across) < 3) 0 else fit(across, Config.Fit.SIDE),
                        down = if (snap && down < 2) 0 else fit(down, Config.Fit.DOWN),
                    )
                }
            }
        }
    }

    /** The shape while the phone lies on its side, at the edge the camera is at now. [out] is how far it reaches in from that edge. */
    data class Side(val right: Boolean, val inset: Int, val y: Int, val out: Int, val height: Int)

    /** Turns the upright shape [s] with the phone. [screen] is the short side. Turned [right], the top of the phone points right. */
    fun turn(s: Shape, screen: Int, right: Boolean) = Side(right, s.top, if (right) s.left else screen - s.left - s.width, s.height, s.width)

    /** The same fitting as upright, or null while the phone isn't on its side. Tablets are wide when upright, so the turn decides. */
    fun side(context: Context, f: Fitting, style: NotchStyle, density: Float): Side? {
        val right = when (context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.rotation) {
            Surface.ROTATION_90 -> false; Surface.ROTATION_270 -> true; else -> return null
        }
        val metrics = runCatching { context.getSystemService(WindowManager::class.java).maximumWindowMetrics }.getOrNull() ?: return null
        val long = metrics.bounds.width(); val short = metrics.bounds.height()
        if (long < short) return null
        val r = metrics.windowInsets.displayCutout?.let { if (right) it.boundingRectRight else it.boundingRectLeft }?.takeIf { !it.isEmpty }
        val hole = when {
            r == null -> Hole(short / 2, 0, short / 2, 0)
            right -> Hole(r.top, 0, r.bottom, long - r.left)
            else -> Hole(short - r.bottom, 0, short - r.top, r.right)
        }
        return turn(Place(hole, short).shape(f, density).of(style, density), short, right)
    }

    /** Where this phone's notch or camera hole is. Without one at the top, the middle of the status bar stands in for it. */
    fun place(context: Context): Place {
        val screen = context.resources.displayMetrics.widthPixels
        val insets = runCatching { context.getSystemService(WindowManager::class.java).maximumWindowMetrics.windowInsets }.getOrNull()
        val r = insets?.displayCutout?.boundingRectTop?.takeIf { !it.isEmpty }
        val bar = insets?.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())?.top ?: 0
        return Place(if (r != null) Hole(r.left, r.top, r.right, r.bottom) else Hole(screen / 2, 0, screen / 2, bar), screen, bar)
    }

    /** The outline of the notch or camera hole as this phone draws it, or null when it only gives a box around it. */
    fun outline(context: Context): android.graphics.Path? {
        if (android.os.Build.VERSION.SDK_INT < 31) return null
        val cut = runCatching { context.getSystemService(WindowManager::class.java).maximumWindowMetrics.windowInsets.displayCutout }.getOrNull() ?: return null
        val path = runCatching { cut.cutoutPath }.getOrNull()?.takeIf { !it.isEmpty && !it.isRect(null) } ?: return null
        val top = cut.boundingRectTop.takeIf { !it.isEmpty } ?: return null
        val b = android.graphics.RectF().also { path.computeBounds(it, true) }
        // Some phones describe more than the top here, or something else altogether.
        return path.takeIf { abs(b.centerX() - top.exactCenterX()) < 12 && b.width() <= top.width() + 12 && b.bottom <= top.bottom + 12 }
    }

    /**
     * [holeLeft], [holeRight] and [holeBottom] are what the phone reports; a phone without a notch passes the middle of
     * the screen and its status bar height. The rest is the user's own fitting. There is always room for a button on each side.
     */
    fun shape(
        holeLeft: Int, holeRight: Int, holeBottom: Int, screen: Int, side: Int,
        wider: Int = 0, taller: Int = 0, across: Int = 0, down: Int = 0, least: Int = side,
    ): Shape {
        val width = (holeRight - holeLeft + 2 * side + wider).coerceIn(2 * side, screen)
        val height = maxOf(holeBottom + taller, least)
        val left = ((holeLeft + holeRight) / 2 + across - width / 2).coerceIn(0, screen - width)
        return Shape(left, maxOf(0, down), width, height)
    }
}
