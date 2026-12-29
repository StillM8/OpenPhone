package com.stillm8.dicetest

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** A page with text and a photo that can be zoomed, tapped twice and touched with several fingers. The log says what Android made of it. */
class Touch : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 200, 0, 0) }
        setContentView(page)
        for (s in listOf("Touch Page", "Holiday", "By the sea", "Two people like this")) page.addView(TextView(this).apply { text = s; textSize = 18f })
        val photo = View(this).apply { setBackgroundColor(0xff336699.toInt()); contentDescription = "Photo"; isClickable = true }
        var size = 1f; var most = 0
        val zoom = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(d: ScaleGestureDetector): Boolean { size = 1f; return true }
            override fun onScale(d: ScaleGestureDetector): Boolean { size *= d.scaleFactor; return true }
            override fun onScaleEnd(d: ScaleGestureDetector) { Log.i("TouchTest", if (size > 1.5f) "zoomed in" else if (size < 0.7f) "zoomed out" else "hardly zoomed $size") }
        })
        val taps = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onDoubleTap(e: MotionEvent): Boolean { Log.i("TouchTest", "double tap"); return true }
        })
        photo.setOnTouchListener { _, e ->
            zoom.onTouchEvent(e); taps.onTouchEvent(e)
            if (e.actionMasked == MotionEvent.ACTION_DOWN) { most = 0; Log.i("TouchTest", "down") }
            most = maxOf(most, e.pointerCount)
            if (e.actionMasked == MotionEvent.ACTION_UP) Log.i("TouchTest", "fingers $most")
            true
        }
        page.addView(photo, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
    }
}
