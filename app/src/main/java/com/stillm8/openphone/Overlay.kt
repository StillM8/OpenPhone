package com.stillm8.openphone

import android.Manifest
import android.annotation.SuppressLint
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
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.hypot

/**
 * Everything OpenPhone draws over other apps. It stays small and can be dragged anywhere:
 * a bubble, a one-line pill while working, a control panel, and an approval card.
 */
class Overlay(private val context: Context, private val host: Host) {
    interface Host {
        fun onTask(text: String)
        fun onStop()
        fun onOpen()
        /** A control button: runs on the phone and leaves the panel open. */
        fun onControl(action: Action)
        /** Holds the running task while the user adds something to it. */
        fun onPause(paused: Boolean)
        fun onAdd(text: String)
    }

    private val wm = context.getSystemService(WindowManager::class.java)
    private val config = Config(context)
    private var panel: View? = null
    private var mark: View? = null
    private var answer: ((Boolean) -> Unit)? = null
    private var recognizer: SpeechRecognizer? = null

    /** True while the user is adding to a running task; progress must not replace that box. */
    private var adding = false
    private var lastStatus = "Working…"

    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()
    private val screenW get() = context.resources.displayMetrics.widthPixels
    private val screenH get() = context.resources.displayMetrics.heightPixels

    // ---- building blocks

    private fun shape(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    private fun label(text: String, lines: Int) = TextView(context).apply {
        this.text = text; setTextColor(Color.WHITE); textSize = 14f; maxLines = lines; ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(4), dp(4), dp(8), dp(4))
    }

    private fun chip(text: String, color: Int = Color.rgb(52, 56, 68), onClick: () -> Unit) = TextView(context).apply {
        this.text = text; setTextColor(Color.WHITE); textSize = 14f; maxLines = 1; gravity = Gravity.CENTER
        maxWidth = dp(200); ellipsize = TextUtils.TruncateAt.END
        minHeight = dp(40)
        setPadding(dp(14), 0, dp(14), 0)
        background = shape(color, 20)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
        setOnClickListener { onClick() }
    }

    private fun row(vararg views: View) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        views.forEach { addView(it) }
    }

    private fun scroller(views: List<View>) = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        addView(row(*views.toTypedArray()))
    }

    private fun box(radius: Int) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(6), dp(8), dp(6))
        background = shape(Color.argb(240, 24, 26, 32), radius)
    }

    // ---- windows

    private fun params(width: Int, gravity: Int, focusable: Boolean) = WindowManager.LayoutParams(
        width, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT,
    ).apply { this.gravity = gravity }

    /** Bubble and pill share one place at a screen edge, wherever the user last dropped them. */
    private fun anchored() = params(
        WindowManager.LayoutParams.WRAP_CONTENT,
        Gravity.TOP or if (config.anchorRight) Gravity.RIGHT else Gravity.LEFT, false,
    ).apply { y = (config.anchorY * screenH).toInt() }

    private fun card(gravity: Int, focusable: Boolean) =
        params(minOf(screenW - dp(24), dp(380)), gravity or Gravity.CENTER_HORIZONTAL, focusable).apply { y = dp(12) }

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

    /** Lets [handle] drag the current window. A press without movement is a tap; a long one is a hold. */
    @SuppressLint("ClickableViewAccessibility")
    private fun movable(handle: View, anchor: Boolean, onHold: (() -> Unit)? = null, onTap: (() -> Unit)? = null) {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var downX = 0f; var downY = 0f; var fromX = 0; var fromY = 0
        var moved = false; var held = false
        val hold = Runnable { held = true; onHold?.invoke() }
        handle.setOnTouchListener { v, e ->
            val view = panel
            if (view == null || held && e.actionMasked != MotionEvent.ACTION_DOWN) return@setOnTouchListener true
            val p = view.layoutParams as WindowManager.LayoutParams
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; fromX = p.x; fromY = p.y; moved = false; held = false
                    if (onHold != null) v.postDelayed(hold, 450)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - downX).toInt()
                    val dy = (e.rawY - downY).toInt()
                    if (!moved && hypot(dx.toFloat(), dy.toFloat()) > slop) { moved = true; v.removeCallbacks(hold) }
                    if (moved) {
                        p.x = fromX + if (p.gravity and Gravity.HORIZONTAL_GRAVITY_MASK == Gravity.RIGHT) -dx else dx
                        p.y = (fromY + if (p.gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM) -dy else dy)
                            .coerceIn(0, maxOf(0, screenH - view.height))
                        wm.updateViewLayout(view, p)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    v.removeCallbacks(hold)
                    if (!moved) onTap?.invoke()
                    else if (anchor) {
                        config.anchorRight = e.rawX > screenW / 2
                        config.anchorY = (p.y.toFloat() / screenH).coerceIn(0f, 0.85f)
                        p.gravity = Gravity.TOP or if (config.anchorRight) Gravity.RIGHT else Gravity.LEFT
                        p.x = 0
                        wm.updateViewLayout(view, p)
                    }
                }
                MotionEvent.ACTION_CANCEL -> v.removeCallbacks(hold)
            }
            true
        }
    }

    // ---- states

    /** Tap for controls, hold to talk, drag to move. */
    fun showBubble() {
        adding = false
        val bubble = TextView(context).apply {
            text = "OP"; setTextColor(Color.WHITE); textSize = 13f; gravity = Gravity.CENTER; alpha = 0.85f
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(BLUE) }
        }
        show(bubble, anchored().apply { width = dp(44); height = dp(44) })
        movable(bubble, anchor = true, onHold = { host.onOpen(); showListening(false) }) { showControls() }
    }

    private fun showControls() {
        host.onOpen()
        fun control(name: String, action: Action) = chip(name) { host.onControl(action) }
        val title = label("Hold bubble to talk", 1).apply { setTextColor(Color.LTGRAY); textSize = 12f }
        val view = box(20).apply {
            addView(row(
                title.apply { layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f); gravity = Gravity.CENTER_VERTICAL },
                thinkingChip(), chip("Close") { showBubble() },
            ))
            addView(scroller(listOf(
                control("Back", Action.Back), control("Home", Action.Home),
                control("Down", Action.Swipe("up")), control("Up", Action.Swipe("down")),
                control("Recents", Action.Control("recents")), control("Alerts", Action.Control("notifications")),
                control("Torch", Action.Control("torch")), control("Vol +", Action.Control("volume up")),
                control("Vol −", Action.Control("volume down")), control("Play/Pause", Action.Control("play pause")),
                chip("Screenshot") { showBubble(); host.onTask("take a screenshot") },
                control("Lock", Action.Control("lock")),
            )))
            val recent = config.recentTasks
            if (recent.isNotEmpty()) addView(scroller(recent.map { t -> chip(t, Color.rgb(38, 58, 120)) { host.onTask(t) } }))
            addView(row(
                chip("Speak", BLUE) { showListening(false) }.stretch(), chip("Type") { showType(false) }.stretch(),
            ))
        }
        show(view, card(Gravity.BOTTOM, false))
        movable(title, anchor = false)
    }

    private fun View.stretch() = apply { (layoutParams as LinearLayout.LayoutParams).apply { width = 0; weight = 1f } }

    private fun thinkingChip(): TextView {
        val c = chip("") {}
        fun refresh() { c.text = "Thinking: ${Thinking.name(config.effort).substringBefore(" (")}" }
        c.setOnClickListener { config.effort = Thinking.next(config.effort, config.efforts); refresh() }
        refresh()
        return c
    }

    private fun send(text: String, add: Boolean) {
        val t = text.trim()
        if (t.isEmpty()) return
        adding = false
        if (add) { showStatus("Got it"); host.onAdd(t) } else host.onTask(t)
    }

    private fun dismiss(add: Boolean) {
        adding = false
        if (add) { showStatus(lastStatus); host.onPause(false) } else showBubble()
    }

    /** [add] is true when this goes to the task already running instead of starting a new one. */
    private fun showType(add: Boolean) {
        if (add) { adding = true; host.onPause(true) }
        val input = EditText(context).apply {
            hint = if (add) "Add or change something" else "What should I do?"
            setTextColor(Color.WHITE); setHintTextColor(Color.GRAY); textSize = 15f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_GO
            setOnEditorActionListener { v, _, _ -> send(v.text.toString(), add); true }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val view = box(24).apply {
            addView(row(input, chip("Go", BLUE) { send(input.text.toString(), add) }, chip("×") { dismiss(add) }))
        }
        show(view, card(Gravity.BOTTOM, true).apply {
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
        })
        input.requestFocus()
    }

    private fun showListening(add: Boolean) {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
            !SpeechRecognizer.isRecognitionAvailable(context)
        ) {
            Toast.makeText(context, "Allow the microphone in the OpenPhone app first", Toast.LENGTH_LONG).show()
            return
        }
        if (add) { adding = true; host.onPause(true) }
        val heard = label("Listening…", 3).apply { maxWidth = dp(220) }
        val view = box(24).apply { addView(row(heard, chip("×") { dismiss(add) })) }
        show(view, anchored())
        movable(heard, anchor = true)
        recognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(object : RecognitionListener {
                fun words(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                override fun onPartialResults(partial: Bundle?) { words(partial).takeIf { it.isNotBlank() }?.let { heard.text = it } }
                override fun onResults(results: Bundle?) { words(results).let { if (it.isBlank()) dismiss(add) else send(it, add) } }
                override fun onError(error: Int) {
                    heard.text = "Didn't catch that"
                    heard.postDelayed({ if (panel === view) dismiss(add) }, 1500)
                }
                override fun onReadyForSpeech(params: Bundle?) = Unit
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

    /** A slim pill: what is happening, plus Add and Stop. */
    fun showStatus(text: String) {
        lastStatus = text
        if (adding) return
        (panel?.tag as? TextView)?.let { it.text = text; clearMark(); return }
        val status = label(text, 1).apply { maxWidth = dp(150) }
        val view = box(24).apply {
            tag = status
            addView(row(status, chip("Add") { showType(true) }, chip("Stop", RED) { host.onStop() }))
        }
        show(view, anchored())
        movable(status, anchor = true)
    }

    private fun clearMark() { mark?.let { wm.removeView(it) }; mark = null }

    fun showResult(text: String, stay: Boolean = false) {
        adding = false
        val result = label(text, 6).apply { maxWidth = dp(260) }
        val view = box(20).apply {
            addView(result)
            addView(row(chip("Speak", BLUE) { host.onOpen(); showListening(false) }, chip("Type") { host.onOpen(); showType(false) }, chip("×") { showBubble() }))
        }
        show(view, anchored())
        movable(result, anchor = true)
        // Long enough to read and follow up, then back to the bubble.
        if (!stay) view.postDelayed({ if (panel === view) showBubble() }, 5000L + text.length * 50L)
    }

    fun ask(question: String, target: Rect?, reply: (Boolean) -> Unit) {
        adding = false
        answer = reply
        fun done(yes: Boolean) { val a = answer; answer = null; a?.invoke(yes) }
        val text = label(question, 6)
        val view = box(20).apply {
            addView(text)
            addView(row(chip("Stop", RED) { done(false); host.onStop() }.stretch(), chip("Allow", BLUE) { done(true) }.stretch()))
        }
        // Keep the card away from the thing it is asking about.
        val low = target != null && target.centerY() > screenH / 2
        show(view, card(if (low) Gravity.TOP else Gravity.BOTTOM, false))
        movable(text, anchor = false)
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

    private companion object {
        val BLUE = Color.rgb(55, 90, 230)
        val RED = Color.rgb(150, 45, 55)
    }
}
