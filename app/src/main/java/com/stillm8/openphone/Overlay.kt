package com.stillm8.openphone

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** Floating bubble, task box, status strip, approval card and on-screen highlight. */
class Overlay(private val context: Context, private val onTask: (String) -> Unit, private val onStop: () -> Unit, private val onOpen: () -> Unit) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private var panel: View? = null
    private var mark: View? = null
    private var answer: ((Boolean) -> Unit)? = null
    private var recognizer: SpeechRecognizer? = null

    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    private fun params(width: Int, gravity: Int, focusable: Boolean) = WindowManager.LayoutParams(
        width, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT,
    ).apply {
        this.gravity = gravity
        y = dp(48)
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
    }

    private fun card() = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(12), dp(16), dp(12))
        background = GradientDrawable().apply { setColor(Color.rgb(24, 26, 32)); cornerRadius = dp(20).toFloat() }
    }

    private fun label(text: String) = TextView(context).apply {
        this.text = text; setTextColor(Color.WHITE); textSize = 15f; maxLines = 8
    }

    private fun button(text: String, onClick: () -> Unit) = Button(context).apply {
        this.text = text
        setOnClickListener { onClick() }
    }

    private fun row(vararg views: View) = LinearLayout(context).apply {
        gravity = Gravity.END
        views.forEach { addView(it) }
    }

    private fun show(view: View, p: WindowManager.LayoutParams) {
        clear()
        panel = view
        wm.addView(view, p)
    }

    private fun clear() {
        recognizer?.destroy(); recognizer = null
        mark?.let { wm.removeView(it) }; mark = null
        panel?.let { wm.removeView(it) }; panel = null
    }

    fun removeAll() { cancelApproval(); clear() }

    fun showBubble() {
        val bubble = button("OP") { showInput() }
        bubble.setTextColor(Color.WHITE)
        bubble.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(55, 90, 230)) }
        show(bubble, params(dp(52), Gravity.END or Gravity.CENTER_VERTICAL, false).apply { height = dp(52); y = 0 })
    }

    private fun showInput() {
        onOpen()
        val input = EditText(context).apply {
            hint = "What should I do?"; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY); maxLines = 3
        }
        val card = card().apply {
            addView(input)
            val config = Config(context)
            val thinking = button("") {}
            fun refresh() { thinking.text = "Thinking: ${Thinking.name(config.effort)}" }
            thinking.setOnClickListener { config.effort = Thinking.next(config.effort, config.efforts); refresh() }
            refresh()
            addView(row(thinking))
            addView(row(
                button("Close") { showBubble() },
                button("Speak") { listen(input) },
                button("Go") {
                    val task = input.text.toString().trim()
                    if (task.isNotEmpty()) onTask(task)
                },
            ))
        }
        show(card, params(WindowManager.LayoutParams.MATCH_PARENT, Gravity.BOTTOM, true))
    }

    private fun listen(input: EditText) {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
            !SpeechRecognizer.isRecognitionAvailable(context)
        ) {
            Toast.makeText(context, "Voice unavailable. Allow the microphone in OpenPhone.", Toast.LENGTH_LONG).show()
            return
        }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(object : RecognitionListener {
                fun words(b: Bundle?) =
                    b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { input.setText(it) }
                override fun onResults(results: Bundle?) {
                    words(results)
                    // Spoken tasks start by themselves.
                    input.text.toString().trim().takeIf { it.isNotEmpty() }?.let(onTask)
                }
                override fun onPartialResults(partial: Bundle?) { words(partial) }
                override fun onError(error: Int) { input.hint = "Didn't catch that ($error)" }
                override fun onReadyForSpeech(params: Bundle?) { input.hint = "Listening…" }
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true),
            )
        }
    }

    fun showStatus(text: String) {
        val card = card().apply { addView(label(text)); addView(row(button("Stop", onStop))) }
        show(card, params(WindowManager.LayoutParams.MATCH_PARENT, Gravity.TOP, false))
    }

    fun showResult(text: String, stay: Boolean = false) {
        val card = card().apply { addView(label(text)); addView(row(button("OK") { showBubble() })) }
        show(card, params(WindowManager.LayoutParams.MATCH_PARENT, Gravity.BOTTOM, false))
        // Long enough to read, then back to the bubble.
        if (!stay) card.postDelayed({ if (panel === card) showBubble() }, 3000L + text.length * 50L)
    }

    fun ask(question: String, target: Rect?, reply: (Boolean) -> Unit) {
        answer = reply
        fun done(yes: Boolean) { val a = answer; answer = null; a?.invoke(yes) }
        val card = card().apply {
            addView(label(question))
            addView(row(button("Stop") { done(false); onStop() }, button("Allow") { done(true) }))
        }
        // Keep the card away from the thing it is asking about.
        val low = target != null && target.centerY() > context.resources.displayMetrics.heightPixels / 2
        show(card, params(WindowManager.LayoutParams.MATCH_PARENT, if (low) Gravity.TOP else Gravity.BOTTOM, false))
        target?.let { highlight(it) }
    }

    fun cancelApproval() { val a = answer; answer = null; a?.invoke(false) }

    fun point(target: Rect, caption: String) {
        showResult(caption, stay = true)
        highlight(target)
    }

    private fun highlight(target: Rect) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = dp(4).toFloat(); color = Color.rgb(255, 60, 110)
        }
        val view = object : View(context) {
            override fun onDraw(canvas: Canvas) {
                val at = IntArray(2).also { getLocationOnScreen(it) }
                canvas.drawRoundRect(
                    (target.left - at[0]).toFloat(), (target.top - at[1]).toFloat(),
                    (target.right - at[0]).toFloat(), (target.bottom - at[1]).toFloat(),
                    dp(8).toFloat(), dp(8).toFloat(), paint,
                )
            }
        }
        val p = params(WindowManager.LayoutParams.MATCH_PARENT, Gravity.TOP, false).apply {
            height = WindowManager.LayoutParams.MATCH_PARENT
            y = 0
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        }
        mark = view
        wm.addView(view, p)
    }

    fun setVisible(visible: Boolean) {
        panel?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        mark?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    }

    /** Lets an injected gesture pass through our own panel. */
    fun setTouchable(touchable: Boolean) {
        val view = panel ?: return
        val p = view.layoutParams as WindowManager.LayoutParams
        p.flags = if (touchable) p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        wm.updateViewLayout(view, p)
    }
}
