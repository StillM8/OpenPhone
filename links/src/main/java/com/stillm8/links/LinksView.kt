package com.stillm8.links

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.PathInterpolator
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** The colours of the app it is shown in. */
data class Look(
    val text: Int, val soft: Int, val card: Int, val line: Int, val field: Int,
    /** The main button, and what is written on it. */
    val main: Int, val onMain: Int,
    val good: Int, val warn: Int,
    /** Corners of cards, in dp. */
    val round: Int = 22,
    /** Your own letters, plain and strong. Without them it uses the phone's. */
    val font: Typeface? = null, val strong: Typeface? = null,
    /** How far text above and below cards stands in from their edge, in dp. */
    val inset: Int = 4,
)

/**
 * The whole page: what is connected, what can be, and everything needed to connect it. Put it in a scrolling page of your own.
 * Keep one and show it again, so that nothing typed is lost while the browser is in front.
 */
@SuppressLint("ViewConstructor", "SetTextI18n")
class LinksView(context: Context, private val links: Links, private val look: Look) : LinearLayout(context) {
    /** Called when a sign-in in the browser is over. A good moment to bring the app back to the front. */
    var onReturn: () -> Unit = {}
    /** Called when it goes to another page of its own, with the title for it. */
    var onPage: (String) -> Unit = {}
    /** Opens an address. */
    var browse: (String) -> Unit = { getContext().startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

    /** With one, a connected service can be shown in the app, and [feedAbout] says where. */
    var feed: Feed? = null; set(v) { field = v; draw() }
    var feedAbout = "Its events and to-dos, in one list"

    /** What it says at the top before anything is connected. */
    var intro: String? = null; set(v) { field = v; draw() }

    /** With one, people can ask for a service that isn't there, instead of adding one by its address. Gets what they wrote, off the main thread, and throws when it didn't arrive. */
    var wish: ((what: String, why: String) -> Unit)? = null; set(v) { field = v; draw() }
    private var wished = false
    /** What was typed, so it is still there when sending failed. */
    private var wanted = "" to ""

    /** Whether it is at the first page, where there is room for something of your own. */
    val isFirst get() = at == null

    private val main = Handler(Looper.getMainLooper())
    private var at: String? = null
    private var busy = ""
    private var problem = ""
    private var code: Pair<String, String>? = null
    private var turn = 0
    private val parts = HashSet<String>()
    private var changing = false
    /** Shows the way with a key, or the choice of parts, that most people never need. */
    private var more = false
    /** What to show once there is an AI key. */
    private var waiting: String? = null

    /** The title of the page it is at. Empty where yours fits: on the first page, and for a service, which shows its own name. */
    val title: String get() = when (at) { ADD -> "Add another"; WISH -> "Request an integration"; AI -> "AI key"; else -> "" }

    init { orientation = VERTICAL; clipChildren = false; draw() }

    /** Goes back one page. False when it was at the first. */
    fun back(): Boolean {
        if (at == null) return false
        val before = waiting.takeIf { at == AI }
        stop(); waiting = null; open(before)
        return true
    }

    /** Goes to one service right away. */
    fun open(id: String?) {
        at = id; problem = ""; code = null; changing = false; more = false; wished = false; parts.clear()
        links.service(id.orEmpty())?.let { s -> parts += s.parts.map { it.id } }
        draw(); onPage(title)
        for (i in 0 until childCount) getChildAt(i).apply {
            translationY = dp(16 + 4 * i).toFloat(); alpha = 0f
            animate().translationY(0f).alpha(1f).setStartDelay(24L * i).setDuration(380).setInterpolator(FLUID).start()
        }
    }

    private fun stop() { turn++; busy = ""; code = null; links.cancel() }

    private fun work(doing: String, away: Boolean = false, done: () -> Unit = {}, run: () -> Unit) {
        val mine = ++turn
        busy = doing; problem = ""; draw()
        Thread {
            val failed = runCatching(run).exceptionOrNull()
            // The kind of trouble only. What a service says can hold private things.
            if (failed != null) Log.w("Links", "Failed: ${failed.javaClass.simpleName}")
            main.post {
                if (mine != turn) return@post
                busy = ""; code = null
                problem = if (failed == null || failed is SignIn.Cancelled) "" else if (failed is java.io.IOException && failed !is Mcp.Refused) failed.message?.takeIf { it.startsWith("Signing in") } ?: "Can’t reach it. Check your connection and try again" else failed.message ?: "That didn’t work"
                if (failed == null) done()
                draw()
                if (away) onReturn()
            }
        }.start()
    }

    private fun draw() {
        removeAllViews()
        when (val a = at) { null -> first(); ADD -> other(); WISH -> wishes(); AI -> brain(); else -> links.service(a)?.let(::one) ?: run { at = null; first() } }
    }

    // ---- pages

    private fun first() {
        val on = links.connected
        if (on.isEmpty()) add(note(intro ?: "${links.app} can use these for you, without opening their apps. You sign in with each service itself, and choose what it may do.", 16), bottom = 18)
        else { add(label("Connected")); add(card(on.map(::row)), bottom = 18) }
        add(label(if (on.isEmpty()) "Connect" else "Add more"))
        add(card(links.all.filter { it !in on }.map(::row) + if (wish != null) line("Request an integration", "Tell us what to add next", plus = true) { open(WISH) } else line("Something else", "Any service with an MCP address", plus = true) { add() }))
        feed?.brain?.maker?.let { add(card(listOf(line("AI key", "${it.label}. Works out how to show a service") { open(AI) })), top = 12) }
    }

    private fun row(s: Service): View {
        val on = links.isConnected(s.id); val stale = on && links.isStale(s.id)
        return line(s.name, when { stale -> "Sign in again"; on -> links.account(s.id).ifEmpty { if (links.readsOnly(s.id) && !links.onlyLooks) "Only looks" else "Connected" }; else -> s.about }, s, stale) { open(s.id) }
    }

    private fun one(s: Service) {
        add(row(tile(s, 52), column(text(s.name, 21, strong = true), text(if (links.isConnected(s.id)) links.account(s.id).ifEmpty { "Connected" } else s.about, 14, look.soft)).apply { layoutParams = LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(14) } }), bottom = 18)
        code?.let { (code, url) ->
            add(card(listOf(text("Type this code on the page that opens", 15, look.soft), text(code, 34, strong = true).apply { letterSpacing = 0.08f; setPadding(0, dp(6), 0, dp(10)); setTextIsSelectable(true) },
                buttons(button("Open the page", true) { go(url) }, button("Cancel") { stop(); draw() })), 18)); return
        }
        if (busy.isNotEmpty()) { add(card(listOf(row(Spin(context, look.text).apply { layoutParams = LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(13) } }, text(busy, 15)), buttons(button("Cancel") { stop(); draw() })), 18)); return }
        if (problem.isNotEmpty()) add(text(problem, 15, look.warn).apply { accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }, bottom = 14)
        if (links.isConnected(s.id) && !links.isStale(s.id) && !changing) connected(s) else {
            if (links.isStale(s.id)) add(text("The sign-in ran out.", 15, look.warn), bottom = 14)
            when (s.entry) { Entry.GOOGLE -> google(s); Entry.TOKEN -> key(s); Entry.BROWSER -> browser(s); Entry.APP -> phone(s) }
            if (links.isStale(s.id)) add(disconnect(s), top = 18)
        }
        if (s.own && !links.isConnected(s.id)) add(sure("Remove ${s.name}", "Tap again to remove it") { work("Removing", done = { at = null; onPage(title) }) { links.remove(s.id) } }, top = 18)
    }

    private fun connected(s: Service) {
        val tools = links.tools(s.id); val reads = tools.count { it.reads }
        val only = links.readsOnly(s.id)
        if (!links.onlyLooks && s.entry != Entry.APP) add(card(listOf(
            choice("Look and change", "It asks you before anything that matters", !only) { links.setReadsOnly(s.id, false); draw() }, rule(),
            choice("Only look", "It can’t change, send or delete anything there", only) { links.setReadsOnly(s.id, true); draw() },
        )), bottom = 12)
        feed?.takeIf { s.entry != Entry.APP }?.let { f ->
            val state = f.state(s.id)
            add(card(listOf(switch("Show in ${links.app}", when (state) {
                Feed.State.ON, Feed.State.READY -> feedAbout
                Feed.State.NEEDS_AI -> "$feedAbout. AI works out how, once"
                Feed.State.NEEDS_KEY -> "$feedAbout. AI works out how, once, and needs a key for that"
            }, state == Feed.State.ON) { when (state) { Feed.State.ON -> { f.hide(s.id); draw() }; Feed.State.NEEDS_KEY -> { waiting = s.id; open(AI) }; else -> show(f, s) } })), bottom = 12)
        }
        val open = column().apply { visibility = GONE }
        add(card(listOf(line("What it can do", if (s.entry == Entry.APP) tools.joinToString { it.title.lowercase() }.replaceFirstChar(Char::uppercase) else (if (reads == 1) "1 way to look" else "$reads ways to look") + if (tools.size == reads) "" else ", ${tools.size - reads} to change") {
            if (open.childCount == 0) { for ((part, list) in tools.groupBy { it.part }) {
                if (s.parts.size > 1) open.addView(label(s.parts.first { it.id == part }.name).apply { setPadding(0, dp(12), 0, dp(2)) })
                open.addView(text(list.joinToString("\n") { (if (it.reads) "" else "• ") + it.title.ifEmpty { it.name.replace('_', ' ').replaceFirstChar(Char::uppercase) } }, 14, look.soft).apply { setLineSpacing(0f, 1.35f) })
            }; if (tools.any { !it.reads }) open.addView(text("• means it changes something", 13, look.soft).apply { setPadding(0, dp(10), 0, dp(8)) }) }
            open.visibility = if (open.visibility == VISIBLE) GONE else VISIBLE
        }, open)), bottom = 12)
        if (s.parts.size > 1) add(card(listOf(line("Choose what it may use", s.parts.filter { p -> tools.any { it.part == p.id } }.joinToString { it.name }) { changing = true; draw() })), bottom = 12)
        add(disconnect(s))
    }

    private fun disconnect(s: Service) = sure("Disconnect", "Tap again to disconnect") {
        var told = true
        work("Disconnecting", done = { if (!told) problem = "Forgotten on this phone. Also remove ${links.app} in your ${s.name} settings, so the sign-in ends there too." }) { told = links.disconnect(s.id) }
    }

    private fun signIn(s: Service) = work("Waiting for you in the browser", away = true, done = { changing = false }) { links.connect(s.id, parts.toSet()) { url -> main.post { go(url) } } }

    private fun browser(s: Service) {
        add(note(if (s.own) "If it asks for a sign-in, your browser opens. ${links.app} never sees your password." else "Your browser opens and you sign in with ${s.name}. ${links.app} never sees your password.", 15), bottom = 16)
        add(buttons(button("Connect ${s.name}", true) { signIn(s) }))
        if (s.own) withKey(s, "Or use a key", "Key")
    }

    private fun google(s: Service) {
        val simple = links.appId(s.id) != null && !changing
        if (simple) add(note("Choose your account and tap Continue. ${links.app} never sees your password.", 15), bottom = 16)
        val choose = s.parts.size > 1 && (!simple || more)
        if (choose) add(label("What it may use"))
        if (choose) add(Wrap(context, dp(8)).apply { s.parts.forEach { p -> addView(chip(p.name, p.id in parts) { on -> if (on) parts += p.id else if (parts.size > 1) parts -= p.id else return@chip false; true }) } }, bottom = 20)
        if (links.appId(s.id) != null) {
            add(buttons(button("Sign in with Google", true) { signIn(s) }))
            if (simple && !more && s.parts.size > 1) add(quiet("Choose what it may use") { more = true; draw() }, top = 8)
            if (!links.hasOwnId(s.id)) add(quiet("Use another app ID") { links.setAppId(s.id, null); draw() }, top = 8)
            return
        }
        add(label("Once only: your own app ID"))
        val id = field("Client ID"); val secret = field("Client secret", true)
        add(card(listOf(
            text("Google wants every app to have an ID before it can read anything. A personal one is made on one page, and works for your account only.", 15, look.soft), gap(12),
            step(1, "Open Google’s page and make a project"), step(2, "Agree, tap Continue"), step(3, "Copy the two codes it shows into here"), gap(12),
            buttons(button("Open Google’s page") { go(GOOGLE_SETUP) }), gap(14), id, gap(10), secret, gap(14),
            buttons(button("Save and sign in", true) {
                val a = id.text.toString().trim(); val b = secret.text.toString().trim()
                if (!a.endsWith(".apps.googleusercontent.com")) { id.error = "It ends in .apps.googleusercontent.com" } else if (b.isEmpty()) { secret.error = "Copy this one too" } else { links.setAppId(s.id, AppId(a, b)); signIn(s) }
            }),
        ), 18))
    }

    private fun phone(s: Service) {
        val there = links.isThere(s)
        add(note(if (there) "${links.app} uses the ${s.name} app on this phone. There is nothing to sign in to." else "${links.app} uses the ${s.name} app, and it isn’t on this phone yet.", 15), bottom = 16)
        add(buttons(if (there) button("Use ${s.name}", true) { work("One moment") { links.connect(s.id) {} } } else button("Get ${s.name}", true) { go("https://play.google.com/store/apps/details?id=${s.app}") }))
    }

    private fun key(s: Service) {
        if (links.canSignIn(s.id)) {
            add(note("${s.name} opens, and you tap Authorize. ${links.app} never sees your password.", 15), bottom = 16)
            add(buttons(button("Sign in with ${s.name}", true) { signIn(s) }))
            if (more) withKey(s, "Use a key", "Paste the key here") else add(quiet("Use a key instead, to choose single repositories") { more = true; draw() }, top = 8)
            return
        }
        if (links.appId(s.id) != null) add(buttons(button("Sign in with ${s.name}", true) {
            work("Getting a code", away = true) { links.connectWithCode(s.id) { c, url -> main.post { if (at == s.id && busy.isNotEmpty()) { code = c to url; draw() } } } }
        }), bottom = 8)
        withKey(s, if (links.appId(s.id) != null) "Or use a key" else "", "Paste the key here")
    }

    private fun withKey(s: Service, heading: String, hint: String) {
        if (heading.isNotEmpty()) add(label(heading), top = 18)
        val f = field(hint, true)
        add(card(listOfNotNull(
            *(if (s.id != "github") emptyArray() else arrayOf(
                step(1, "Open GitHub’s page. What ${links.app} needs is filled in"), step(2, "Choose which repositories it may see"), step(3, "Tap Generate, copy the key and paste it here"), gap(12),
                buttons(button("Open GitHub’s page") { go(GITHUB_KEY + Uri.encode(links.app)) }), gap(14),
            )), f, gap(14),
            buttons(button("Connect", s.id == "github") { val k = f.text.toString(); if (k.isBlank()) f.error = "Paste the key first" else work("Trying the key") { links.connectWithKey(s.id, k) } }),
        ), 18))
    }

    private fun show(f: Feed, s: Service) = work(if (f.state(s.id) == Feed.State.READY) "One moment" else "AI is working out how to show ${s.name}") { f.show(s.id) }

    private fun brain() {
        val f = feed ?: return
        if (busy.isNotEmpty()) { add(card(listOf(row(Spin(context, look.text).apply { layoutParams = LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(13) } }, text(busy, 15))), 18)); return }
        if (problem.isNotEmpty()) add(text(problem, 15, look.warn).apply { accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }, bottom = 14)
        add(note("Every service writes its things down differently. AI looks once at how one does it, and from then on ${links.app} reads it without AI. It only sees the shape: names, titles and dates are taken out first.", 15), bottom = 16)
        f.brain.maker?.let { m -> add(card(listOf(row(column(text(m.label, 16, strong = true), text("Your key works", 13, look.good)))), 18), bottom = 4); add(sure("Forget this key", "Tap again to forget it") { f.brain.forget(); draw() }); return }
        var maker = Brain.Maker.GEMINI
        val about = text("", 15, look.soft); val get = button("Get a key") { go(maker.page) }; val key = field("Paste the key here", true)
        fun say() { about.text = if (maker == Brain.Maker.GEMINI) "Gemini is free for this. Sign in with Google, make a key and copy it." else "OpenRouter reaches many AIs with one key. This costs less than a cent." }
        val pick = Wrap(context, dp(8))
        fun choose() { pick.removeAllViews(); Brain.Maker.entries.forEach { m -> pick.addView(chip(m.label, m == maker) { maker = m; say(); post { choose() }; true }) } }
        choose(); say()
        add(card(listOf(pick, gap(14), about, gap(12), buttons(get), gap(14), key, gap(14), buttons(button("Save", true) {
            val k = key.text.toString()
            if (k.isBlank()) key.error = "Paste the key first" else work("Trying the key", done = { val s = waiting?.let(links::service); waiting = null; open(s?.id); if (s != null) post { show(f, s) } }) { f.brain.set(maker, k) }
        })), 18))
    }

    /** Goes to the page where a service can be added by its address. */
    fun add() = open(ADD)

    private fun wishes() {
        val send = wish ?: return
        if (busy.isNotEmpty()) { add(card(listOf(row(Spin(context, look.text).apply { layoutParams = LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(13) } }, text(busy, 15))), 18)); return }
        if (wished) {
            add(card(listOf(text("Thank you", 18, strong = true), text("Your request arrived. What is asked for most comes first.", 15, look.soft).apply { setPadding(0, dp(4), 0, dp(14)) },
                buttons(button("Ask for another") { wished = false; draw() })), 18)); return
        }
        if (problem.isNotEmpty()) add(text(problem, 15, look.warn).apply { accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }, bottom = 14)
        add(note("Which app or service should ${links.app} work with?", 16), bottom = 14)
        val what = field("App or service", most = 100).apply { setText(wanted.first) }
        val why = field("What would you use it for? (optional)", most = 500).apply {
            setText(wanted.second); isSingleLine = false; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            gravity = Gravity.TOP; setPadding(dp(14), dp(14), dp(14), dp(14)); layoutParams = LayoutParams(FULL, dp(120))
        }
        add(card(listOf(what, gap(10), why, gap(14), buttons(button("Send", true) {
            wanted = what.text.toString().trim() to why.text.toString().trim()
            if (wanted.first.isEmpty()) what.error = "Write its name first"
            else work("Sending", done = { wished = true; wanted = "" to "" }) { send(wanted.first, wanted.second) }
        })), 18))
        add(note("Only what you write here is sent. Leave out anything private.", 13), top = 12)
    }
    private fun other() {
        if (problem.isNotEmpty()) add(text(problem, 15, look.warn), bottom = 14)
        val name = field("Name"); val url = field("https://…").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
        add(note("Many services have an address for assistants, often called an MCP server. Look for it in their settings or help pages.", 15), bottom = 14)
        add(card(listOf(name, gap(10), url, gap(14), buttons(button("Next", true) {
            runCatching { links.add(name.text.toString(), url.text.toString()) }.onSuccess { open(it.id) }.onFailure { if (name.text.isBlank()) name.error = it.message else url.error = it.message }
        })), 18))
        add(note("Only add one you trust. It sees what ${links.app} asks it.", 13), top = 12)
    }

    private fun go(url: String) { runCatching { browse(url) }.onFailure { problem = "No browser on this phone could open the page"; stop(); draw() } }

    // ---- parts

    private fun dp(v: Number) = (v.toFloat() * resources.displayMetrics.density).toInt()
    private fun add(v: View, top: Int = 0, bottom: Int = 0) = addView(v, LayoutParams(FULL, WRAP).apply { topMargin = dp(top); bottomMargin = dp(bottom) })
    private fun flat(color: Int, round: Int, line: Int? = null) = GradientDrawable().apply { setColor(color); cornerRadius = dp(round).toFloat(); line?.let { setStroke(dp(1), it) } }
    private fun press(back: GradientDrawable?, round: Int, dark: Boolean = false) = RippleDrawable(ColorStateList.valueOf(((if (dark) look.onMain else look.text) and 0xFFFFFF) or 0x30000000), back, flat(Color.WHITE, round))
    private fun text(s: String, size: Int, color: Int = look.text, strong: Boolean = false) = TextView(context).apply {
        text = s; textSize = size.toFloat(); setTextColor(color); setLineSpacing(0f, 1.12f)
        if (strong) { typeface = look.strong ?: BOLD; letterSpacing = -0.015f } else look.font?.let { typeface = it }
    }
    private fun note(s: String, size: Int) = text(s, size, look.soft).apply { setPadding(dp(look.inset), 0, dp(look.inset), 0) }
    private fun label(s: String) = text(s, 13, look.soft, true).apply { setPadding(dp(look.inset), 0, 0, dp(8)); if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }
    private fun gap(h: Int) = View(context).apply { layoutParams = LayoutParams(1, dp(h)) }
    private fun rule() = View(context).apply { setBackgroundColor(look.line); layoutParams = LayoutParams(FULL, maxOf(1, dp(0.7))) }
    private fun column(vararg v: View) = LinearLayout(context).apply { orientation = VERTICAL; v.forEach(::addView) }
    private fun row(vararg v: View) = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; v.forEach(::addView) }
    private fun card(v: List<View>, inside: Int = 6) = column().apply {
        background = flat(look.card, look.round, look.line); setPadding(dp(if (inside > 6) inside else 14), dp(inside), dp(if (inside > 6) inside else 14), dp(inside))
        v.forEach(::addView)
    }
    private fun buttons(vararg v: View) = Wrap(context, dp(8)).apply { v.forEach(::addView) }

    private fun View.asButton(run: () -> Unit) = apply {
        accessibilityDelegate = object : AccessibilityDelegate() { override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(host, info); info.className = "android.widget.Button" } }
        setOnClickListener { run() }
    }

    private fun button(s: String, strong: Boolean = false, run: () -> Unit) = text(s, 15, if (strong) look.onMain else look.text, true).apply {
        gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(20), 0, dp(20), 0)
        background = press(flat(if (strong) look.main else look.line, 24), 24, strong)
    }.asButton(run)

    private fun quiet(s: String, run: () -> Unit) = text(s, 14, look.soft).apply { gravity = Gravity.CENTER_VERTICAL; minHeight = dp(48); setPadding(dp(4), 0, dp(4), 0) }.asButton(run)

    /** Something that can't be taken back asks for a second tap. */
    private fun sure(s: String, again: String, run: () -> Unit): View {
        lateinit var v: TextView; var ready = false
        v = quiet(s) { if (ready) run() else { ready = true; v.text = again; v.setTextColor(look.warn); main.postDelayed({ ready = false; v.text = s; v.setTextColor(look.soft) }, 4000) } } as TextView
        return v
    }

    private fun line(name: String, second: String, s: Service? = null, warn: Boolean = false, plus: Boolean = false, run: () -> Unit) = row().apply {
        minimumHeight = dp(62); setPadding(0, dp(9), 0, dp(9)); background = press(null, 12)
        if (s != null) addView(tile(s, 38)) else if (plus) addView(letter("+", 38, look.line, look.text))
        addView(column(text(name, 16, strong = true), text(second, 13, if (warn) look.warn else look.soft).apply { setPadding(0, dp(2), 0, 0) }), LayoutParams(0, WRAP, 1f).apply { if (s != null || plus) leftMargin = dp(13) })
        addView(Go(context, look.soft), LayoutParams(dp(18), dp(18)).apply { leftMargin = dp(8) })
    }.asButton(run)

    private fun choice(name: String, second: String, on: Boolean, run: () -> Unit) = row().apply {
        minimumHeight = dp(62); setPadding(0, dp(9), 0, dp(9)); background = press(null, 12)
        addView(column(text(name, 16, strong = true), text(second, 13, look.soft).apply { setPadding(0, dp(2), 0, 0) }), LayoutParams(0, WRAP, 1f))
        addView(View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; if (on) setStroke(dp(6), look.main) else setStroke(dp(1.5), look.soft) } }, LayoutParams(dp(21), dp(21)).apply { leftMargin = dp(12) })
        accessibilityDelegate = object : AccessibilityDelegate() { override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(host, info); info.className = "android.widget.RadioButton"; info.isCheckable = true; check(info, on) } }
        setOnClickListener { run() }
    }

    private fun switch(name: String, second: String, on: Boolean, run: () -> Unit) = row().apply {
        minimumHeight = dp(62); setPadding(0, dp(9), 0, dp(9)); background = press(null, 12)
        addView(column(text(name, 16, strong = true), text(second, 13, look.soft).apply { setPadding(0, dp(2), 0, 0) }), LayoutParams(0, WRAP, 1f))
        addView(Toggle(context, on, if (on) look.main else look.line, if (on) look.onMain else look.soft), LayoutParams(dp(48), dp(28)).apply { leftMargin = dp(14) })
        accessibilityDelegate = object : AccessibilityDelegate() { override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(host, info); info.className = "android.widget.Switch"; info.isCheckable = true; check(info, on) } }
        setOnClickListener { run() }
    }

    @Suppress("DEPRECATION") private fun check(info: AccessibilityNodeInfo, on: Boolean) { info.isChecked = on }

    private fun chip(s: String, on: Boolean, change: (Boolean) -> Boolean): View {
        val v = text(s, 15, strong = true).apply { gravity = Gravity.CENTER; minHeight = dp(44); setPadding(dp(17), 0, dp(17), 0) }
        var now = on
        fun show() { v.background = press(flat(if (now) look.main else look.line, 21), 21, now); v.setTextColor(if (now) look.onMain else look.text); v.isSelected = now }
        show()
        return v.asButton { if (change(!now)) { now = !now; show() } }
    }

    private fun step(n: Int, s: String) = row(text("$n", 15, look.soft, true).apply { layoutParams = LayoutParams(dp(22), WRAP) }, text(s, 15).apply { layoutParams = LayoutParams(0, WRAP, 1f) }).apply { gravity = Gravity.TOP; setPadding(0, dp(4), 0, dp(4)) }

    private fun field(hint: String, secret: Boolean = false, most: Int = 4000) = EditText(context).apply {
        filters = arrayOf(android.text.InputFilter.LengthFilter(most))
        this.hint = hint; textSize = 15f; setTextColor(look.text); setHintTextColor(look.soft); isSingleLine = true; contentDescription = hint
        inputType = InputType.TYPE_CLASS_TEXT or if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        // Android writes hints for secrets like a typewriter.
        typeface = look.font ?: Typeface.DEFAULT
        // No password app should offer to keep it, and nothing else should read it.
        if (secret) importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
        background = flat(look.field, 14, look.line); setPadding(dp(14), 0, dp(14), 0); layoutParams = LayoutParams(FULL, dp(50))
    }

    /** The logo of the service, or its first letter where there is none here. Logos belong to their owners. */
    private fun tile(s: Service, size: Int): View {
        val (logo, back) = LOGOS[s.id] ?: return letter(s.name.take(1).uppercase(), size, COLORS[s.id] ?: 0xFF5B6B8C.toInt(), Color.WHITE)
        return ImageView(context).apply {
            setImageResource(logo); background = flat(back, size * 3 / 10); dp(size * 0.24).let { setPadding(it, it, it, it) }
            layoutParams = LayoutParams(dp(size), dp(size)); importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }
    private fun letter(s: String, size: Int, back: Int, front: Int) = text(s, size * 45 / 100, front, true).apply {
        gravity = Gravity.CENTER; includeFontPadding = false; background = flat(back, size * 3 / 10); layoutParams = LayoutParams(dp(size), dp(size)); importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private class Go(context: Context, color: Int) : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = resources.displayMetrics.density * 1.8f }
        override fun onDraw(c: Canvas) { val u = width / 18f; c.drawLine(7 * u, 4.5f * u, 11.5f * u, 9 * u, p); c.drawLine(11.5f * u, 9 * u, 7 * u, 13.5f * u, p) }
    }

    private class Spin(context: Context, color: Int) : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = resources.displayMetrics.density * 2 }
        override fun onDraw(c: Canvas) { val m = p.strokeWidth; c.drawArc(m, m, width - m, height - m, (System.currentTimeMillis() % 900) * 0.4f, 100f, false, p); postInvalidateOnAnimation() }
    }

    private class Toggle(context: Context, private val on: Boolean, back: Int, knob: Int) : View(context) {
        private val b = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = back }
        private val k = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = knob }
        override fun onDraw(c: Canvas) {
            val h = height.toFloat(); val r = h / 2
            c.drawRoundRect(0f, 0f, width.toFloat(), h, r, r, b)
            c.drawCircle(if (on == (layoutDirection == LAYOUT_DIRECTION_LTR)) width - r else r, r, r * 0.72f, k)
        }
    }

    /** Puts what doesn't fit on the next line. */
    private class Wrap(context: Context, private val gap: Int) : ViewGroup(context) {
        override fun onMeasure(w: Int, h: Int) {
            val most = MeasureSpec.getSize(w); var x = 0; var y = 0; var tall = 0
            for (i in 0 until childCount) getChildAt(i).let { v ->
                v.measure(MeasureSpec.makeMeasureSpec(most, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
                if (x > 0 && x + v.measuredWidth > most) { x = 0; y += tall + gap; tall = 0 }
                x += v.measuredWidth + gap; tall = maxOf(tall, v.measuredHeight)
            }
            setMeasuredDimension(most, y + tall)
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            var x = 0; var y = 0; var tall = 0
            for (i in 0 until childCount) getChildAt(i).let { v ->
                if (x > 0 && x + v.measuredWidth > r - l) { x = 0; y += tall + gap; tall = 0 }
                val at = if (layoutDirection == LAYOUT_DIRECTION_RTL) r - l - x - v.measuredWidth else x
                v.layout(at, y, at + v.measuredWidth, y + v.measuredHeight); x += v.measuredWidth + gap; tall = maxOf(tall, v.measuredHeight)
            }
        }
    }

    private companion object {
        const val ADD = "+"
        const val WISH = "?"
        const val AI = "ai"
        const val WRAP = LayoutParams.WRAP_CONTENT
        const val FULL = LayoutParams.MATCH_PARENT
        const val GOOGLE_SETUP = "https://console.cloud.google.com/auth/overview/personal?apis=ws,wsmcp,tasksmcp&clientType=desktop&isAgent=true"
        const val GITHUB_KEY = "https://github.com/settings/personal-access-tokens/new?expires_in=90&contents=write&issues=write&pull_requests=write&actions=read&name="
        val BOLD: Typeface = if (android.os.Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, 600, false) else Typeface.DEFAULT_BOLD
        val FLUID = PathInterpolator(0.22f, 1f, 0.3f, 1f)
        val LOGOS = mapOf("google" to (R.drawable.links_google to Color.WHITE), "github" to (R.drawable.links_github to 0xFF24292F.toInt()), "spotify" to (R.drawable.links_spotify to 0xFF121212.toInt()))
        val COLORS = mapOf("notion" to 0xFF4A4A48, "todoist" to 0xFFD1453B, "linear" to 0xFF5E6AD2, "clickup" to 0xFF7B5CF0, "monday" to 0xFFD83A6B, "atlassian" to 0xFF1D63D8,
            "airtable" to 0xFF1F9DB8, "dropbox" to 0xFF0A5FE0, "canva" to 0xFF0FA3B1, "zapier" to 0xFFE0561B, "stripe" to 0xFF635BFF, "vercel" to 0xFF333333, "cloudflare" to 0xFFDB6B14, "sentry" to 0xFF5A4478, "supabase" to 0xFF2A8C5F,
            "netlify" to 0xFF1B8A8F, "paypal" to 0xFF0A4DA6, "square" to 0xFF3A3A3A, "intercom" to 0xFF2F6BFF, "webflow" to 0xFF2457E0, "wix" to 0xFF3D3D45).mapValues { it.value.toInt() }
    }
}
