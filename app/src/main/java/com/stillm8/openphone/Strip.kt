package com.stillm8.openphone

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import kotlin.math.abs

/** Pictures side by side, to swipe through one at a time. [onPage] gets the one in front, counted from 0. */
@SuppressLint("ViewConstructor")
class Strip(context: Context, private val row: ViewGroup, private val onPage: (Int) -> Unit) : HorizontalScrollView(context) {
    private var page = 0
    private var flung = false

    init { isHorizontalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER; addView(row) }

    private fun place(i: Int) = row.getChildAt(i).let { it.left - (width - it.width) / 2 }.coerceIn(0, maxOf(0, row.width - width))

    private fun go(to: Int) {
        val next = to.coerceIn(0, row.childCount - 1)
        smoothScrollTo(place(next), 0)
        if (next != page) { page = next; onPage(next) }
    }

    override fun fling(speed: Int) { flung = true; go(page + if (speed > 0) 1 else -1) }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        flung = false
        val used = super.onTouchEvent(e)
        // Let go slowly: whichever is nearest comes to the middle.
        if ((e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) && !flung) go((0 until row.childCount).minByOrNull { abs(place(it) - scrollX) } ?: 0)
        return used
    }

    /** For screen readers and keyboards, which move the focus and not a finger. */
    override fun requestChildFocus(child: View?, focused: View?) { super.requestChildFocus(child, focused); val i = row.indexOfChild(child); if (i >= 0 && i != page) { page = i; onPage(i) } }
}
