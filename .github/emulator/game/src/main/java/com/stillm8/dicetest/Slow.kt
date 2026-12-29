package com.stillm8.dicetest

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/** A page that behaves like a search with a written answer: it takes a while, and then the text comes in piece by piece. */
class Slow : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 200, 40, 40) }
        setContentView(page)
        fun text(s: String) = TextView(this).apply { text = s; textSize = 18f }.also(page::addView)
        text("Slow Answer"); text("Ask anything"); text("Help"); text("About this page")
        val answer = text("")
        /** Says it is loading for [ms], then writes. */
        fun start(ms: Long, said: Boolean, word: String) {
            val bar = if (said) ProgressBar(this).also { page.addView(it, 200, 200) } else null
            answer.text = if (said) "Loading…" else ""
            val words = ("Here is what was found after looking for a good while in many places that all agree with each other about this, so read to the end. " +
                "It goes on for longer than one line of text could ever hold, and only the last word counts. The word is $word").split(" ")
            fun write(n: Int) { answer.text = words.take(n).joinToString(" "); if (n < words.size) answer.postDelayed({ write(n + 4) }, 180) }
            answer.postDelayed({ (bar?.parent as? LinearLayout)?.removeView(bar as View); write(1) }, ms)
        }
        page.addView(Button(this).apply { text = "Get answer"; isAllCaps = false; setOnClickListener { start(5000, true, "maple") } })
        page.addView(Button(this).apply { text = "Ask quietly"; isAllCaps = false; setOnClickListener { text = "Asked"; start(5000, false, "birch") } })
    }
}
