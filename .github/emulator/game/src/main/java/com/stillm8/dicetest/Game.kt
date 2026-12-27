package com.stillm8.dicetest

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager

/**
 * A board of 3 rows with 5 places, all drawn, so there is nothing on it that can be read. The button puts a die on the next free place.
 * Dragging a die onto one with the same number of dots makes one with a dot more. Like many games, it only picks a die up when the
 * finger rests on it for a moment. The log says what happened.
 */
class Game : Activity() {
    override fun onCreate(state: Bundle?) { 
        super.onCreate(state)
        // Over the whole screen, camera hole included, so a place on it is the same share of the screen.
        window.setDecorFitsSystemWindows(false)
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        setContentView(Board())
    }

    inner class Board : View(this) {
        private val dice = IntArray(15)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private inner class Finger(val fromX: Float, val fromY: Float, val since: Long) { var x = fromX; var y = fromY; var held = -1; var moved = false }
        private val fingers = android.util.SparseArray<Finger>()

        private fun cx(i: Int) = width * (0.18f + 0.16f * (i % 5))
        private fun cy(i: Int) = height * (0.5f + 0.09f * (i / 5))
        private fun at(px: Float, py: Float) = dice.indices.firstOrNull { Math.abs(cx(it) - px) < width * 0.075f && Math.abs(cy(it) - py) < width * 0.075f } ?: -1

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val i = e.actionIndex; val id = e.getPointerId(i)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    val f = Finger(e.getX(i), e.getY(i), e.eventTime)
                    if (e.actionMasked == MotionEvent.ACTION_DOWN) fingers.clear()
                    fingers.put(id, f)
                    if (fingers.size() > 1) Log.i("DiceTest", "fingers ${fingers.size()}")
                    if (Math.abs(f.x - width / 2f) < width * 0.15f && Math.abs(f.y - height * 0.85f) < height * 0.04f) {
                        val free = dice.indexOf(0)
                        if (free >= 0) { dice[free] = 1; Log.i("DiceTest", "summon $free") }
                    }
                }
                MotionEvent.ACTION_MOVE -> for (p in 0 until e.pointerCount) {
                    val f = fingers[e.getPointerId(p)] ?: continue
                    f.x = e.getX(p); f.y = e.getY(p)
                    if (!f.moved && Math.hypot((f.x - f.fromX).toDouble(), (f.y - f.fromY).toDouble()) > 20) {
                        f.moved = true
                        if (e.eventTime - f.since >= 40) f.held = at(f.fromX, f.fromY).takeIf { it >= 0 && dice[it] > 0 } ?: -1
                        else Log.i("DiceTest", "too quick")
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> fingers[id]?.let { f ->
                    val to = at(e.getX(i), e.getY(i))
                    if (f.held >= 0) {
                        if (to >= 0 && to != f.held && dice[to] == dice[f.held]) { dice[to]++; dice[f.held] = 0; Log.i("DiceTest", "merge ${f.held} $to") } else Log.i("DiceTest", "back ${f.held}")
                    }
                    fingers.remove(id)
                }
                MotionEvent.ACTION_CANCEL -> fingers.clear()
            }
            invalidate()
            return true
        }

        override fun onDraw(c: Canvas) {
            c.drawColor(Color.rgb(28, 40, 74))
            val r = width * 0.07f
            for (i in dice.indices) { paint.color = Color.rgb(44, 60, 104); c.drawRoundRect(cx(i) - r, cy(i) - r, cx(i) + r, cy(i) + r, 20f, 20f, paint) }
            for (i in dice.indices) if (dice[i] > 0) {
                val f = (0 until fingers.size()).map { fingers.valueAt(it) }.find { it.held == i }
                val px = f?.x ?: cx(i); val py = f?.y ?: cy(i)
                paint.color = Color.rgb(255, 196, 60); c.drawRoundRect(px - r, py - r, px + r, py + r, 20f, 20f, paint)
                paint.color = Color.rgb(60, 30, 10)
                for (n in 0 until dice[i]) c.drawCircle(px + (n - (dice[i] - 1) / 2f) * r * 0.5f, py, r * 0.18f, paint)
            }
            paint.color = Color.rgb(70, 200, 120)
            c.drawRoundRect(width * 0.35f, height * 0.81f, width * 0.65f, height * 0.89f, 30f, 30f, paint)
            paint.color = Color.WHITE; c.drawCircle(width / 2f, height * 0.85f, r * 0.5f, paint)
        }
    }
}
