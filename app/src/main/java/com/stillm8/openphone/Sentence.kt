package com.stillm8.openphone

import android.animation.LayoutTransition
import android.annotation.SuppressLint
import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout

/** A word that can be changed. Tapping it changes it right away with [tap], or shows its choices below with [tray]. */
class Word(val text: String, val tray: (() -> View)? = null, val tap: (() -> Unit)? = null)

/** Settings written as a sentence. The bright words are what can be changed. */
@SuppressLint("ViewConstructor")
class Sentence(context: Context, private val ui: Style, private val say: () -> List<Any>) : LinearLayout(context) {
    private val words = ui.text("", 23, strong = true).apply { setLineSpacing(0f, 1.32f); movementMethod = LinkMovementMethod.getInstance(); highlightColor = Tone.FILL; setLinkTextColor(Tone.ICE) }
    private val tray = LinearLayout(context).apply { orientation = VERTICAL }
    /** Which word is open, by its place among the words. */
    private var open = -1

    init {
        orientation = VERTICAL
        layoutTransition = LayoutTransition().apply { enableTransitionType(LayoutTransition.CHANGING); setDuration(260); setInterpolator(LayoutTransition.CHANGING, ui.ease) }
        tray.layoutTransition = LayoutTransition().apply { setDuration(220) }
        addView(words); addView(tray)
        write()
    }

    private fun write() {
        val all = SpannableStringBuilder()
        var n = 0
        for (part in say()) when (part) {
            is Word -> {
                val at = n++
                val from = all.length
                all.append(part.text)
                all.setSpan(object : ClickableSpan() {
                    override fun onClick(v: View) {
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        if (part.tap != null) { part.tap.invoke(); open = -1; refresh() } else show(if (open == at) -1 else at)
                    }
                    override fun updateDrawState(p: TextPaint) { p.color = if (open == at) Tone.TEXT else Tone.ICE; p.isUnderlineText = true }
                }, from, all.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            else -> all.append(part.toString())
        }
        words.text = all
    }

    /** After a change: the sentence says the new thing. */
    fun refresh() {
        words.animate().alpha(0.25f).setDuration(90).withEndAction { write(); words.animate().alpha(1f).setDuration(220).start() }.start()
        if (open >= 0) show(open)
    }

    private fun show(at: Int) {
        open = at
        tray.removeAllViews()
        say().filterIsInstance<Word>().getOrNull(at)?.tray?.let { tray.addView(it().apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 14) }) }
        write()
    }
}

/** Puts its children next to each other and goes on below when a line is full. */
class Flow(context: Context, private val gap: Int) : ViewGroup(context) {
    private fun place(width: Int, put: ((View, Int, Int) -> Unit)?): Int {
        var x = 0; var y = 0; var line = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (x > 0 && x + v.measuredWidth > width) { x = 0; y += line + gap; line = 0 }
            put?.invoke(v, x, y)
            x += v.measuredWidth + gap; line = maxOf(line, v.measuredHeight)
        }
        return y + line
    }
    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        setMeasuredDimension(width, place(width, null))
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { place(r - l) { v, x, y -> v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight) } }
}
