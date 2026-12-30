package com.stillm8.openphone

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Vibrator
import android.os.VibrationEffect
import android.os.SystemClock
import android.os.Looper
import android.os.Handler
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.hypot

private const val HOLD = "OpenPhone. Tap to ask, hold to talk"

/**
 * Everything OpenPhone draws over other apps. It stays small and can be dragged anywhere:
 * a bubble, a one-line pill while working, a control panel, and an approval card.
 */
class Overlay(private val context: Context, private val host: Host) {
    interface Host {
        /** [others] are other ways the same speech could be heard. */
        fun onTask(text: String, others: List<String> = emptyList())
        fun onStop()
        fun onOpen()
        /** The user closed an answer, so it needn't be read out any further. */
        fun onHush() {}
        fun onSettings()
        /** Voice needs a screen: to ask for the microphone, or to use the phone's own voice box. */
        fun onVoiceHelp(ask: Boolean)
        /** A control button: runs on the phone and leaves the panel open. */
        /** Holds the running task while the user adds something to it. */
        fun onPause(paused: Boolean)
        fun onAdd(text: String, others: List<String> = emptyList())
        fun appNames(): List<String>
        /** What was asked last, or null when that is too long ago to go on with. */
        fun lastTask(): String?
        /** Whether there is anything to look back at, and showing the last of it again. */
        fun hasPast(): Boolean
        fun onLast()
        /** The user wants to show how something is done, and has finished or given that up. */
        fun onShow(goal: String = "")
        fun onWatched(done: Boolean)
        /** The user wants to tell the makers that something went wrong. */
        fun onReport()
        /** Opens a page an answer came from. */
        fun onLink(url: String)
        /** Puts a picture that was found in the gallery, counted from 1. */
        fun onKeep(number: Int, done: (Boolean) -> Unit)
        fun onAnswer()
        /** The user wants to connect what the card offers, or never wants to see it again. */
        fun onConnect(offer: Linked.Offer, yes: Boolean) {}
        /** Whether the microphone may open by itself right now. */
        fun mayListen(): Boolean
        /** Android has cut the service off, so nothing can be shown any more. */
        fun onLost() {}
        /** The user dropped the bubble on the ×. */
        fun onHide()
    }

    private val wm = context.getSystemService(WindowManager::class.java)
    private val config = Config(context)
    private val ui = Style(context)
    @Volatile private var panel: View? = null
    private var mark: View? = null
    private var answer: ((Boolean) -> Unit)? = null
    private var recognizer: SpeechRecognizer? = null

    /** True while the user is adding to a running task; progress must not replace that box. */
    private var adding = false
    private var lastStatus = "Working…"

    private fun dp(v: Int) = ui.dp(v)
    private val screenW get() = context.resources.displayMetrics.widthPixels
    private val screenH get() = context.resources.displayMetrics.heightPixels

    // ---- building blocks

    private fun label(text: String, lines: Int) = ui.text(text, 14, lines = lines).apply { setPadding(dp(8), 0, dp(4), 0) }

    private fun chip(text: String, onClick: () -> Unit) = ui.button(text, height = 36) { onClick() }.apply {
        setPadding(dp(14), 0, dp(14), 0); maxWidth = dp(200)
        layoutParams = ui.lp(WRAP, WRAP, right = 6)
    }

    /** The bar: the logo first, then what is going on, then round buttons that never move. */
    private fun bar(vararg views: View) = ui.row(ui.logo(), *views).apply {
        minimumHeight = dp(40)
    }

    private fun box(radius: Int = 22) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(4), dp(6), dp(4))
        background = ui.surface(radius)
    }

    /** Looks like the text field and opens it. */
    private fun field(hint: String, onClick: () -> Unit) = label(hint, 1).apply {
        setTextColor(Tone.TEXT3); gravity = Gravity.CENTER_VERTICAL
        accessibilityDelegate = ui.asButton
        setOnClickListener { onClick() }
        layoutParams = ui.lp(0, dp(40), 1f)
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
    private fun anchored() = notch()?.let { n ->
        params(WindowManager.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL, false).apply {
            x = n.center - screenW / 2; y = n.top; overStatusBar()
        }
    } ?: atEdge()

    private fun atEdge() = params(
        WindowManager.LayoutParams.WRAP_CONTENT,
        Gravity.TOP or if (config.anchorRight) Gravity.RIGHT else Gravity.LEFT, false,
    ).apply { y = (config.anchorY * screenH).toInt() }

    /** Drawn over the status bar, but kept on the screen: beside a camera in the corner, a wide panel moves inwards. */
    private fun WindowManager.LayoutParams.overStatusBar() {
        flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        setFitInsetsTypes(0)
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    // ---- around the notch

    /** Where a preview opens, whatever the setting is. */
    private var trial: Boolean? = null
    private val bottom get() = trial ?: config.low

    private val sideways get() = screenW > screenH

    /** The shape around the notch, or null while OpenPhone sits at the edge. Sideways there is no notch at the top, see [side]. */
    private fun notch(): Notch.Shape? =
        if (!config.notch || sideways) null else context.resources.displayMetrics.density.let { Notch.place(context).shape(config.fitting, it).of(if (config.notchStyle == NotchStyle.CIRCLE) NotchStyle.RING else config.notchStyle, it) }

    /** What rests there. Only the circle is smaller than what panels grow out of. */
    private fun rest(n: Notch.Shape): Notch.Shape =
        if (config.notchStyle != NotchStyle.CIRCLE) n else context.resources.displayMetrics.density.let { Notch.place(context).shape(config.fitting, it).of(NotchStyle.CIRCLE, it) }

    /** Where that would be while the phone lies on its side, for panels to open beside the camera. Nothing rests there, as that is where videos and games are. */
    private fun side(): Notch.Side? =
        if (!config.notch || !sideways) null else Notch.side(context, config.fitting, config.notchStyle, context.resources.displayMetrics.density)

    private fun docks() = notch() != null || side() != null

    /** Black next to the camera so the two look like one piece. Touching the top edge, only the lower corners are round. */
    private fun island(n: Notch.Shape, radius: Int) = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.BLACK, Color.rgb(16, 28, 58)),
    ).apply {
        val r = dp(radius).toFloat(); val t = if (n.top == 0) 0f else r
        cornerRadii = floatArrayOf(t, t, t, t, r, r, r, r)
    }

    /** Shows a panel at the bottom, where the bubble was, or growing out of the notch with its content below the camera. */
    private fun open(view: View, width: Int = WindowManager.LayoutParams.WRAP_CONTENT) {
        hung = view
        val n = notch().takeIf { !bottom }
        if (n == null) {
            show(view, resting(width))
            if (!bottom) slide(view, dp(if (side()?.right ?: config.anchorRight) 28 else -28).toFloat(), 0f)
            return
        }
        // From rest, what is at the camera turns into the panel. It stays until the drawing that takes its place is there.
        val fresh = idle || panel == null
        val rested = panel
        val p = hang(view, n, width)
        if (fresh) panel = null
        show(view, p)
        if (panel !== view) { if (fresh) rested?.let { drop(it) }; return }
        atNotch = true
        if (fresh) mold(view, rested, n) else if (shape == null) unroll(view, p.y == n.top && n.top == 0, false)
    }

    /** Where a panel goes that isn't at the notch. */
    private fun resting(width: Int) = if (bottom) params(width, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, false).apply { y = dp(24) }
        else side()?.let { s ->
            // Beside the camera, level with it.
            params(width, Gravity.TOP or if (s.right) Gravity.RIGHT else Gravity.LEFT, false).apply {
                overStatusBar(); x = s.inset + s.out + dp(6); y = (s.y + s.height / 2 - dp(24)).coerceIn(dp(8), maxOf(dp(8), screenH - dp(200)))
            }
        } ?: atEdge().apply { this.width = width }

    /** The last panel that was put at the notch or its stand-in. The others are cards that fit any way round. */
    private var hung: View? = null
    private var wasSideways = false

    /** The phone was turned. What is open moves along, so a running task keeps its panel. */
    fun turned() {
        val changed = sideways != wasSideways
        wasSideways = sideways
        val view = panel
        if (idle || view == null && bubble == null) showBubble()
        else if (changed && view != null && view === hung) { folded = config.foldSteps || sideways; fill(); settle(view, bottom) }
    }

    /** Where a panel starts that leaves the clock and icons free, a little apart from what rests at the camera. */
    private fun belowBar(n: Notch.Shape) = if (config.clearBar) Notch.place(context).below(n) + dp(6) else 0

    /** Dresses a panel for the notch and says where its window goes. */
    private fun hang(view: View, n: Notch.Shape, width: Int): WindowManager.LayoutParams {
        val below = belowBar(n)
        view.minimumWidth = n.width
        view.background = island(n, 24).apply {
            val r = dp(24).toFloat()
            if (below > 0) cornerRadii = FloatArray(8) { r }
        }
        view.setPadding(dp(10), if (below > 0) dp(6) else n.height, dp(8), dp(6))
        return anchored().apply { this.width = width; if (below > 0) y = below }
    }

    /** After dragging, a panel settles at the top or the bottom, and the next ones open there too. It stays the same window, so listening goes on. */
    private fun settle(view: View, low: Boolean) {
        config.low = low
        val width = (view.layoutParams as WindowManager.LayoutParams).width
        val n = notch().takeIf { !low }
        if (n != null) { move(view, hang(view, n, width)); atNotch = true } else {
            atNotch = false
            view.minimumWidth = 0; view.background = ui.surface(22); view.setPadding(dp(8), dp(4), dp(6), dp(4))
            move(view, resting(width))
        }
        slide(view, 0f, dp(if (low) -24 else 24).toFloat())
    }

    private var lastSize = 0 to 0

    private var morph: Morph? = null
    private fun dropMorph() { morph?.let { it.halt(); drop(it) }; morph = null }

    /** Its drawing starts as what the eye sees at the camera. With nothing there, that is the camera itself. */
    private fun morph(n: Notch.Shape, view: View): Morph {
        val d = context.resources.displayMetrics.density
        val hidden = config.notchStyle == NotchStyle.HIDDEN
        val from = if (hidden) Notch.place(context).shape(config.fitting, d).of(NotchStyle.CIRCLE, d) else rest(n)
        return Morph(context, config.notchStyle, Morph.seen(config.notchStyle, from, d), view, config.glow).also { morph = it; put(it, wholeScreen()) }
    }

    private fun around(v: View) = IntArray(2).also { v.getLocationOnScreen(it) }.let { Notch.Shape(it[0], it[1], v.width, v.height) }

    /** Turns what rested at the camera into [view], or brings it in another way if the user chose one. */
    private fun mold(view: View, rested: View?, n: Notch.Shape) {
        val motion = config.motionTop
        if (motion == Motion.NONE || !ValueAnimator.areAnimatorsEnabled()) {
            rested?.let { drop(it) }
            whenSized(view) { lastSize = view.width to view.height }
            return
        }
        if (motion != Motion.LIQUID) {
            rested?.let { drop(it) }
            view.alpha = 0f
            whenSized(view) { lastSize = view.width to view.height; if (panel === view) carry(view, motion, up = true, fromTop = true) { view.alpha = 1f } }
            return
        }
        val m = morph(n, view)
        view.alpha = 0f
        if (rested != null) {
            leaving += rested
            m.post { m.post { if (leaving.remove(rested)) drop(rested) } }
        }
        whenSized(view) {
            if (morph !== m) return@whenSized
            lastSize = view.width to view.height
            m.go(around(view), open = true, motion.opens, FLOW) {
                view.alpha = 1f
                m.postDelayed({ if (morph === m) dropMorph() }, COVER)
            }
        }
    }

    /** How long a drawing stays after the real thing shows, as that takes a moment to reach the screen. */
    private val COVER = 60L

    /** Panels at the notch unroll out of the shape that was there before, and what is in them slides down after. */
    private fun unroll(view: View, square: Boolean, fromTop: Boolean) {
        val (fromW, fromH) = lastSize
        view.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                if (v.width == 0) return
                v.removeOnLayoutChangeListener(this)
                lastSize = v.width to v.height
                if (fromW == v.width && fromH == v.height) return
                roll(v, square, if (fromW == 0) notch()?.width ?: 0 else fromW, if (fromTop) 0 else fromH, open = true)
            }
        })
        (view as? ViewGroup)?.let { g -> (0 until g.childCount).forEach { slide(g.getChildAt(it), 0f, -dp(14).toFloat(), 70L + 45 * it) } }
    }

    /** Uncovers [v] from a piece [w] by [h] around the camera, or covers it again. The words in it keep their shape. */
    private fun roll(v: View, square: Boolean, w: Int, h: Int, open: Boolean, done: () -> Unit = {}) {
        val at = IntArray(2).also { v.getLocationOnScreen(it) }
        val mid = notch()?.let { (it.center - at[0]).coerceIn(0, v.width) } ?: (v.width / 2)
        val radius = dp(24).toFloat()
        var part = if (open) 0f else 1f
        fun between(from: Int, to: Int) = (from + (to - from) * part).toInt()
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, o: Outline) = o.setRoundRect(
                between(maxOf(0, mid - w / 2), 0), if (square) -dp(24) else 0,
                between(minOf(view.width, mid + w / 2), view.width), between(minOf(h, view.height), view.height), radius,
            )
        }
        v.clipToOutline = true
        ValueAnimator.ofFloat(part, 1f - part).apply {
            duration = if (open) 340 else 220
            interpolator = ui.ease
            addUpdateListener { part = it.animatedValue as Float; v.invalidateOutline() }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (open) { v.clipToOutline = false; v.outlineProvider = ViewOutlineProvider.BACKGROUND }
                    done()
                }
            })
            start()
        }
    }

    /** Lets something slide into its place from [dx] and [dy] pixels away. */
    private fun slide(v: View, dx: Float, dy: Float, wait: Long = 0) {
        v.alpha = 0f; v.translationX = dx; v.translationY = dy
        v.animate().alpha(1f).translationX(0f).translationY(0f).setStartDelay(wait).setDuration(260).setInterpolator(ui.ease).start()
    }

    /** Windows on their way out. They let touches through, and go at once when something else opens. */
    private val leaving = ArrayList<View>()

    /** Takes the panel at the notch off the books so it can roll up while the next thing is already there. */
    private fun release(): () -> Unit {
        val view = panel?.takeIf { it.isLaidOut && atNotch } ?: return {}
        val n = notch() ?: return {}
        panel = null
        val from = around(view)
        return {
            if (config.motionTop != Motion.LIQUID || !ValueAnimator.areAnimatorsEnabled()) leave(view, config.motionTop.takeIf { it != Motion.LIQUID } ?: Motion.NONE, fromTop = true)
            else {
                val m = morph(n, view)
                // What rests there shows once the pill has flowed in.
                val rests = panel
                rests?.alpha = 0f
                leaving += view
                untouchable(view)
                m.go(from, open = false, Motion.LIQUID.closes, FLOW) {
                    rests?.alpha = 1f
                    m.postDelayed({ if (leaving.remove(view)) drop(view); if (morph === m) dropMorph() }, COVER)
                }
                m.post { m.post { if (morph === m) view.alpha = 0f } }
            }
        }
    }

    /** Starts and ends softly, like something liquid. */
    private val FLOW = android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f)

    /** True while the panel is one that hangs from the notch. */
    private var atNotch = false

    /** What rests around the notch, or an empty place to tap when that is hidden. Tap to ask, hold to talk; the microphone, where there is one, talks at once. */
    private fun showIsland(n: Notch.Shape) {
        val style = config.notchStyle
        val side = dp(Notch.SIDE)
        fun end(picture: android.graphics.drawable.Drawable, name: String, size: Int) = ImageView(context).apply {
            setImageDrawable(picture); contentDescription = name
            val p = (side - dp(size)) / 2; setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(side, side)
        }
        val talk = { host.onOpen(); showListening(false) }
        val logo = end(config.glow.logo(context), HOLD, 19)
        val mic = end(context.getDrawable(R.drawable.ic_mic)!!, "Talk", 17)
        val view = if (!style.buttons) View(context).apply { contentDescription = HOLD }
            else ui.row(logo, View(context).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }, mic)
        view.background = look(n)
        val back = lastSize.first > n.width
        show(view, anchored().apply { width = n.width; height = n.height; y = n.top })
        lastSize = n.width to n.height
        val wait = if (back) 200L else 0L
        // The buttons come out from behind the camera; the other styles spread out from it.
        if (style.buttons) { slide(logo, side.toFloat(), 0f, wait); slide(mic, -side.toFloat(), 0f, wait) }
        // After a panel, the panel itself has just shrunk into this.
        else if (!back && style != NotchStyle.HIDDEN) {
            view.pivotX = n.width / 2f; view.scaleX = 0.4f
            // A circle stays round on the way.
            if (style == NotchStyle.CIRCLE) { view.pivotY = n.height / 2f; view.scaleY = 0.4f }
            view.animate().scaleX(1f).scaleY(1f).setDuration(300).setInterpolator(ui.ease).start()
        }
        movable(view, anchor = true, onHold = talk) { showControls() }
        movable(logo, anchor = true, onHold = talk) { showControls() }
        mic.setOnClickListener { talk() }
    }

    private fun look(n: Notch.Shape) = NotchLook(config.notchStyle, context.resources.displayMetrics.density, n.top == 0, config.glow, guide = fitting)

    /** While the page to fit it is open, a hidden one shows its outline. */
    var fitting = false
        set(v) { if (field != v) { field = v; if (config.notchStyle == NotchStyle.HIDDEN) refit() } }

    private fun card(gravity: Int, focusable: Boolean) =
        params(minOf(screenW - dp(24), dp(380)), gravity or Gravity.CENTER_HORIZONTAL, focusable).apply { y = dp(12) }

    private fun show(view: View, p: WindowManager.LayoutParams) {
        // What was open stays until the next thing has been drawn, or there would be an empty moment in between.
        val old = panel.takeIf { !idle }
        fun low(q: WindowManager.LayoutParams) = q.gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM
        val stays = old != null && low(old.layoutParams as WindowManager.LayoutParams)
        if (old != null) panel = null
        clear()
        if (put(view, p)) panel = view
        if (old != null && panel === view && stays == low(p) && old.width > 0 && old is ViewGroup && view is ViewGroup && ValueAnimator.areAnimatorsEnabled() && (if (stays) config.motionBottom else config.motionTop) != Motion.NONE) return reshape(old, view)
        if (old != null) {
            leaving += old
            view.post { view.post { if (leaving.remove(old)) drop(old) } }
        }
        if (low(p) && panel === view) surface(view)
    }

    private var shape: Reshape? = null
    private fun dropShape() { shape?.let { it.halt(); drop(it) }; shape = null }

    /** The panel that is open becomes the next one: the same pill, with a new size and new words. */
    private fun reshape(old: ViewGroup, view: ViewGroup) {
        val s = Reshape(context, old, view)
        shape = s
        put(s, wholeScreen())
        view.alpha = 0f
        leaving += old
        untouchable(old)
        s.post { s.post { if (shape === s) old.alpha = 0f } }
        whenSized(view) {
            if (shape !== s) return@whenSized
            lastSize = view.width to view.height
            s.go {
                view.alpha = 1f
                s.postDelayed({ if (shape === s) dropShape(); if (leaving.remove(old)) drop(old) }, COVER)
            }
        }
    }

    private fun whenSized(view: View, run: () -> Unit) {
        if (view.isLaidOut && view.width > 0) return run()
        view.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                if (v.width == 0) return
                v.removeOnLayoutChangeListener(this)
                run()
            }
        })
    }

    private var swell: Swell? = null
    private fun dropSwell() { swell?.let { it.halt(); drop(it) }; swell = null }

    private fun carry(view: View, motion: Motion, up: Boolean, fromTop: Boolean, done: () -> Unit) {
        dropSwell()
        val s = Swell(context, view, motion, fromTop)
        swell = s
        put(s, wholeScreen())
        s.go(up, if (up) motion.opens else motion.closes) { done(); s.postDelayed({ if (swell === s) dropSwell() }, if (up) COVER else 0) }
    }

    /** A panel comes in from the bottom. It can be used right away. */
    private fun surface(view: View) {
        val motion = config.motionBottom
        if (motion == Motion.NONE || !ValueAnimator.areAnimatorsEnabled()) return
        view.alpha = 0f
        carry(view, motion, up = true, fromTop = false) { view.alpha = 1f }
        // The wave runs on through what is in it, from left to right.
        val line = ((view as? ViewGroup)?.getChildAt(0) as? ViewGroup)?.takeIf { motion == Motion.WAVE } ?: return
        for (i in 0 until line.childCount) line.getChildAt(i).apply {
            translationY = dp(12).toFloat()
            animate().translationY(0f).setStartDelay(120L + 70 * i).setDuration(520).setInterpolator(ui.ease).start()
        }
    }

    /** Lets [view], already off the books, go out the way it came. */
    private fun leave(view: View, motion: Motion, fromTop: Boolean) {
        if (motion == Motion.NONE || !ValueAnimator.areAnimatorsEnabled()) return drop(view)
        leaving += view
        untouchable(view)
        carry(view, motion, up = false, fromTop) { view.post { if (leaving.remove(view)) drop(view) } }
        swell?.let { s -> s.post { s.post { if (swell === s) view.alpha = 0f } } }
    }

    private fun untouchable(view: View) = move(view, (view.layoutParams as WindowManager.LayoutParams).apply {
        flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
    })

    /** Takes a panel at the bottom off the books, so that it can sink while what rests is already back. */
    private fun sink(): () -> Unit {
        val view = panel?.takeIf { !idle && it.isLaidOut } ?: return {}
        val p = view.layoutParams as WindowManager.LayoutParams
        if (p.gravity and Gravity.VERTICAL_GRAVITY_MASK != Gravity.BOTTOM) return {}
        panel = null
        return { leave(view, config.motionBottom, fromTop = false) }
    }

    /** Android can cut the service off at any moment while its windows are still there. A touch on one of them must not crash. */
    private fun put(view: View, p: WindowManager.LayoutParams): Boolean = try { wm.addView(view, p); true } catch (e: WindowManager.BadTokenException) {
        Log.w("OpenPhone", "Nothing can be shown: the service was cut off")
        host.onLost(); false
    }
    private fun drop(view: View) { runCatching { wm.removeView(view) } }
    private fun move(view: View, p: WindowManager.LayoutParams) { runCatching { wm.updateViewLayout(view, p) } }

    /** The bubble at the edge. It can rest there together with the shape around the notch. */
    private var bubble: View? = null

    private fun clear() {
        bubble?.let { drop(it) }; bubble = null
        recognizer?.destroy(); recognizer = null
        hearing = false; idle = false
        dropViewer(); hideBin()
        mark?.let { drop(it) }; mark = null
        panel?.let { drop(it) }; panel = null
        atNotch = false
        leaving.forEach { drop(it) }; leaving.clear()
        dropMorph(); dropSwell(); dropShape()
    }

    fun removeAll() {
        cancelApproval(); clear()
        cursor?.let { drop(it) }; cursor = null
    }

    // ---- the cursor

    private var cursor: CursorView? = null

    private fun wholeScreen() = params(WindowManager.LayoutParams.MATCH_PARENT, Gravity.TOP or Gravity.LEFT, false).apply {
        height = WindowManager.LayoutParams.MATCH_PARENT
        flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    /** Only while a task runs. A step that was already on its way when the user pressed stop must not bring the cursor back. */
    private var pointing = false
    fun usesCursor() { pointing = true; busySpots.clear() }

    /** Sends the cursor to a place and returns how many milliseconds it needs to get there. */
    fun cursorTo(x: Float, y: Float): Long {
        val view = pointer() ?: return 0
        val ms = view.glideTime(x, y)
        view.glide(x, y)
        return if (ValueAnimator.areAnimatorsEnabled()) ms else 0
    }

    /** Several fingers at once, each with a cursor of its own. */
    fun fingers(all: List<CursorView.Finger>) { pointer()?.show(all) }

    private fun pointer(): CursorView? {
        if (!config.showCursor || !pointing) return null
        return cursor ?: CursorView(context).also { new ->
            // It comes out of OpenPhone itself, or from the bottom of the screen when nothing is showing.
            val at = IntArray(2)
            panel?.takeIf { it.isLaidOut }?.getLocationOnScreen(at) ?: run { at[0] = screenW / 2; at[1] = screenH }
            put(new, wholeScreen())
            cursor = new
            new.appear(at[0] + (panel?.height ?: 0) / 2f, at[1] + (panel?.height ?: 0) / 2f)
        }
    }

    fun cursorClick() { cursor?.click() }
    fun cursorDrag(x: Float, y: Float, ms: Long) { cursor?.drag(x, y, ms) }

    /** The task is over: the cursor bursts and is gone. */
    fun popCursor() {
        pointing = false
        val view = cursor ?: return
        cursor = null
        view.visibility = View.VISIBLE
        view.pop { view.post { drop(view) } }
        // In case the phone never finishes the movement.
        clock.postDelayed({ drop(view) }, 1000)
    }

    // ---- hiding the bubble

    private var bin: View? = null

    private fun showBin() {
        if (bin != null) return
        val view = ui.column(
            ui.icon(R.drawable.ic_close, 22), ui.text("Hide", 12, Tone.TEXT2, lines = 1).apply { gravity = Gravity.CENTER; setPadding(0, dp(2), 0, 0) },
        ).apply { gravity = Gravity.CENTER; background = ui.surface(36); alpha = 0f; scaleX = 0.7f; scaleY = 0.7f }
        bin = view
        put(view, params(dp(72), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, false).apply {
            height = dp(72); y = dp(36); flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        })
        view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160).setInterpolator(ui.ease).start()
    }

    private fun overBin(x: Float, y: Float): Boolean {
        val view = bin?.takeIf { it.isLaidOut } ?: return false
        val at = IntArray(2).also { view.getLocationOnScreen(it) }
        val over = hypot(x - at[0] - view.width / 2, y - at[1] - view.height / 2) < dp(64)
        if (over != view.isActivated) {
            view.isActivated = over
            view.background = if (over) ui.glow(36) else ui.surface(36)
            view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        }
        return over
    }

    private fun hideBin() { bin?.let { drop(it) }; bin = null }

    /** True while something waits for Allow or Stop. */
    val asking get() = answer != null

    /** True while an answer is open that the user can go on from. */
    @Volatile private var followed: View? = null
    val following get() = followed != null && followed === panel

    /** True while nothing is going on, whether or not the bubble shows. */
    private var idle = false

    /** True while nothing is open but what rests at the edge or the notch. */
    val resting get() = idle || panel == null

    /** True while the user is talking or about to, so nobody else may hold the microphone. */
    @Volatile var hearing = false
        private set

    /** Applies a changed bubble setting right away, unless something is on screen. */
    fun refresh() { if (idle || panel == null && bubble == null) showBubble() }

    /** Follows the finger while the user fits the shape: changes the one that is there, which is smoother than a new one. */
    fun refit() {
        val view = panel
        val n = notch()?.let(::rest)
        if (!idle || n == null || view == null) return refresh()
        view.background = look(n)
        lastSize = n.width to n.height
        move(view, anchored().apply { width = n.width; height = n.height; y = n.top })
    }

    /** Shows how a panel comes and goes at the top or the bottom. */
    fun preview(low: Boolean) {
        if (!idle) { if (trial == null) return; trial = null; showBubble() }
        trial = low
        showResult("This is how it opens and closes.", stay = true)
        val view = panel ?: run { trial = null; return }
        view.postDelayed({ if (panel === view) showBubble(); trial = null }, 1900)
    }

    /** Opens and closes once, to see what working around the notch looks like. */
    fun demo() {
        if (!idle) return
        showStatus("Opening Maps")
        val working = panel ?: return
        working.postDelayed({
            if (panel !== working) return@postDelayed
            showResult("This is how an answer looks.", stay = true)
            val done = panel ?: return@postDelayed
            done.postDelayed({ if (panel === done) showBubble() }, 2600)
        }, 2200)
    }

    /** Lets [handle] drag the current window. A press without movement is a tap; a long one is a hold. */
    @SuppressLint("ClickableViewAccessibility")
    private fun movable(handle: View, anchor: Boolean, floats: Boolean = false, onHold: (() -> Unit)? = null, onHide: (() -> Unit)? = null, onTap: (() -> Unit)? = null) {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var downX = 0f; var downY = 0f; var fromX = 0; var fromY = 0
        var moved = false; var held = false
        // Panels, but not the bubble, live at the top or the bottom.
        val docked = anchor && !floats
        val hold = Runnable { held = true; onHold?.invoke() }
        handle.setOnTouchListener { v, e ->
            val view = if (floats) bubble else panel
            if (view == null || held && e.actionMasked != MotionEvent.ACTION_DOWN) return@setOnTouchListener true
            val p = view.layoutParams as WindowManager.LayoutParams
            when (e.actionMasked) {
                // What rests around the notch stays put.
                MotionEvent.ACTION_MOVE -> if (!anchor || floats || !idle || !docks()) {
                    val dx = (e.rawX - downX).toInt()
                    val dy = (e.rawY - downY).toInt()
                    if (!moved && hypot(dx.toFloat(), dy.toFloat()) > slop) { moved = true; v.removeCallbacks(hold) }
                    if (moved) {
                        if (onHide != null) { showBin(); overBin(e.rawX, e.rawY) }
                        p.x = fromX + if (p.gravity and Gravity.HORIZONTAL_GRAVITY_MASK == Gravity.RIGHT) -dx else dx
                        p.y = (fromY + if (p.gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM) -dy else dy)
                            .coerceIn(0, maxOf(0, screenH - view.height))
                        move(view, p)
                    }
                }
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; fromX = p.x; fromY = p.y; moved = false; held = false
                    if (onHold != null) v.postDelayed(hold, 450)
                }
                MotionEvent.ACTION_UP -> {
                    v.removeCallbacks(hold)
                    val hide = moved && onHide != null && overBin(e.rawX, e.rawY)
                    hideBin()
                    if (hide) onHide!!()
                    else if (!moved) onTap?.invoke()
                    else if (docked && (bottom || docks() || e.rawY > screenH * 0.8f)) settle(view, e.rawY > screenH * if (bottom || docks()) 0.5f else 0.8f)
                    else if (anchor) {
                        config.anchorRight = e.rawX > screenW / 2
                        config.anchorY = (p.y.toFloat() / screenH).coerceIn(0f, 0.85f)
                        p.gravity = Gravity.TOP or if (config.anchorRight) Gravity.RIGHT else Gravity.LEFT
                        p.x = 0
                        move(view, p)
                    }
                }
                MotionEvent.ACTION_CANCEL -> { v.removeCallbacks(hold); hideBin() }
            }
            true
        }
    }

    // ---- states

    /** On a call, a cheek or a finger that holds the phone would press what is on the screen. So nothing waits there until it is over. */
    private var onCall = false
    fun onCall(now: Boolean) {
        if (now == onCall) return
        onCall = now
        if (idle || panel == null && bubble == null || now && hearing && !adding) showBubble()
    }

    /** Tap to ask, hold to talk, drag to move. */
    fun showBubble() {
        adding = false
        popCursor()
        val n = notch()
        val rollUp = if (n != null && atNotch) release() else sink()
        parts = emptyList()
        if (n != null && !onCall) showIsland(rest(n)) else { clear(); lastSize = 0 to 0 }
        rollUp()
        idle = true
        if (config.hideBubble || onCall) return
        val view = ui.logo(44).apply { setImageDrawable(config.glow.logo(context)); alpha = if (config.glow == Glow.OFF) 0.86f else 0.94f; contentDescription = "$HOLD, drag down to hide" }
        if (put(view, atEdge().apply { width = dp(44); height = dp(44) })) bubble = view
        movable(view, anchor = true, floats = true, onHold = { host.onOpen(); showListening(false) }, onHide = { host.onHide() }) { showControls() }
    }

    private fun showControls() {
        host.onOpen()
        val view = box().apply {
            setPadding(dp(8), dp(6), dp(8), dp(8))
            val head = bar(
                field(if (host.lastTask() == null) "Ask ${config.name}…" else "Go on, or ask something new…") { showType(false) },
                ui.round(R.drawable.ic_gear, "Settings") { host.onSettings() },
                ui.round(R.drawable.ic_close, "Close") { showBubble() },
                ui.round(R.drawable.ic_mic, "Talk", Style.Kind.MIC) { showListening(false) },
            )
            addView(head)
            val chips = listOfNotNull(chip("Last result") { host.onLast() }.takeIf { host.hasPast() }, chip("Show it how") { host.onShow() }, thinkingChip(), fastChip().takeIf { ChatGpt(context).signedIn }) + config.recentTasks.map { t -> chip(t) { host.onTask(t) } }
            addView(HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false; isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(dp(20))
                layoutParams = ui.lp(FILL_WIDTH, WRAP, left = 2, top = 6, right = 2)
                addView(ui.row(*chips.toTypedArray()))
            })
        }
        show(view, card(Gravity.BOTTOM, false))
        movable((view.getChildAt(0) as ViewGroup).getChildAt(0), anchor = false)
    }

    private fun View.stretch(left: Int = 0) = apply { layoutParams = ui.lp(0, WRAP, 1f, left = left) }

    private fun thinkingChip(): TextView {
        val c = chip("") {}
        c.background = ui.pressable(ui.flat(Tone.WELL, 18, Tone.FILL_ON), 18)
        fun refresh() { c.text = "Thinking: ${Thinking.name(config.effort).substringBefore(" (")}" }
        c.setOnClickListener { config.effort = Thinking.next(config.effort, config.efforts); refresh() }
        refresh()
        return c
    }

    private fun fastChip(): TextView {
        val c = chip("") {}
        fun refresh() {
            c.text = if (config.fast) "Fast: on" else "Fast: off"
            c.background = ui.pressable(ui.flat(if (config.fast) Tone.FILL_ON else Tone.WELL, 18, Tone.FILL_ON), 18)
        }
        c.setOnClickListener { config.fast = !config.fast; refresh() }
        refresh()
        return c
    }

    private fun send(text: String, add: Boolean, others: List<String> = emptyList()) {
        val t = text.trim()
        if (t.isEmpty()) return
        adding = false
        if (add) { showStatus("Got it"); host.onAdd(t, others) } else host.onTask(t, others)
    }

    private fun dismiss(add: Boolean) {
        adding = false
        if (add) { showStatus(lastStatus); host.onPause(false) } else showBubble()
    }

    /** [add] is true when this goes to the task already running instead of starting a new one. */
    private fun showType(add: Boolean) {
        config.lastVoice = false
        if (add) { adding = true; host.onPause(true) }
        val input = EditText(context).apply {
            hint = if (add) "Add or change something" else if (host.lastTask() != null) "What next?" else "What should I do?"
            setTextColor(Tone.TEXT); setHintTextColor(Tone.TEXT3); textSize = 15f; background = null
            setPadding(dp(8), 0, dp(4), 0)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_GO
            // A real Enter key reports twice, going down and coming up.
            setOnEditorActionListener { v, _, key -> if (key == null || key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) send(v.text.toString(), add); true }
            layoutParams = ui.lp(0, dp(44), 1f)
        }
        val talk = ui.round(R.drawable.ic_mic, "Talk", Style.Kind.MIC) { showListening(add) }
        val go = ui.round(R.drawable.ic_send, "Send", Style.Kind.WHITE) { send(input.text.toString(), add) }.apply { visibility = View.GONE }
        input.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(e: Editable) {
                go.visibility = if (e.isBlank()) View.GONE else View.VISIBLE
                talk.visibility = if (e.isBlank()) View.VISIBLE else View.GONE
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        })
        val view = box().apply { addView(bar(input, ui.round(R.drawable.ic_close, "Close") { dismiss(add) }, talk, go)) }
        show(view, card(Gravity.BOTTOM, true).apply {
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
        })
        input.requestFocus()
    }

    /** What the voice screen should do with its answer. */
    private var voiceAdd = false

    /** The assistant button or gesture. While a task runs it adds to that task. */
    fun assist(how: String? = null) {
        // A question or an addition is already on screen. Anything else starts afresh, so opening it always does something.
        if (answer != null || adding) return
        val add = panel?.tag is TextView
        when (how) {
            Ways.TALK -> showListening(add)
            Ways.TYPE -> showType(add)
            Ways.CONTROLS -> if (!add) showControls()
            else -> if (config.lastVoice && !onCall) showListening(add) else showType(add)
        }
    }

    fun voiceReady() = showListening(voiceAdd)

    fun voiceText(heard: List<String>, problem: String?) = when {
        heard.isNotEmpty() -> send(heard.first(), voiceAdd, heard.drop(1))
        problem != null && !voiceAdd -> showResult(problem)
        problem != null -> { Toast.makeText(context, problem, Toast.LENGTH_LONG).show(); dismiss(true) }
        else -> dismiss(voiceAdd)
    }

    private fun listeningPanel(add: Boolean, words: String): Triple<View, TextView, WaveView> {
        val heard = label(words, 3).apply { maxWidth = dp(150) }
        val wave = WaveView(context).apply { layoutParams = ui.lp(dp(56), dp(26), left = 8) }
        val view = box().apply {
            addView(bar(wave, heard, ui.round(R.drawable.ic_type, "Type instead") { showType(add) },
                ui.round(R.drawable.ic_stop, "Stop listening", Style.Kind.WHITE) { dismiss(add) }))
        }
        open(view)
        hearing = true
        movable(heard, anchor = true)
        return Triple(view, heard, wave)
    }

    private val NETWORK = setOf("error ${SpeechRecognizer.ERROR_NETWORK}", "error ${SpeechRecognizer.ERROR_NETWORK_TIMEOUT}")

    private fun voiceHelp(add: Boolean, ask: Boolean) {
        voiceAdd = add
        val (view, _, _) = listeningPanel(add, if (ask) "Allow the microphone" else "Opening voice…")
        VoiceActivity.opened = false
        host.onVoiceHelp(ask)
        // Some phones block a screen that is opened from the background, without saying so.
        view.postDelayed({
            if (panel !== view || VoiceActivity.opened) return@postDelayed
            Log.w("OpenPhone", "Voice: the phone blocked the voice screen")
            voiceText(emptyList(), "Your phone blocked the voice window. Allow pop-up windows from the background for OpenPhone, or type instead.")
        }, 2500)
    }

    private var breathing: Triple<View, TextView, WaveView>? = null
    private var breathAdd = false

    /** The task came in the same breath as the name: it is being recorded already, so this only shows it. */
    fun breath() {
        if (answer != null || adding) return
        breathAdd = panel?.tag is TextView
        config.lastVoice = true
        if (breathAdd) { adding = true; host.onPause(true) }
        breathing = listeningPanel(breathAdd, "Listening…")
    }

    fun breathLevel(level: Float) { breathing?.third?.target = level }

    /** Nothing happens when the user closed it in the meantime. */
    fun breathText(text: String?) {
        val (view, _, _) = breathing ?: return
        breathing = null
        if (panel !== view) return
        // The whole of it goes along too, marked as heard, because the small model makes more mistakes than Google.
        if (text != null) send(text, breathAdd, listOf("$text (written down by a small model that often gets words wrong; it may start with a garbled “Hey ${config.name}”)")) else showListening(breathAdd, again = true)
    }

    /** Tries Google's online service first, twice if the connection fails, then the phone's own, then the phone's voice box. */
    private fun showListening(add: Boolean, online: Boolean = !config.speechOnPhone, again: Boolean = false) {
        // The call has the microphone, and what is said there is not for us.
        if (onCall) { Toast.makeText(context, "The microphone is busy with your call, so type it", Toast.LENGTH_SHORT).show(); return showType(add) }
        config.lastVoice = true; host.onHush()
        if (add) { adding = true; host.onPause(true) }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return voiceHelp(add, ask = true)
        val service = if (online) Speech.online(context) else null
        val own = SpeechModel.ready(context)
        if (!online && !again && own) return ownEar(add, "Listening…")
        if (online && Ear.cutOff(context)) return if (own) ownEar(add, "Listening…") else voiceHelp(add, ask = false)
        if (service == null && !SpeechRecognizer.isRecognitionAvailable(context)) return if (own) ownEar(add, "Listening…") else voiceHelp(add, ask = false)
        val (view, heard, wave) = listeningPanel(add, if (again) "Say that again" else "Listening…")
        var ready = false
        fun fallBack(why: String) {
            if (panel !== view) return
            Log.w("OpenPhone", "Voice: $why, online: ${service != null}")
            // Behind a game, some phones cut off Google's speech service but not us. Then the phone writes it down itself, without another window.
            if (service != null && (why in NETWORK || again)) Ear.failed()
            if (own && (why in NETWORK || again || service == null)) return ownEar(add, "Say that again")
            // Google's own voice box is in front, so the phone doesn't cut that one off.
            if (service != null && why in NETWORK && (Net.heldBack(context) || Net.saving(context))) return voiceHelp(add, ask = false)
            // The first try can get stuck on a broken route to Google. The next one usually takes another.
            if (service != null && !again && why in NETWORK) showListening(add, online = true, again = true)
            else if (service != null) showListening(add, online = false, again = true) else voiceHelp(add, ask = false)
        }
        /** Closing without a word would look as if nothing works. */
        fun nothing() {
            Log.i("OpenPhone", "Voice: heard nothing")
            if (add) {
                heard.text = "Didn’t hear you"
                heard.postDelayed({ if (panel === view) dismiss(true) }, 1500)
            } else showResult("Didn’t catch that. Tap the microphone to try again.")
        }
        view.postDelayed({ if (!ready) fallBack("no answer") }, 3000)
        // A speech service that starts and then goes quiet would otherwise hold the microphone for good.
        view.postDelayed({ if (panel === view) { Log.w("OpenPhone", "Voice: never finished"); dismiss(add) } }, 60_000)
        recognise(service, view, { heard.text = it }, wave, { ready = true }, { said, others -> send(said, add, others) }, ::nothing, ::fallBack)
    }

    /** Listens without Google. */
    private fun ownEar(add: Boolean, words: String) {
        val (view, heard, wave) = listeningPanel(add, words)
        hear(view, wave, { said, others -> send(said, add, others) }, {
            if (add) { heard.text = "Didn’t hear you"; heard.postDelayed({ if (panel === view) dismiss(true) }, 1500) } else showResult("Didn’t catch that. Tap the microphone to try again.")
        }, { voiceHelp(add, ask = false) })
    }

    private fun hear(view: View, wave: WaveView, onSaid: (String, List<String>) -> Unit, nothing: () -> Unit, failed: () -> Unit) {
        recognizer?.destroy(); recognizer = null
        ear?.stop()
        ear = Ear(context, { panel === view }, { level -> view.post { wave.target = level } }) { text -> view.post {
            if (panel === view) if (text == null) failed() else if (text.isEmpty()) nothing()
            else onSaid(text, listOf("$text (written down by a small model that can get names wrong)"))
        } }
    }
    private var ear: Ear? = null

    /** Listens for [view], for as long as that is what is open. [onSaid] also gets what else it may have been. */
    private fun recognise(service: android.content.ComponentName?, view: View, onWords: (String) -> Unit, wave: WaveView, onReady: () -> Unit, onSaid: (String, List<String>) -> Unit, nothing: () -> Unit, fallBack: (String) -> Unit) {
        var last = ""
        recognizer?.destroy()
        recognizer = (if (service != null) SpeechRecognizer.createSpeechRecognizer(context, service) else SpeechRecognizer.createSpeechRecognizer(context)).apply {
            setRecognitionListener(object : RecognitionListener {
                fun words(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().filter { it.isNotBlank() }
                override fun onPartialResults(partial: Bundle?) { Speech.soFar(words(partial).firstOrNull(), partial?.getString("android.speech.extra.UNSTABLE_TEXT")).let { if (it.isNotEmpty() && panel === view) { last = it; onWords(it) } } }
                override fun onResults(results: Bundle?) {
                    if (panel !== view) return
                    onReady()
                    val final = words(results)
                    if (service != null && final.isNotEmpty()) Ear.worked()
                    Log.i("OpenPhone", "Voice: final=${final.isNotEmpty()}, on screen=${last.isNotEmpty()}")
                    // Google sometimes ends with an empty answer after showing the words, so those count then.
                    when {
                        final.isNotEmpty() -> onSaid(final.first(), final.drop(1))
                        last.isNotEmpty() -> onSaid(last, emptyList())
                        else -> nothing()
                    }
                }
                override fun onError(error: Int) {
                    if (panel !== view) return
                    if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) return fallBack("error $error")
                    onReady()
                    if (last.isNotEmpty()) onSaid(last, emptyList()) else nothing()
                }
                override fun onReadyForSpeech(params: Bundle?) { onReady() }
                override fun onBeginningOfSpeech() { onReady() }
                override fun onRmsChanged(rmsdB: Float) { wave.target = ((rmsdB + 2) / 12).coerceIn(0f, 1f) }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            // The phone's own service may not know the accent, so it keeps its usual language unless one was chosen.
            val language = if (service != null) Speech.language(context, config) else config.speechLanguage.ifEmpty { null }
            startListening(Speech.request(language, host.appNames()))
        }
    }

    /** Opens the microphone for a question that is already on screen. When that isn't possible, the question simply stays, with its field and its microphone button. */
    private fun listenHere(view: View, words: TextView, wave: WaveView, hint: String, round: Int = 1, online: Boolean = !config.speechOnPhone) {
        if (panel !== view) return
        val service = if (online) Speech.online(context) else null
        val own = !online && SpeechModel.ready(context)
        fun quiet() {
            if (panel !== view) return
            recognizer?.destroy(); recognizer = null
            hearing = false
            wave.visibility = View.GONE; words.text = hint; words.setTextColor(Tone.TEXT3)
            // The name works from here on.
            host.onAnswer()
        }
        if (own) return hear(view, wave, { said, others -> send(said, false, others) }, ::quiet, ::quiet)
        if (service == null && !SpeechRecognizer.isRecognitionAvailable(context)) return quiet()
        Log.i("OpenPhone", "Voice: listening for an answer, round $round")
        var ready = false; var over = false
        fun next(run: () -> Unit) { if (!over && panel === view) { over = true; run() } }
        fun fallBack(why: String) = next {
            Log.w("OpenPhone", "Voice: $why, online: ${service != null}")
            if (service != null && why in NETWORK) Ear.failed()
            if (SpeechModel.ready(context)) hear(view, wave, { said, others -> send(said, false, others) }, ::quiet, ::quiet)
            else if (service != null) listenHere(view, words, wave, hint, round, online = false) else quiet()
        }
        if (online && Ear.cutOff(context) && SpeechModel.ready(context)) return fallBack("cut off a moment ago")
        view.postDelayed({ if (!ready) fallBack("no answer") }, 3000)
        view.postDelayed({ next(::quiet) }, 60_000)
        // The question takes a moment to read, so it listens a few times before it leaves it to a tap.
        recognise(service, view, { words.text = it; words.setTextColor(Tone.TEXT) }, wave, { ready = true }, { said, others -> next { send(said, false, others) } },
            { next { if (round < 4) view.postDelayed({ listenHere(view, words, wave, hint, round + 1, online) }, 300) else quiet() } }, ::fallBack)
    }

    /** A slim pill: what is happening, plus Add and Stop. */
    fun showStatus(text: String) {
        if (adding) { lastStatus = text; return }
        if (panel?.tag is TextView) {
            if (text == THINKING) thinks = true else { upNext = text; thinks = false }
            pace()
            return
        }
        lastStatus = text; upNext = null; thinks = false; toldAt = SystemClock.uptimeMillis()
        val words = counted(text)
        folded = slim || config.foldSteps || sideways
        val status = label(words, 1).apply { maxWidth = dp(180); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        val busy = StatusDot(context, StatusDot.State.BUSY).apply { layoutParams = ui.lp(dp(18), dp(18), left = 4, right = 4) }
        val view = box().apply {
            tag = status
            addView(bar(
                status, busy,
                // Starts the way the user last did. The other way is one tap further.
                if (config.lastVoice) ui.round(R.drawable.ic_mic, "Add by voice", Style.Kind.MIC) { showListening(true) }
                else ui.round(R.drawable.ic_type, "Add by typing") { showType(true) },
                ui.round(R.drawable.ic_stop, "Stop", Style.Kind.WHITE) { host.onStop() }.apply { atOnce { host.onStop() } },
            ))
            addView(ui.column().apply { setPadding(dp(4), 0, dp(4), 0) }.also { steps = it })
        }
        spinner = busy
        fill(fresh = true)
        open(view)
        movable(status, anchor = true) {
            if (parts.isEmpty()) return@movable
            folded = !folded
            // Sideways and in games there is little room, so that choice isn't kept.
            if (!sideways && !slim) config.foldSteps = folded
            fill(fresh = true); status.text = counted(lastStatus)
        }
    }

    /** What to say next, and whether nothing has happened since but thinking. */
    private var upNext: String? = null
    private var thinks = false
    private var toldAt = 0L
    private val clock = Handler(Looper.getMainLooper())
    private val turn = Runnable { pace() }

    /** Each step stays long enough to be read. Thinking is only worth mentioning when it takes a while. */
    private fun pace() {
        clock.removeCallbacks(turn)
        val line = panel?.tag as? TextView ?: return
        val text = upNext ?: if (thinks) THINKING else return
        val wait = toldAt + (if (upNext == null) 4000 else 1300) - SystemClock.uptimeMillis()
        if (wait > 0) { clock.postDelayed(turn, wait); return }
        if (upNext == null) thinks = false else upNext = null
        val words = counted(text)
        if (line.text.toString() != words) { line.text = words; slide(line, 0f, dp(10).toFloat()) }
        lastStatus = text; toldAt = SystemClock.uptimeMillis()
        clearMark()
        if (thinks) clock.postDelayed(turn, 4000)
    }

    /** Asks for attention: the cursor's drop, heard and felt. */
    private fun alert() {
        cursor?.click()
        if (config.pops) Pop.play()
        context.getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK))
    }

    private var watching: TextView? = null

    /** While the user shows how something is done. It stays small and can be moved out of the way. */
    fun showWatching() {
        adding = false
        parts = emptyList()
        val words = label("Watching. Do it now", 1).apply { maxWidth = dp(170); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        val view = box().apply {
            addView(bar(words, ui.round(R.drawable.ic_close, "Cancel") { host.onWatched(false) },
                ui.button("Done", true, 36) { host.onWatched(true) }.apply { setPadding(dp(16), 0, dp(16), 0); layoutParams = ui.lp(WRAP, WRAP, left = 6) }))
        }
        open(view)
        watching = words
        movable(words, anchor = true)
    }

    fun watched(count: Int) { if (count > 0) watching?.text = if (count == 1) "Watching, 1 step" else "Watching, $count steps" }

    // ---- the steps of a longer task

    private var parts = emptyList<Parts.Line>()
    private var steps: LinearLayout? = null
    private var spinner: View? = null
    private var folded = false

    /** Folded away, the steps are still there as "2/4". */
    private fun counted(text: String): String {
        if (parts.isEmpty() || !folded) return text
        val now = parts.indexOfFirst { it.state != Parts.State.DONE }.let { if (it < 0) parts.size else it + 1 }
        return "$now/${parts.size}  $text"
    }

    /** One line only, as in a game every bit of the screen may be needed. */
    private var slim = false
    fun slim(on: Boolean) {
        if (slim == on) return
        slim = on
        folded = on || config.foldSteps || sideways
        fill(fresh = !on)
        (panel?.tag as? TextView)?.text = counted(lastStatus)
    }

    fun showParts(lines: List<Parts.Line>) {
        if (lines == parts) return
        val fresh = lines.map { it.text } != parts.map { it.text }
        parts = lines
        fill(fresh)
        (panel?.tag as? TextView)?.text = counted(lastStatus)
    }

    /** Writes the steps into the panel of the running task. A [fresh] list slides in line by line. */
    private fun fill(fresh: Boolean = false) {
        val list = steps ?: return
        list.removeAllViews()
        val open = parts.isNotEmpty() && !folded
        // The step being worked on has its own spinner.
        spinner?.visibility = if (open) View.GONE else View.VISIBLE
        list.visibility = if (open) View.VISIBLE else View.GONE
        if (open) parts.forEachIndexed { i, line -> list.addView(row(line).also { if (fresh) slide(it, 0f, -dp(8).toFloat(), 45L * i) }) }
    }

    private fun row(line: Parts.Line) = ui.row(
        StatusDot(context, when (line.state) {
            Parts.State.DONE -> StatusDot.State.OK; Parts.State.NOW -> StatusDot.State.BUSY
            Parts.State.RETRY -> StatusDot.State.NEEDED; Parts.State.TODO -> StatusDot.State.EMPTY
        }).apply { layoutParams = ui.lp(dp(15), dp(15), left = 4, right = 9) },
        ui.text(line.text, 13, when (line.state) { Parts.State.DONE -> Tone.TEXT2; Parts.State.NOW -> Tone.TEXT; Parts.State.RETRY -> Tone.WARN; Parts.State.TODO -> Tone.TEXT3 },
            strong = line.state == Parts.State.NOW, lines = 1).apply { maxWidth = dp(230) },
    ).apply {
        setPadding(0, dp(3), dp(4), dp(5))
        contentDescription = line.text + when (line.state) { Parts.State.DONE -> ", done"; Parts.State.NOW -> ", in progress"; Parts.State.RETRY -> ", didn't work yet"; Parts.State.TODO -> ", to do" }
    }

    private fun clearMark() { mark?.let { drop(it) }; mark = null }

    /** The task waits for the answer, so the microphone opens by itself. It never does when a task is over. */
    fun showQuestion(text: String) {
        val listens = config.answersByVoice && host.mayListen() && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        showResult(text, stay = true, hint = "Answer…", listens = listens) { host.onStop() }
        alert()
    }

    fun showResult(text: String, stay: Boolean = false, hint: String = if (config.wake) "Ask, or say “Hey ${config.name}”" else "Ask a follow-up…", lines: List<Parts.Line> = emptyList(), failed: Boolean = false, listens: Boolean = false, sources: List<Web.Source> = emptyList(), pictures: List<WebPicture> = emptyList(), offer: Linked.Offer? = null, onClose: () -> Unit = { showBubble() }) {
        adding = false
        val result = label(text, maxOf(if (sources.isEmpty()) 8 else 14, (text.count { it == '\n' } + 1).coerceAtMost(20))).apply {
            layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 2, bottom = 8)
            setLineSpacing(0f, 1.15f); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val words = field(if (listens) "Listening…" else hint) { host.onOpen(); showType(false) }
        val wave = if (listens) WaveView(context).apply { layoutParams = ui.lp(dp(56), dp(26), left = 8, bottom = 8) } else null
        val view = box().apply {
            addView(bar(
                words,
                ui.round(R.drawable.ic_close, "Close") { host.onHush(); onClose() },
                ui.round(R.drawable.ic_mic, "Talk", Style.Kind.MIC) { host.onOpen(); showListening(false) },
            ))
            addView(result)
            wave?.let { addView(it) }
            if (lines.isNotEmpty()) addView(ui.column(*lines.map { row(it) }.toTypedArray()).apply { setPadding(dp(4), 0, dp(4), dp(6)) })
            if (pictures.isNotEmpty()) addView(gallery(pictures, minOf(screenW - dp(24), dp(if (notch() != null) 330 else 290)) - dp(24)))
            if (sources.isNotEmpty()) addView(android.widget.HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(ui.row(*sources.map { s -> chip(s.host) { showBubble(); host.onLink(s.url) }.apply { contentDescription = "Source: ${s.title.ifBlank { s.host }}" } }.toTypedArray()).apply { setPadding(dp(4), 0, 0, dp(6)) })
            })
            offer?.let { addView(offerCard(it)) }
            if (failed) addView(ui.row(chip("Report this") { showBubble(); host.onReport() }).apply { setPadding(dp(4), 0, 0, dp(6)) })
        }
        open(view, minOf(screenW - dp(24), dp(if (notch() != null) 330 else 290)))
        movable(result, anchor = true)
        followed = view
        host.onAnswer()
        if (wave != null) {
            hearing = true
            // After the sound that asks for attention, and once the wake phrase has let go of the microphone.
            view.postDelayed({ listenHere(view, words, wave, hint) }, 600)
        }
        // Long enough to read and follow up, then back to the bubble.
        // A picture that is being looked at isn't taken away.
        fun end() { if (panel === view) { if (viewer == null) showBubble() else view.postDelayed(::end, 6000) } }
        if (!stay) view.postDelayed(::end, (if (config.wake) 20_000L else 12_000L) + text.length * 50L + lines.size * 1000L + (if (sources.isEmpty()) 0L else 10_000L) + (if (pictures.isEmpty()) 0L else 15_000L) + (if (offer == null) 0L else 10_000L))
    }

    /** Offers to connect the app a task was just done in. One tap goes to the sign-in. */
    private fun offerCard(o: Linked.Offer): View {
        lateinit var card: View
        val icon = ImageView(context).apply {
            runCatching { setImageDrawable(context.packageManager.getApplicationIcon(o.app)) }.onFailure { visibility = View.GONE }
            layoutParams = ui.lp(dp(40), dp(40), right = 12); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        card = ui.column(
            ui.row(icon, ui.column(ui.text(o.name, 15, strong = true, lines = 1), ui.text(o.about, 13, Tone.TEXT2, lines = 2)).apply { layoutParams = ui.lp(0, WRAP, 1f) }),
            ui.button("Connect", primary = true) { showBubble(); host.onConnect(o, true) }.apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 12) },
            ui.button("Dismiss") { card.visibility = View.GONE; host.onConnect(o, false) }.apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 8) },
        ).apply {
            background = ui.flat(Tone.WELL, 18, Tone.LINE); setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = ui.lp(FILL_WIDTH, WRAP, left = 2, right = 4, top = 2, bottom = 6)
        }
        return card
    }

    /** Pictures from the web, one at a time and [wide] at most. A swipe shows the next, a tap makes it large. */
    private fun gallery(all: List<WebPicture>, wide: Int): View {
        val high = dp(200); var at = 0
        // The next one looks in from the side, which shows that there is more.
        val most = if (all.size > 1) wide - dp(28) else wide
        val from = label("", 1).apply { layoutParams = ui.lp(0, WRAP, 1f) }
        val saved = HashMap<Int, String>()
        lateinit var save: TextView
        fun show(i: Int) {
            at = i
            from.text = (if (all.size > 1) "${i + 1} of ${all.size}  " else "") + Web.Source("", all[i].page).host
            save.text = saved[i] ?: "Save"; save.isEnabled = i !in saved
        }
        save = chip("Save") {}
        save.setOnClickListener {
            val i = at
            saved[i] = "Saving…"; show(i)
            host.onKeep(i + 1) { ok -> if (ok) saved[i] = "Saved" else saved.remove(i); if (at == i) { show(i); if (!ok) save.text = "Try again" } }
        }
        val row = ui.row(*all.mapIndexed { i, p ->
            ImageView(context).apply {
                val image = p.image!!
                setImageBitmap(image); scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = "Picture ${i + 1} of ${all.size}" + if (p.caption.isEmpty()) "" else ": ${p.caption}"
                layoutParams = ui.lp((high * image.width / image.height).coerceIn(minOf(most, dp(130)), most), high, right = if (i < all.size - 1) 8 else 0)
                outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(14).toFloat()) }
                clipToOutline = true
                setOnClickListener { enlarge(all, i, saved) { at -> show(at) } }
            }
        }.toTypedArray())
        show(0)
        return ui.column(Strip(context, row, ::show), ui.row(from, save).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 6) }).apply { setPadding(dp(4), 0, dp(4), dp(8)) }
    }

    private var viewer: View? = null
    private fun dropViewer() { viewer?.let { drop(it) }; viewer = null }

    /** The pictures over the whole screen, beginning with [first]. [saved] says what was kept already. */
    private fun enlarge(all: List<WebPicture>, first: Int, saved: HashMap<Int, String>, onSaved: (Int) -> Unit) {
        dropViewer()
        val from = ui.text("", 14, Tone.TEXT2, lines = 2).apply { layoutParams = ui.lp(0, WRAP, 1f, right = 10) }
        lateinit var save: TextView; lateinit var page: TextView; lateinit var large: LargeView
        fun tell(i: Int) {
            from.text = listOf(if (all.size > 1) "${i + 1} of ${all.size}" else "", all[i].caption.ifEmpty { Web.Source("", all[i].page).host }).filter { it.isNotEmpty() }.joinToString("  ")
            save.text = saved[i] ?: "Save"; save.isEnabled = i !in saved
            page.visibility = if (all[i].page.startsWith("http")) View.VISIBLE else View.GONE
        }
        save = chip("Save") {}
        save.setOnClickListener {
            val i = large.at
            saved[i] = "Saving…"; tell(i)
            host.onKeep(i + 1) { ok -> if (ok) saved[i] = "Saved" else saved.remove(i); onSaved(i); if (large.at == i) { tell(i); if (!ok) save.text = "Try again" } }
        }
        page = chip("Open page") { val url = all[large.at].page; dropViewer(); showBubble(); host.onLink(url) }
        large = LargeView(context, all, first, ::tell) { dropViewer() }
        val view = object : FrameLayout(context) {
            override fun dispatchKeyEvent(e: android.view.KeyEvent): Boolean {
                if (e.keyCode != android.view.KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e)
                if (e.action == android.view.KeyEvent.ACTION_UP) dropViewer()
                return true
            }
        }.apply {
            setBackgroundColor(Color.argb(242, 4, 8, 18))
            addView(large, FrameLayout.LayoutParams(FILL_WIDTH, FILL_WIDTH))
            addView(ui.round(R.drawable.ic_close, "Close the picture", size = 44) { dropViewer() }, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.RIGHT))
            addView(ui.row(from, page, save).apply { setPadding(dp(18), dp(10), dp(12), dp(10)) }, FrameLayout.LayoutParams(FILL_WIDTH, WRAP, Gravity.BOTTOM))
            setOnApplyWindowInsetsListener { _, i ->
                val b = i.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                (getChildAt(1).layoutParams as FrameLayout.LayoutParams).setMargins(0, b.top + dp(8), b.right + dp(12), 0)
                (getChildAt(2).layoutParams as FrameLayout.LayoutParams).setMargins(b.left, 0, b.right, b.bottom)
                requestLayout(); i
            }
        }
        val p = wholeScreen().apply { flags = flags and (WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE).inv() }
        if (!put(view, p)) return
        viewer = view; tell(first)
        view.alpha = 0f; view.animate().alpha(1f).setDuration(160).start()
        large.open()
    }

    /** With [seconds] it goes ahead by itself after a countdown, unless the user stops it. */
    fun ask(question: String, target: Rect?, seconds: Int = 0, lines: Int = 4, reply: (Boolean) -> Unit) {
        adding = false
        answer = reply
        fun done(yes: Boolean) { val a = answer; answer = null; a?.invoke(yes) }
        fun no() { done(false); host.onStop() }
        val text = ui.text(question.substringBefore('\n') + if (seconds > 0) "" else "?", 17, strong = true, lines = 5)
        val why = question.substringAfter('\n', "").trim()
        val yes = ui.button("Allow", primary = true) { done(true) }
        val view = box().apply {
            addView(bar(label(if (seconds > 0) "Stop it if this is wrong" else "Waiting for you", 1).apply { layoutParams = ui.lp(0, WRAP, 1f) }, ui.round(R.drawable.ic_stop, "Stop", Style.Kind.WHITE) { no() }))
            addView(ui.column(text).apply {
                setPadding(dp(8), dp(8), dp(10), dp(10))
                if (why.isNotEmpty()) addView(ui.text(why, 14, Tone.TEXT2, lines = lines).apply { layoutParams = ui.lp(WRAP, WRAP, top = 4) })
                addView(ui.row(ui.button(if (seconds > 0) "Stop" else "Don’t allow") { no() }.stretch(), yes.stretch(9))
                    .apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 16) })
            })
        }
        // Keep the card away from the thing it is asking about.
        val low = target != null && target.centerY() > screenH / 2
        show(view, card(if (low) Gravity.TOP else Gravity.BOTTOM, false))
        movable(text, anchor = false)
        target?.let { highlight(it) }
        alert()
        fun tick(left: Int) {
            if (panel !== view || answer == null) return
            if (left == 0) return done(true)
            yes.text = "Go now ($left)"
            view.postDelayed({ tick(left - 1) }, 1000)
        }
        if (seconds > 0) tick(seconds)
    }

    fun cancelApproval() { val a = answer; answer = null; a?.invoke(false) }

    fun point(target: Rect, caption: String) {
        showResult(caption, stay = true)
        highlight(target)
    }

    private fun highlight(target: Rect) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val view = object : View(context) {
            override fun onDraw(canvas: Canvas) {
                val at = IntArray(2).also { getLocationOnScreen(it) }
                val d = resources.displayMetrics.density
                fun ring(width: Float, out: Float, color: Int) {
                    paint.strokeWidth = width * d; paint.color = color
                    // Stay on screen when the target touches an edge.
                    val x = (target.left - at[0] - out * d).coerceAtLeast(3 * d); val y = (target.top - at[1] - out * d).coerceAtLeast(3 * d)
                    canvas.drawRoundRect(x, y, (target.right - at[0] + out * d).coerceAtMost(this.width - 3 * d), target.bottom - at[1] + out * d, 10 * d, 10 * d, paint)
                }
                // A white edge keeps the mark clear on any page.
                ring(12f, 1f, Color.argb(50, 124, 196, 255)); ring(7f, 0f, Color.WHITE); ring(3f, 0f, Tone.ACCENT)
            }
        }
        mark = view
        put(view, wholeScreen())
    }

    fun setVisible(visible: Boolean) {
        panel?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        mark?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        cursor?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        viewer?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    }

    /** Reacts to the finger coming down. While moves follow each other quickly, Android may take the touch away before it is lifted. */
    @SuppressLint("ClickableViewAccessibility")
    private fun View.atOnce(run: () -> Unit) = setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) run(); true }

    private val busySpots = ArrayDeque<Pair<Int, Int>>()

    /** Moves the panel off places that are pressed again and again, so Stop can always be reached. */
    fun dodge(places: List<Pair<Int, Int>>) {
        busySpots += places
        while (busySpots.size > 60) busySpots.removeFirst()
        val view = panel ?: return
        if (!covers(places)) return
        val b = around(view)
        val p = view.layoutParams as WindowManager.LayoutParams
        fun hit(top: Int) = busySpots.count { (x, y) -> x in b.left - dp(8)..b.left + b.width + dp(8) && y in top - dp(8)..top + b.height + dp(8) }
        val to = (1..16).map { screenH * it / 18 }.minByOrNull { hit(it) * 10_000 + kotlin.math.abs(it - b.top) } ?: return
        if (hit(to) >= hit(b.top)) return
        p.y = maxOf(0, p.y + if (p.gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM) b.top - to else to - b.top)
        move(view, p)
    }

    /** Whether our own panel lies over any of these places. */
    fun covers(places: List<Pair<Int, Int>>): Boolean {
        val b = around(panel ?: return false)
        return places.any { (x, y) -> x in b.left..b.left + b.width && y in b.top..b.top + b.height }
    }

    /** Lets an injected gesture pass through our own panel. */
    fun setTouchable(touchable: Boolean) {
        val view = panel ?: return
        val p = view.layoutParams as WindowManager.LayoutParams
        p.flags = if (touchable) p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        move(view, p)
    }

    companion object {
        const val THINKING = "Thinking…"
    }
}
