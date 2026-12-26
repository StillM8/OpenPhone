package com.stillm8.openphone

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import android.text.InputType
import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.EditorInfo
import android.text.InputFilter
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

/** Setup is a short climb, one question per screen. After that this is the settings list. */
class MainActivity : Activity() {
    private enum class Page { WELCOME, CHOOSE, ACCESS, READY, HOME, AI, THINKING, PAST, ASK, PERMISSIONS, MEMORY, VOICE, WAYS, NOTCH, LISTENS, TEACH, KEY, MORE }

    private lateinit var ui: Style
    private lateinit var config: Config
    private lateinit var chatGpt: ChatGpt
    private lateinit var sky: SkyView
    private lateinit var holder: FrameLayout
    private var page = Page.HOME
    private var models: List<ChatGpt.ModelInfo>? = null
    private var speeds: Map<String, Long> = emptyMap()
    /** What is happening in the background, shown on the page instead of a dialog. */
    private var busy = ""
    private var problem = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Style(this); config = Config(this); chatGpt = ChatGpt(this)
        // Someone who already used an earlier version has nothing left to set up.
        if (hasAi && screenOn) config.setupDone = true
        sky = SkyView(this)
        holder = FrameLayout(this)
        window.setDecorFitsSystemWindows(false)
        setContentView(FrameLayout(this).apply { addView(sky); addView(holder) })
        holder.setOnApplyWindowInsetsListener { v, i ->
            val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsets.CONSUMED
        }
        val saved = savedInstanceState?.getString("page")?.let { Page.valueOf(it) }
        open(saved ?: if (intent.hasExtra(FIX) && config.setupDone) Page.PERMISSIONS else if (config.setupDone) Page.HOME else Page.WELCOME, animate = false)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putString("page", page.name) }

    /** Permissions change outside the app, so show their real state on the way back. */
    override fun onResume() {
        super.onResume()
        AgentService.onConnected = { if (page != Page.KEY) render() }
        if (page != Page.KEY) render()
        askUnlimitedOnce()
        if (screenOn && AgentService.running == null) holder.postDelayed({ if (stopped && page != Page.KEY && !isDestroyed) render() }, STARTING)
    }
    override fun onNewIntent(new: Intent) { super.onNewIntent(new); if (new.hasExtra(FIX)) open(Page.PERMISSIONS) }
    override fun onPause() { AgentService.onConnected = null; super.onPause() }
    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) { changed(); render() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { back()?.let { open(it) } ?: super.onBackPressed() }

    private fun back() = when (page) {
        Page.CHOOSE -> Page.WELCOME
        Page.ACCESS -> Page.CHOOSE
        Page.READY -> Page.ACCESS
        Page.AI, Page.THINKING, Page.ASK, Page.PERMISSIONS, Page.MEMORY, Page.PAST, Page.VOICE, Page.WAYS, Page.MORE -> Page.HOME
        Page.NOTCH, Page.LISTENS, Page.TEACH -> Page.WAYS
        Page.KEY -> if (config.setupDone) Page.AI else Page.CHOOSE
        Page.WELCOME, Page.HOME -> null
    }

    // ---- state

    private val hasKey get() = config.model.isNotEmpty() && (config.apiKey.isNotEmpty() || config.baseUrl.startsWith("http://"))
    private val hasAi get() = chatGpt.signedIn || hasKey
    private val micOn get() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    /**
     * From Android 17, Advanced Protection can shut out every app that isn't an accessibility tool, whatever its switch says.
     * This is the restriction Android sets when it does; the name is written out because the app is built against an older Android.
     */
    private val shutOut: Boolean
        get() = AgentService.running == null &&
            getSystemService(UserManager::class.java).hasUserRestriction("no_non_tool_accessibility_service")

    private val screenOn: Boolean get() = !shutOut && AgentService.enabled(this)

    /**
     * Switched on in Android's settings, but not running. Xiaomi phones, among others, end it without switching it off,
     * and then nothing that opens OpenPhone works. Just after the app starts, Android may still be connecting it.
     */
    private val stopped: Boolean
        get() = screenOn && AgentService.running == null && SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime() > STARTING

    /** Opens the first of [pages] that this phone has, or else the app's own page in Android's settings. */
    private fun openFirst(vararg pages: Intent) {
        for (p in pages) if (runCatching { startActivity(p) }.isSuccess) return
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private val isAssistant get() = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)

    /** Android has no pop-up for this one; people choose the assistant in its own settings. */
    private fun chooseAssistant() {
        for (page in listOf(Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            if (runCatching { startActivity(Intent(page)) }.isSuccess) return
        toast("Look for Default apps in your phone’s settings")
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun background(doing: String, work: () -> Unit) {
        if (busy.isNotEmpty()) return
        busy = doing; problem = ""
        render()
        Thread {
            val failed = runCatching(work).exceptionOrNull()
            runOnUiThread {
                busy = ""; problem = failed?.let { it.message ?: it.javaClass.simpleName }.orEmpty()
                if (!isDestroyed) render()
            }
        }.start()
    }

    private fun browse(url: String) = startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    // ---- moving between pages

    private fun open(to: Page, animate: Boolean = true) {
        page = to
        problem = ""
        sky.climb(when (to) { Page.WELCOME -> 0f; Page.CHOOSE, Page.KEY -> 0.35f; Page.ACCESS -> 0.65f; Page.READY -> 1f; else -> 0.5f }, animate)
        render()
        if (animate) holder.getChildAt(0)?.apply {
            alpha = 0f; translationY = ui.dp(14).toFloat()
            animate().alpha(1f).translationY(0f).setDuration(300).setInterpolator(ui.ease)
        }
        if (to == Page.AI && chatGpt.signedIn && models == null) background("Loading models") { models = chatGpt.models() }
        if (to == Page.THINKING && chatGpt.signedIn && models == null) background("Loading levels") {
            models = chatGpt.models()
            (models!!.firstOrNull { it.slug == config.chatModel } ?: models!!.firstOrNull())?.let { config.efforts = it.efforts }
        }
    }

    private fun render() {
        val at = (holder.getChildAt(0)?.takeIf { it.tag == page } as? ScrollView)?.scrollY ?: 0
        val view = when (page) {
            Page.WELCOME -> welcome()
            Page.CHOOSE -> choose()
            Page.ACCESS -> access()
            Page.READY -> ready()
            Page.HOME -> home()
            Page.AI -> ai()
            Page.THINKING -> thinking()
            Page.ASK -> askBefore()
            Page.PERMISSIONS -> permissions()
            Page.MEMORY -> memory()
            Page.PAST -> past()
            Page.VOICE -> voice()
            Page.WAYS -> ways()
            Page.NOTCH -> notch()
            Page.LISTENS -> listens()
            Page.TEACH -> teach()
            Page.KEY -> key()
            Page.MORE -> more()
        }
        holder.removeAllViews()
        holder.addView(ScrollView(this).apply {
            tag = page; isFillViewport = true; isVerticalScrollBarEnabled = false
            addView(view)
            if (at > 0) post { scrollTo(0, at) }
        })
    }

    // ---- shared parts

    private fun gap() = View(this).apply { layoutParams = ui.lp(1, 0, 1f) }

    private fun step(title: String, line: String, vararg views: View) = ui.column().apply {
        setPadding(ui.dp(24), ui.dp(24), ui.dp(24), ui.dp(20))
        addView(ui.text(title, 34, strong = true).apply { letterSpacing = -0.026f })
        addView(ui.text(line, 16, Tone.TEXT2).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 8, bottom = 22); setLineSpacing(0f, 1.15f) })
        views.forEach { addView(it) }
    }

    /** Back on the left, a quiet choice, then the one main button at the bottom right. */
    private fun foot(main: String, quiet: String? = null, onQuiet: () -> Unit = {}, onMain: () -> Unit) = ui.row().apply {
        layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 20)
        back()?.let { b -> addView(ui.round(R.drawable.ic_back, "Back", size = 44) { open(b) }.apply { (layoutParams as LinearLayout.LayoutParams).leftMargin = 0 }) }
        addView(gap())
        quiet?.let {
            addView(ui.text(it, 14, Tone.TEXT2).apply {
                gravity = Gravity.CENTER; minHeight = ui.dp(48); setPadding(ui.dp(16), 0, ui.dp(16), 0)
                accessibilityDelegate = ui.asButton; setOnClickListener { onQuiet() }
            })
        }
        addView(ui.button(main, primary = true, height = 48) { onMain() }.apply { setPadding(ui.dp(22), 0, ui.dp(22), 0) })
    }

    private fun sheet(title: String, vararg views: View) = ui.column().apply {
        setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(20))
        addView(ui.column().apply {
            background = ui.surface(); setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(10))
            addView(ui.row(
                ui.round(R.drawable.ic_back, "Back", Style.Kind.BARE, 44) { open(back() ?: Page.HOME) }
                    .apply { (layoutParams as LinearLayout.LayoutParams).leftMargin = ui.dp(-12) },
                ui.text(title, 17, strong = true),
            ))
            if (busy.isNotEmpty()) addView(note(busy, StatusDot.State.BUSY))
            if (problem.isNotEmpty()) addView(note(problem, StatusDot.State.NEEDED))
            views.forEach { addView(it) }
        })
    }

    private fun dot(state: StatusDot.State) = StatusDot(this, state).apply { layoutParams = ui.lp(ui.dp(22), ui.dp(22), right = 13) }

    private fun note(s: String, state: StatusDot.State) = ui.row(
        dot(state), ui.text(s, 14, if (state == StatusDot.State.NEEDED) Tone.WARN else Tone.TEXT2).apply { layoutParams = ui.lp(0, WRAP, 1f) },
    ).apply { setPadding(0, ui.dp(8), 0, ui.dp(8)); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }

    private fun section(s: String) = ui.text(s, 13, Tone.TEXT2, true).apply { setPadding(0, ui.dp(14), 0, ui.dp(4)) }
    private fun hint(s: String) = ui.text(s, 13, Tone.TEXT2).apply { setPadding(0, ui.dp(8), 0, ui.dp(8)); setLineSpacing(0f, 1.15f) }
    private fun line() = View(this).apply { setBackgroundColor(Tone.LINE); layoutParams = ui.lp(FILL_WIDTH, 1) }

    /** The whole row is the button. */
    private fun item(title: String, second: String = "", warn: Boolean = false, start: View? = null, end: View? = null, onClick: () -> Unit) = ui.row().apply {
        minimumHeight = ui.dp(58)
        setPadding(ui.dp(8), ui.dp(9), ui.dp(8), ui.dp(9))
        layoutParams = ui.lp(FILL_WIDTH, WRAP, left = -8, right = -8)
        background = ui.pressable(null, 10)
        start?.let { addView(it) }
        addView(ui.column(ui.text(title, 15, strong = true)).apply {
            layoutParams = ui.lp(0, WRAP, 1f)
            if (second.isNotEmpty()) addView(ui.text(second, 13, if (warn) Tone.WARN else Tone.TEXT2).apply { layoutParams = ui.lp(WRAP, WRAP, top = 2) })
        })
        end?.let { addView(it) }
        accessibilityDelegate = ui.asButton
        setOnClickListener { onClick() }
    }

    private fun chevron() = ui.icon(R.drawable.ic_go, 18, Tone.TEXT2).apply { layoutParams = ui.lp(ui.dp(18), ui.dp(18), left = 10) }
    private fun badge(s: String) = ui.text(s, 13, strong = true).apply {
        background = ui.flat(Tone.FILL, 10); setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4)); layoutParams = ui.lp(WRAP, WRAP, left = 8)
    }

    private fun choice(title: String, second: String, on: Boolean, tag: String? = null, onClick: () -> Unit) =
        item(title, second, start = dot(if (on) StatusDot.State.PICKED else StatusDot.State.EMPTY), end = tag?.let(::badge), onClick = onClick)
            .apply { isSelected = on }

    private fun switchRow(title: String, second: String, on: Boolean, change: (Boolean) -> Unit): View {
        val t = Toggle(this, on).apply { layoutParams = ui.lp(WRAP, WRAP, left = 12) }
        lateinit var row: View
        row = item(title, second, end = t) { t.on = !t.on; row.stateDescription = if (t.on) "On" else "Off"; change(t.on) }
        row.stateDescription = if (on) "On" else "Off"
        return row
    }

    /** Asks for a second tap instead of opening a dialog. */
    private fun careful(title: String, second: String, again: String, run: () -> Unit): View {
        var armed = false
        lateinit var row: LinearLayout
        row = item(title, second) {
            if (armed) run() else {
                armed = true
                ((row.getChildAt(0) as LinearLayout).getChildAt(0) as android.widget.TextView).apply { text = again; setTextColor(Tone.WARN) }
            }
        }
        return row
    }

    private fun accessRows() = arrayOf(
        item("See and tap", if (stopped) "On, but your phone stopped it. Switch it off and on again in the list that opens" else if (screenOn) "On" else if (shutOut) "Android’s Advanced Protection blocks apps like this one. OpenPhone can’t work while it is on" else "To find and press buttons", start = dot(if (stopped) StatusDot.State.NEEDED else if (screenOn) StatusDot.State.OK else StatusDot.State.EMPTY),
            end = if (stopped) badge("Fix") else if (screenOn) null else badge("Turn on")) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
        line(),
        item("Hear you", if (micOn) "On. Your phone’s speech service turns it into text" else "Only while you talk to it. You can type instead",
            start = dot(if (micOn) StatusDot.State.OK else StatusDot.State.EMPTY), end = if (micOn) null else badge("Turn on")) { askMic() },
        line(),
        item("Run without limits", if (unlimited) "On. Battery limits don’t apply to OpenPhone" else "So saving power doesn’t cut it off in the middle of a task",
            start = dot(if (unlimited) StatusDot.State.OK else StatusDot.State.EMPTY), end = if (unlimited) null else badge("Allow")) { askUnlimited() },
    )

    private val unlimited get() = Net.unlimited(this)

    /** Android's own question, with the list of all apps for phones that leave the question out. */
    private fun askUnlimited() {
        if (!unlimited) openFirst(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")).setPackage("com.android.settings"),
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        )
    }

    /** Asks once by itself, for everyone who set OpenPhone up before this existed. After that it waits under Access. */
    private fun askUnlimitedOnce() {
        val asked = getPreferences(MODE_PRIVATE)
        if (!config.setupDone || page != Page.HOME || !screenOn || unlimited || asked.getBoolean("unlimited", false)) return
        asked.edit().putBoolean("unlimited", true).apply()
        askUnlimited()
    }

    private fun askMic() {
        if (micOn) return
        // After two refusals Android no longer shows its question, so go to the switch itself.
        val asked = getPreferences(MODE_PRIVATE)
        if (asked.getBoolean("mic", false) && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } else {
            asked.edit().putBoolean("mic", true).apply()
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
    }

    private fun signIn() = background("Finish signing in in your browser") {
        chatGpt.signIn { url -> runOnUiThread { browse(url) } }
        models = null
        runOnUiThread { if (!config.setupDone) open(Page.ACCESS) else open(Page.HOME) }
    }

    // ---- setup

    private fun welcome() = ui.column().apply {
        setPadding(ui.dp(24), ui.dp(24), ui.dp(24), ui.dp(20))
        addView(View(context).apply { layoutParams = ui.lp(1, 0, 0.8f) })
        addView(ui.row(
            ui.logo(), ui.text("Find bread recipes", 14, lines = 1).apply { layoutParams = ui.lp(0, WRAP, 1f, left = 10, right = 8) },
            StatusDot(context, StatusDot.State.BUSY).apply { layoutParams = ui.lp(ui.dp(18), ui.dp(18)) },
            ui.icon(R.drawable.ic_stop, 32, Tone.INK).apply { background = ui.flat(Tone.TEXT, 16); val p = ui.dp(7); setPadding(p, p, p, p); layoutParams = ui.lp(ui.dp(32), ui.dp(32), left = 10) },
        ).apply {
            background = ui.surface(); setPadding(ui.dp(8), ui.dp(6), ui.dp(6), ui.dp(6))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        })
        addView(gap())
        addView(ui.text("Your phone,\nby voice or text", 36, strong = true).apply { letterSpacing = -0.026f })
        addView(ui.text("Say what you want, or type it. OpenPhone sees your screen and does the tapping.", 16, Tone.TEXT2)
            .apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 10); setLineSpacing(0f, 1.15f) })
        addView(foot("Set up OpenPhone") { open(Page.CHOOSE) })
    }

    private fun choose() = step("Choose your AI", "It reads your screen and works out the steps. You can switch any time.").apply {
        addView(ui.column(
            ui.row(ui.icon(R.drawable.ic_chat, 26), gap(), badge("Best for most people")),
            ui.text(if (chatGpt.signedIn) "ChatGPT is ready" else "Use ChatGPT", 24, strong = true).apply { layoutParams = ui.lp(WRAP, WRAP, top = 56) },
            ui.text(if (chatGpt.signedIn) "Signed in as ${chatGpt.email}." else "Sign in with the account you have. Requests count toward your plan.", 15)
                .apply { layoutParams = ui.lp(WRAP, WRAP, top = 4) },
        ).apply {
            // Dark enough under the words for white text to stay readable.
            background = ui.pressable(GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Tone.SKY, Tone.ACCENT, Tone.INDIGO)).apply { cornerRadius = ui.dp(20).toFloat() }, 20)
            setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(18))
            accessibilityDelegate = ui.asButton
            setOnClickListener { if (chatGpt.signedIn) open(Page.ACCESS) else signIn() }
        })
        addView(ui.column(item("Use a key or your own server", if (hasKey) "Saved: ${config.model}" else "OpenAI, OpenRouter, Ollama and others that work the same way",
            start = ui.icon(R.drawable.ic_key, 22, Tone.ICE).apply { layoutParams = ui.lp(ui.dp(22), ui.dp(22), right = 14) }, end = chevron()) { open(Page.KEY) },
        ).apply { background = ui.surface(20); setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(6)); layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 10) })
        if (busy.isNotEmpty()) addView(note(busy, StatusDot.State.BUSY))
        if (problem.isNotEmpty()) addView(note(problem, StatusDot.State.NEEDED))
        addView(gap())
        addView(if (hasAi) foot("Continue") { open(Page.ACCESS) } else foot("Sign in", "Decide later", { open(Page.ACCESS) }) { signIn() })
    }

    private fun access() = step("Let OpenPhone help on screen", "Android asks you to allow a few things. Screen text, and sometimes a picture, goes to the AI you chose while a task runs.").apply {
        addView(ui.column(*accessRows()).apply {
            background = ui.surface(20); setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(6))
            if (!screenOn && !shutOut) { addView(line()); addView(hint("For See and tap, choose Downloaded apps in the list that opens, then OpenPhone, and switch it on." +
                // Android 13 and newer block this switch for apps installed from a file until allowed once.
                if (Build.VERSION.SDK_INT >= 33) " If it’s greyed out, try it once, then open App info for OpenPhone, tap the three dots and choose Allow restricted settings." else "")) }
        })
        addView(gap())
        addView(when {
            !screenOn -> foot("Turn on See and tap", "Not now", { open(Page.READY) }) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            !micOn -> foot("Turn on microphone", "Type instead", { open(Page.READY) }) { askMic() }
            !unlimited -> foot("Allow it to run without limits", "Not now", { open(Page.READY) }) { getPreferences(MODE_PRIVATE).edit().putBoolean("unlimited", true).apply(); askUnlimited() }
            else -> foot("Continue") { open(Page.READY) }
        })
    }

    private fun ready() = step(
        if (hasAi && screenOn) "You’re ready" else "Almost there",
        if (hasAi && screenOn) "Look for the blue mountain at the edge of your screen. It stays on top of every app."
        else "You can finish the rest in settings whenever you like.",
    ).apply {
        addView(ui.column(
            fact("Tap it", "Type a task, talk, or pick a recent one"), line(),
            fact("Hold it", "Talk instead of typing"), line(),
            fact("Drag it", "Put it wherever it isn’t in the way"), line(),
            item("Make it your assistant", if (isAssistant) "Done. Use your assistant button or gesture" else "Optional. Then your assistant button or gesture opens it",
                end = if (isAssistant) dot(StatusDot.State.OK) else chevron()) { chooseAssistant() },
        ).apply { background = ui.surface(20); setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(6)) })
        addView(gap())
        addView(foot("Start using OpenPhone") { config.setupDone = true; open(Page.HOME) })
    }

    private fun fact(title: String, second: String) = ui.column(ui.text(title, 15, strong = true), ui.text(second, 13, Tone.TEXT2))
        .apply { setPadding(0, ui.dp(11), 0, ui.dp(11)) }

    // ---- settings

    private fun modelName() = models?.firstOrNull { it.slug == config.chatModel }?.name
        ?: config.chatModel.ifEmpty { "suggested model" }.replace("gpt-", "GPT-").split('-').let { p ->
            if (p.size > 2) p.take(2).joinToString("-") + " " + p.drop(2).joinToString(" ") { it.replaceFirstChar(Char::uppercase) } else p.joinToString("-")
        }

    private fun home() = ui.column().apply {
        setPadding(ui.dp(12), ui.dp(20), ui.dp(12), ui.dp(20))
        val missing = when { !hasAi -> "Choose an AI to start"; shutOut -> "Android’s Advanced Protection is blocking OpenPhone"; !screenOn -> "Turn on See and tap to start"; stopped -> "Your phone stopped OpenPhone. Tap Access to fix it"; else -> "" }
        addView(ui.row(
            ui.logo(44),
            ui.column(ui.text("OpenPhone", 26, strong = true), ui.text(missing.ifEmpty { if (config.notch && config.notchStyle != NotchStyle.HIDDEN) "Ready. Tap the camera at the top in any app" else if (config.hideBubble) "Ready. The bubble is hidden" else "Ready. Tap the mountain in any app" }, 14, if (missing.isEmpty()) Tone.TEXT2 else Tone.WARN))
                .apply { layoutParams = ui.lp(0, WRAP, 1f, left = 14) },
        ).apply { setPadding(ui.dp(8), 0, ui.dp(8), 0); layoutParams = ui.lp(FILL_WIDTH, WRAP, bottom = 18) })
        addView(ui.column(
            item("Your AI", when { chatGpt.signedIn -> "ChatGPT, ${modelName()}"; hasKey -> config.model; else -> "Not chosen yet" }, !hasAi, end = chevron()) { open(Page.AI) }, line(),
            item("Thinking", Thinking.name(config.effort), end = chevron()) { open(Page.THINKING) }, line(),
            *(if (chatGpt.signedIn) arrayOf(switchRow("Fast mode", "Quicker answers. Uses up your plan at least twice as quickly", config.fast) { config.fast = it; if (it) tryFast() }, line()) else emptyArray()),
            item("Ask before", if (config.askEveryTime) "Every action" else "Paying, deleting, installing and giving access", end = chevron()) { open(Page.ASK) }, line(),
            item("Memory", if (!config.remembers) "Off" else config.memories.size.let { if (it == 0) "Nothing yet. Say “remember that…”" else if (it == 1) "1 thing about you" else "$it things about you" },
                end = chevron()) { open(Page.MEMORY) }, line(),
            item("History", config.past.lastOrNull()?.let { "Last: ${it.task.take(60)}" } ?: "What it did for you will be here", end = chevron()) { open(Page.PAST) }, line(),
            item("Voice", "${Speech.LANGUAGES.first { it.first == config.speechLanguage }.second}, ${if (config.speechOnPhone) "on this phone" else "Google online"}", end = chevron()) { open(Page.VOICE) }, line(),
            item("Access", when { !screenOn -> "See and tap is off"; stopped -> "Stopped by your phone"; !micOn -> "Microphone is off. You can still type"; !unlimited -> "Battery limits are on"; else -> "Everything is on" }, !screenOn || stopped || !micOn || !unlimited, end = chevron()) { open(Page.PERMISSIONS) }, line(),
            item("Ways to open", listOfNotNull(
                "bubble".takeIf { !config.hideBubble }, "notch".takeIf { config.notch }, "notification".takeIf { config.notification }, "“Hey ${config.name}”".takeIf { config.wake },
                "assistant button".takeIf { isAssistant },
            ).joinToString().replaceFirstChar(Char::uppercase).ifEmpty { "Home screen, top panel and more" }, end = chevron()) { open(Page.WAYS) }, line(),
            switchRow("Open at the bottom", "Buttons and answers near your thumb. You can also drag them up or down", config.low) { config.low = it; changed() }, line(),
            switchRow("Show the cursor", "See where it is about to tap and scroll", config.showCursor) { config.showCursor = it }, line(),
            switchRow("Send pictures of the screen", "Only when the text on it isn’t enough", config.sendScreenshots) { config.sendScreenshots = it }, line(),
            item("More", "Version ${packageManager.getPackageInfo(packageName, 0).versionName}", end = chevron()) { open(Page.MORE) },
        ).apply { background = ui.surface(); setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(6)) })
    }

    private fun pick(m: ChatGpt.ModelInfo) {
        config.chatModel = m.slug
        config.efforts = m.efforts
        if (config.effort !in m.efforts) config.effort = m.efforts.first()
        render()
    }

    private fun ai() = sheet("Your AI").apply {
        val box = getChildAt(0) as LinearLayout
        if (chatGpt.signedIn) {
            box.addView(item("ChatGPT", chatGpt.email.ifEmpty { "Signed in" }, start = dot(StatusDot.State.OK)) {})
            models?.let { list ->
                box.addView(section("Model"))
                val current = config.chatModel.ifEmpty { list.firstOrNull()?.slug.orEmpty() }
                list.forEach { m ->
                    val time = speeds[m.slug]?.let { "%.1f s, the slower of two tries".format(it / 1000.0) }.orEmpty()
                    val fastest = speeds.isNotEmpty() && speeds.minByOrNull { it.value }?.key == m.slug
                    box.addView(choice(m.name, time, m.slug == current, if (fastest) "Fastest" else null) { pick(m) })
                }
                box.addView(line())
                box.addView(item("Time each model", "Takes about a minute and uses a little of your plan", end = chevron()) { background("Timing your models") { time(list) } })
            }
            box.addView(line())
            box.addView(item("See your usage", "Opens ChatGPT", end = chevron()) { browse("https://chatgpt.com/settings/usage") })
            box.addView(line())
            box.addView(careful("Sign out", "", "Tap again to sign out") {
                background("Signing out") {
                    val revoked = chatGpt.signOut()
                    models = null; speeds = emptyMap()
                    if (!revoked) runOnUiThread { toast("Signed out here. Also disconnect OpenPhone in ChatGPT settings.") }
                }
            })
        } else {
            box.addView(item("Use ChatGPT", "Sign in with the account you have", start = dot(StatusDot.State.EMPTY), end = badge("Suggested")) { signIn() })
        }
        box.addView(line())
        box.addView(item("Use a key or your own server", when {
            chatGpt.signedIn && hasKey -> "Saved. Used when you’re signed out of ChatGPT"; hasKey -> config.model
            chatGpt.signedIn -> "Used when you’re signed out of ChatGPT"; else -> "OpenAI, OpenRouter, Ollama and others that work the same way"
        }, end = chevron()) { open(Page.KEY) })
    }

    private fun time(list: List<ChatGpt.ModelInfo>) {
        val prompt = "Task: Open the battery page\nApp: com.android.settings\nPast actions:\nElements:\n" +
            "0. button \"Wi-Fi\"\n1. button \"Bluetooth\"\n2. button \"Battery\"\n3. button \"Display\""
        speeds = list.take(8).mapNotNull { m ->
            val effort = m.efforts.first()
            val ms = (1..2).map {
                val start = System.currentTimeMillis()
                runCatching { PlanModel(chatGpt, m.slug, effort).ask(prompt, null) }.fold({ System.currentTimeMillis() - start }, { Long.MAX_VALUE })
            }.max()
            Log.i("OpenPhone", "Speed ${m.slug} $effort: ${if (ms == Long.MAX_VALUE) "failed" else "$ms ms"}")
            if (ms == Long.MAX_VALUE) null else m.slug to ms
        }.toMap()
        if (speeds.isEmpty()) throw IllegalStateException("No model answered. Check your connection and try again.")
    }

    /** One tiny question, so the switch doesn't promise a speed this model or plan doesn't have. */
    private fun tryFast() {
        Thread {
            var refused = false
            val said = runCatching {
                val model = PlanModel(chatGpt, config.chatModel.ifEmpty { chatGpt.models().first().slug }, config.effort, true) { refused = true }
                model.ask("Task: Go back\nApp: test\nPast actions:\nElements:", null)
            }
            runOnUiThread {
                if (refused) { config.fast = false; if (!isDestroyed) render() }
                toast(when {
                    refused -> "Fast mode isn’t available for this model"
                    said.isFailure -> "Couldn’t check Fast mode. Try a task and see"
                    // The lane in the answer says "default" with a ChatGPT sign-in even when it was fast, so it proves nothing.
                    else -> "Fast mode is on"
                })
            }
        }.start()
    }

    private fun thinking() = sheet("Thinking").apply {
        val box = getChildAt(0) as LinearLayout
        (if (chatGpt.signedIn) config.efforts else Thinking.COMMON).forEach { level ->
            val about = when (level) { "low" -> "Quick, and enough for most tasks"; "medium" -> "For tasks with many steps"; "high" -> "Careful, and noticeably slower"; else -> "" }
            box.addView(choice(Thinking.name(level), about, level == config.effort, if (level == Thinking.DEFAULT) "Suggested" else null) { config.effort = level; render() })
        }
        box.addView(hint("More thinking is slower and uses more of your plan."))
    }

    private fun askBefore() = sheet("Ask before",
        choice("Only when it matters", "Always asks before paying, ordering, deleting, installing and giving access. What you told it to send goes out after a 4 second countdown", !config.askEveryTime, "Suggested") { config.askEveryTime = false; render() },
        choice("Every action", "Slower. You approve each step", config.askEveryTime) { config.askEveryTime = true; render() },
        hint("In banking and payment apps it always asks. It never opens password apps or fills in passwords. You can press Stop at any time."),
    )

    /** Settings that change what is on screen take effect at once. */
    /** Puts a change into effect, or says why it can't. */
    private fun changed() { AgentService.running?.applyWays() ?: if (stopped) toast("Your phone stopped OpenPhone, so this can’t work yet. See Access") else Unit }

    private val notesOn get() = getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
    private fun askNotes() {
        if (notesOn) return
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            (page != Page.WAYS || !getPreferences(MODE_PRIVATE).getBoolean("notes", false) || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("notes", true).apply()
            return requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 3)
        }
        // Before Android 13, and after two refusals, only the phone's own switch helps.
        toast("Your phone blocks notifications from OpenPhone. Allow them here")
        openFirst(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }

    private fun ways() = sheet("Ways to open",
        switchRow("Bubble", "Drag it onto the × at the bottom to hide it", !config.hideBubble) { config.hideBubble = !it; changed(); render() }, line(),
        item("Around the notch", if (config.notch) "On, ${config.notchStyle.title.lowercase()}. Choose a style and fit it to your camera" else "Sit around the camera, with or without the bubble", end = chevron()) { open(Page.NOTCH) }, line(),
        switchRow("Notification", "Talk, Type and Open in the panel at the top", config.notification) { config.notification = it; if (it) askNotes(); changed() }, line(),
        named(switchRow("Say “Hey ${config.name}”", "${if (config.wake && Wake.muted) "Your phone is giving it silence instead of sound right now. " else ""}Tap the name to change it. What it hears stays on this phone${if (WakeModel.ready(this)) "" else ". Downloads 14 MB first"}", config.wake) {
            if (it) startWake() else { config.wake = false; changed(); render() }
        }), line(),
        *(if (!config.wake) emptyArray() else arrayOf(
            item("When it listens", config.listens.name(config.listenSeconds), end = chevron()) { open(Page.LISTENS) }, line(),
            switchRow("Say it all in one go", "“Hey ${config.name}, open YouTube” without a pause. English only, and it makes more mistakes than Google${if (WakeModel.speechReady(this)) "" else ". Downloads ${WakeModel.SPEECH_MB} MB first"}", config.oneBreath) { startBreath(it) }, line(),
            item("Teach it your voice", if (config.taught) "Done. Do it again if it misses you" else "Say it three times, so it knows how you say it", end = chevron()) { open(Page.TEACH) }, line(),
        )),
        item("Top panel button", if (Build.VERSION.SDK_INT >= 33) "Adds OpenPhone next to Wi-Fi and Bluetooth" else "Swipe down from the top, tap edit, then drag OpenPhone up", end = if (Build.VERSION.SDK_INT >= 33) chevron() else null) { addTile() }, line(),
        item("Home screen bar", "Type or talk from your home screen", end = chevron()) { addBar() }, line(),
        item("Default assistant", if (isAssistant) "OpenPhone. Use your phone’s assistant button or gesture" else "Use your phone’s assistant button or gesture",
            end = if (isAssistant) dot(StatusDot.State.OK) else chevron()) { chooseAssistant() },
        hint("You can also hold the OpenPhone app icon and choose Talk or Type, or drag one of them onto your home screen."),
    )

    /** Turns the name in a row's title into a field: grey over a dotted line until someone types their own. */
    private fun named(row: View): View {
        val column = (row as LinearLayout).getChildAt(0) as LinearLayout
        val name = EditText(this).apply {
            setText(config.name.takeIf { it != Names.DEFAULT }.orEmpty())
            // The field is as wide as the longer of the two, so the hint is only there while it shows.
            fun fit() { hint = if (text.isEmpty()) Names.DEFAULT else null }
            fit(); doAfterChange { fit() }
            textSize = 15f; typeface = ui.bold; letterSpacing = -0.015f; setTextColor(Tone.TEXT); setHintTextColor(Tone.TEXT3)
            background = ui.dotted(Tone.TEXT2); setPadding(0, ui.dp(2), 0, ui.dp(4)); minWidth = ui.dp(32); minHeight = 0; minimumHeight = 0
            isSingleLine = true; filters = arrayOf(InputFilter.LengthFilter(Names.LONGEST))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE; contentDescription = "Name to call it by"
            setOnEditorActionListener { v, _, _ ->
                v.clearFocus(); getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0); true
            }
            setOnFocusChangeListener { _, on -> if (!on) rename(text.toString()) }
        }
        column.removeViewAt(0)
        column.addView(ui.row(ui.text("Say “Hey ", 15, strong = true), name, ui.text("”", 15, strong = true)).apply { gravity = Gravity.TOP; isBaselineAligned = true }, 0)
        // Otherwise the field would take the focus as soon as the page opens.
        column.isFocusableInTouchMode = true
        return row
    }

    private fun EditText.doAfterChange(run: () -> Unit) = addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) = run()
    })

    private fun rename(typed: String) {
        val name = Names.clean(typed)
        if (name == config.name) return
        config.name = name
        Thread {
            val sounds = WakeModel.sounds(applicationContext, name)
            runOnUiThread {
                if (config.name != name) return@runOnUiThread
                config.phrases = sounds; config.taught = false
                changed()
                // Spelling says little about how someone says a name, so ask to hear it.
                if (config.wake && micOn && page == Page.WAYS && WakeModel.ready(this)) open(Page.TEACH)
            }
        }.start()
    }

    private fun startBreath(on: Boolean) {
        config.oneBreath = on && WakeModel.speechReady(this)
        if (on && !config.oneBreath) background("Downloading what it needs to write down speech, ${WakeModel.SPEECH_MB} MB") { WakeModel.downloadSpeech(this); config.oneBreath = true }
    }

    /** Turns the seconds in a row's title into a field, like the name in [named]. */
    private fun timed(row: LinearLayout, kind: Config.Listens): View {
        val column = row.getChildAt(1) as LinearLayout
        val field = EditText(this).apply {
            hint = Config.LISTEN_SECONDS.toString()
            setText(config.listenSeconds.takeIf { it != Config.LISTEN_SECONDS }?.toString().orEmpty())
            textSize = 15f; typeface = ui.bold; letterSpacing = -0.015f; setTextColor(Tone.TEXT); setHintTextColor(Tone.TEXT3)
            background = ui.dotted(Tone.TEXT2); setPadding(0, ui.dp(2), 0, ui.dp(4)); minWidth = ui.dp(22); minHeight = 0; minimumHeight = 0
            gravity = Gravity.CENTER; isSingleLine = true; filters = arrayOf(InputFilter.LengthFilter(3))
            inputType = InputType.TYPE_CLASS_NUMBER; imeOptions = EditorInfo.IME_ACTION_DONE; contentDescription = "Seconds after you unlock"
            doAfterChange { config.listenSeconds = text.toString().toIntOrNull()?.takeIf { it > 0 } ?: Config.LISTEN_SECONDS }
            setOnEditorActionListener { v, _, _ ->
                v.clearFocus(); getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0)
                // Whoever types a time wants that choice.
                config.listens = kind; changed(); render(); true
            }
        }
        column.removeViewAt(0)
        column.addView(ui.row(ui.text(kind.title, 15, strong = true), field, ui.text(kind.after.orEmpty(), 15, strong = true)).apply { gravity = Gravity.TOP; isBaselineAligned = true }, 0)
        column.isFocusableInTouchMode = true
        return row
    }

    private fun listens() = sheet("When it listens",
        *Config.Listens.entries.map {
            val row = choice(it.name(config.listenSeconds), it.about, it == config.listens, if (it == Config.Listens.HOME) "Suggested" else null) { config.listens = it; changed(); render() }
            if (it.after == null) row else timed(row, it)
        }.toTypedArray(),
        hint("Android shows a green microphone at the top whenever any app listens, and no app can hide it. The bubble, the notch and the other ways to open it work without it."),
    )

    private fun teach(): View {
        val phrase = ui.text("“Hey ${config.name}”", 24, strong = true).apply { gravity = Gravity.CENTER; layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 22) }
        val wave = WaveView(this).apply { layoutParams = ui.lp(ui.dp(190), ui.dp(54), top = 14); visibility = View.INVISIBLE }
        val dots = List(Learn.TAKES) { dot(StatusDot.State.EMPTY).apply { layoutParams = ui.lp(ui.dp(22), ui.dp(22), left = 6, right = 6) } }
        val says = ui.text("Say it three times, the way you always would. Your recordings stay in memory and are gone when it is done.", 14, Tone.TEXT2)
            .apply { gravity = Gravity.CENTER; layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 14); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        lateinit var start: android.widget.TextView
        start = ui.button("Start", primary = true) {
            if (!micOn) { askMic(); return@button }
            start.visibility = View.INVISIBLE; wave.visibility = View.VISIBLE
            dots.forEach { it.state = StatusDot.State.EMPTY }
            val name = config.name
            fun here() = page == Page.TEACH && wave.isAttachedToWindow && !isDestroyed
            fun show(run: () -> Unit) = runOnUiThread { if (here()) run() }
            Thread {
                val takes = mutableListOf<FloatArray>()
                Learn.recording = true
                val good = try {
                    Thread.sleep(500)  // until the wake phrase has let go of the microphone
                    while (takes.size < Learn.TAKES && here()) {
                        show { says.text = if (takes.isEmpty()) "Say “Hey $name”" else "Again" }
                        val take = Learn.take({ here() }) { level -> wave.target = level } ?: break
                        takes += take
                        val n = takes.size
                        show { dots[n - 1].state = StatusDot.State.OK; says.text = if (n == Learn.TAKES) "Learning…" else "Good" }
                        Thread.sleep(400)
                    }
                    wave.target = 0f
                    if (takes.size < Learn.TAKES) null else WakeModel.learn(applicationContext, name, takes)
                } catch (e: Exception) { Log.w("OpenPhone", "Learning failed: ${e.javaClass.simpleName} ${e.message}"); null }
                finally { Learn.recording = false }
                Log.i("OpenPhone", "Learned from ${takes.size} takes: ${good?.lines()?.count { it.isNotEmpty() } ?: 0} versions")
                show {
                    wave.visibility = View.INVISIBLE; start.visibility = View.VISIBLE
                    if (good != null && config.name == name) {
                        config.phrases = good; config.taught = true; changed()
                        start.text = "Do it again"; says.text = "Got it. Go to your home screen and say “Hey $name”."
                    } else {
                        dots.forEach { it.state = StatusDot.State.EMPTY }; start.text = "Try again"
                        says.text = if (takes.size < Learn.TAKES) "I didn’t hear anything. Check that nothing covers the microphone." else "Those three sounded too different. Try somewhere quieter, or pick a longer name."
                    }
                }
            }.start()
        }
        return sheet("Teach it your voice", ui.column(phrase, wave, ui.row(*dots.toTypedArray()).apply { layoutParams = ui.lp(WRAP, WRAP, top = 10) }, says,
            start.apply { layoutParams = ui.lp(WRAP, WRAP, top = 18, bottom = 12) }).apply { gravity = Gravity.CENTER_HORIZONTAL })
    }

    /** The listening engine comes with the first use, not with the app. */
    private fun startWake() {
        fun on() { config.wake = true; changed(); if (!micOn) askMic(); render() }
        if (WakeModel.ready(this)) return on()
        background("Downloading what it needs to listen, 14 MB") { WakeModel.download(this); runOnUiThread { on() } }
    }

    private fun notch() = sheet("Around the notch",
        switchRow("Sit around the notch", "It rests beside the camera and opens downwards while it works", config.notch) { config.notch = it; changed(); render() },
    ).apply {
        if (!config.notch) return@apply
        val box = getChildAt(0) as LinearLayout
        box.addView(line())
        val place = Notch.place(this@MainActivity)
        val fit = NotchFitView(this@MainActivity, config, place) { AgentService.running?.onFit() }
        box.addView(ui.row(*NotchStyle.entries.map { style ->
            val on = style == config.notchStyle
            ui.column(
                NotchTile(this@MainActivity, style, on).apply { layoutParams = ui.lp(FILL_WIDTH, ui.dp(48)) },
                ui.text(style.title, 12, if (on) Tone.TEXT else Tone.TEXT2, on, 1).apply { gravity = Gravity.CENTER; layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 5) },
            ).apply {
                layoutParams = ui.lp(0, WRAP, 1f, 3, 0, 3, 0); isSelected = on; accessibilityDelegate = ui.asButton
                setOnClickListener { config.notchStyle = style; changed(); render() }
            }
        }.toTypedArray()).apply { setPadding(0, ui.dp(12), 0, 0) })
        box.addView(fit.apply { layoutParams = ui.lp(FILL_WIDTH, ui.dp(190), top = 12, bottom = 4) })
        box.addView(hint("Drag the dots to change the size. Drag the shape to move it. The real one at the top follows along." +
            if (place.hole.width() == 0) " Your phone doesn’t say where its camera is, so go by the top of the screen." else ""))
        box.addView(ui.row(
            ui.button("Reset") { config.fitting = Notch.Fitting(); fit.refit(); AgentService.running?.onFit() }, gap(),
            ui.button("See it work", primary = true) {
                val agent = AgentService.running
                when {
                    agent == null -> toast("Turn on See and tap first, under Access")
                    else -> agent.onDemo()
                }
            },
        ).apply { setPadding(0, ui.dp(8), 0, ui.dp(6)) })
        box.addView(line())
        box.addView(switchRow("Keep the clock and icons in view", "It opens below them. Off, it opens over them", config.clearBar) { config.clearBar = it; changed() })
    }

    private fun addTile() {
        if (Build.VERSION.SDK_INT < 33) return
        getSystemService(android.app.StatusBarManager::class.java).requestAddTileService(
            android.content.ComponentName(this, OpenTile::class.java), "OpenPhone", android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_mark), mainExecutor,
        ) { if (it == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) toast("It is already there") }
    }

    private fun addBar() {
        val manager = getSystemService(android.appwidget.AppWidgetManager::class.java)
        if (!manager.isRequestPinAppWidgetSupported || !manager.requestPinAppWidget(android.content.ComponentName(this, OpenBar::class.java), null, null))
            toast("Hold an empty spot on your home screen, choose Widgets, then OpenPhone")
    }

    private fun memory() = sheet("Memory").apply {
        val box = getChildAt(0) as LinearLayout
        box.addView(switchRow("Remember things about me", "From what you say, never from your screen", config.remembers) { config.remembers = it })
        val (view, field) = input("Add something yourself", "")
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        field.hint = "My brother’s name is…"
        box.addView(view)
        val warn = hint("Passwords, codes and card numbers can’t be saved here.").apply { setTextColor(Tone.WARN); visibility = View.GONE }
        box.addView(warn)
        box.addView(ui.row(gap(), ui.button("Save", primary = true) {
            val fact = field.text.toString().trim()
            when {
                fact.isEmpty() -> Unit
                !Memory.allowed(fact) -> warn.visibility = View.VISIBLE
                else -> { config.memories = Memory.add(config.memories, fact); render() }
            }
        }).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 10, bottom = 4) })
        val list = config.memories
        if (list.isNotEmpty()) {
            box.addView(section("What it knows"))
            list.reversed().forEach { fact ->
                box.addView(ui.row(
                    ui.text(fact, 15).apply { layoutParams = ui.lp(0, WRAP, 1f); setPadding(0, ui.dp(12), 0, ui.dp(12)) },
                    ui.round(R.drawable.ic_close, "Forget $fact", Style.Kind.BARE, 44) { config.memories = config.memories - fact; render() },
                ))
                box.addView(line())
            }
            box.addView(careful("Forget everything", "", "Tap again to forget everything") { config.memories = emptyList(); render() })
        }
        box.addView(hint("Kept encrypted on this phone and sent to your AI with each task."))
    }

    private fun past() = sheet("History").apply {
        val box = getChildAt(0) as LinearLayout
        val list = config.past.reversed()
        if (list.isEmpty()) box.addView(hint("Nothing yet."))
        list.forEach { p ->
            box.addView(ui.column(ui.text(p.task, 15, strong = true), ui.text(Past.ago(p.at, System.currentTimeMillis()), 12, Tone.TEXT3), ui.text(p.result, 14, Tone.TEXT2).apply { setTextIsSelectable(true) },
                *p.found.map { ui.text("• $it", 14, Tone.TEXT2).apply { setTextIsSelectable(true) } }.toTypedArray()).apply { setPadding(0, ui.dp(12), 0, ui.dp(12)) })
            box.addView(line())
        }
        if (list.isNotEmpty()) box.addView(careful("Clear history", "", "Tap again to clear it") { config.past = emptyList(); render() })
        box.addView(hint("The last ${Past.MAX} tasks, kept encrypted on this phone. The last 8 go to your AI with each task, so you can ask about them or go on from there."))
    }

    private fun voice() = sheet("Voice").apply {
        val box = getChildAt(0) as LinearLayout
        box.addView(section("Who listens"))
        box.addView(choice("Google online", "Understands best. Your voice goes to Google", !config.speechOnPhone, "Suggested") { config.speechOnPhone = false; render() })
        box.addView(choice("Your phone’s own service", "Usually stays on the phone. Makes more mistakes", config.speechOnPhone) { config.speechOnPhone = true; render() })
        box.addView(section("Language and accent"))
        Speech.LANGUAGES.forEach { (tag, name) ->
            box.addView(choice(name, if (tag.isEmpty()) "Now ${java.util.Locale.forLanguageTag(Speech.language(context, Config(context))).displayName}".takeIf { config.speechLanguage.isEmpty() }.orEmpty() else "",
                config.speechLanguage == tag) { config.speechLanguage = tag; render() })
        }
    }

    private fun permissions() = sheet("Access", *accessRows(), *keepRows())

    /** Xiaomi's own switches that decide whether an app may stay running. Android has no way to read or set them. */
    private fun keepRows(): Array<View> = if (!XIAOMI) emptyArray() else arrayOf(
        line(),
        hint("Your phone closes apps in the background, and then OpenPhone can’t hear or open. These two stop that:"),
        item("Autostart", "Switch it on for OpenPhone", end = chevron()) {
            openFirst(Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
        },
        line(),
        *if (!Net.saving(this)) emptyArray() else arrayOf(
            hint("Power saving is on. Google’s speech service may lose its internet then. If it does, OpenPhone opens Google’s own voice window instead."),
        ),
        item("Battery saver", "Choose No restrictions", end = chevron()) {
            openFirst(Intent().setClassName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity")
                .putExtra("package_name", packageName).putExtra("package_label", "OpenPhone"))
        },
        *if (!holdsBack) emptyArray() else arrayOf(
            line(),
            item("Wi-Fi traffic mode", "It’s on, and holds back the internet of apps that aren’t in front, also Google’s voice typing. In Wi-Fi settings, open Wi-Fi assistant, then Traffic mode, and switch it off", end = badge("Fix")) {
                startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
            },
        ),
    )

    private val holdsBack get() = Net.heldBack(this)

    /** What happened lately, for a bug report. The log holds steps and errors, never what was said or on screen. */
    private fun report(): String {
        val ends = getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(packageName, 0, 8).joinToString("\n") {
            "${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it.timestamp))}: reason ${it.reason}, status ${it.status}, ${it.description.orEmpty()}"
        }
        val log = runCatching {
            ProcessBuilder("logcat", "-d", "-t", "1500", "-v", "time", "OpenPhone:I", "AndroidRuntime:E", "*:S").redirectErrorStream(true).start()
                .inputStream.bufferedReader().readLines().takeLast(120).joinToString("\n")
        }.getOrDefault("")
        return "OpenPhone ${packageManager.getPackageInfo(packageName, 0).versionName}, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, ${Build.DISPLAY}\n" +
            "Service: on=$screenOn running=${AgentService.running != null}. Bubble hidden=${config.hideBubble}, notch=${config.notch} ${config.notchStyle}, " +
            "traffic mode=$holdsBack, power saving=${Net.saving(this)} unlimited=$unlimited, notification=${config.notification} allowed=$notesOn, wake=${config.wake} muted=${Wake.muted}, microphone=$micOn\n\nEnded:\n$ends\n\nLog:\n$log"
    }

    private fun input(name: String, value: String, secret: Boolean = false): Pair<View, EditText> {
        val e = EditText(this).apply {
            setText(value); textSize = 15f; setTextColor(Tone.TEXT); setHintTextColor(Tone.TEXT3); isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI
            background = ui.flat(Tone.WELL, 14, Tone.FILL_ON); setPadding(ui.dp(14), 0, ui.dp(14), 0)
            setOnFocusChangeListener { _, on -> background = ui.flat(Tone.WELL, 14, if (on) Tone.ICE else Tone.FILL_ON) }
            layoutParams = ui.lp(FILL_WIDTH, ui.dp(48)); contentDescription = name
        }
        return ui.column(section(name), e) to e
    }

    private fun key(): View {
        val (a, url) = input("Address", config.baseUrl)
        val (b, model) = input("Model name", config.model)
        val (c, key) = input("Key", "", true)
        key.hint = if (config.apiKey.isEmpty()) "Paste your key" else "Saved. Leave empty to keep it"
        val warn = hint("").apply { setTextColor(Tone.WARN); visibility = View.GONE }
        return sheet("Key or your own server", a, b, c, hint("Your key is encrypted on this phone. The address above receives your tasks and screen text."), warn,
            ui.row(gap(), ui.button("Save", primary = true) {
                when {
                    !Policy.endpointAllowed(url.text.toString()) -> { warn.text = "Use an address that starts with https. Plain http works only on your own network."; warn.visibility = View.VISIBLE }
                    model.text.isBlank() -> { warn.text = "Add the name of a model that can see pictures."; warn.visibility = View.VISIBLE }
                    else -> {
                        // A saved key is never carried over to a different provider address.
                        if (url.text.toString().trim().trimEnd('/') != config.baseUrl) config.apiKey = ""
                        config.baseUrl = url.text.toString()
                        config.model = model.text.toString()
                        if (key.text.isNotEmpty()) config.apiKey = key.text.toString()
                        toast("Saved")
                        open(if (config.setupDone) Page.AI else Page.ACCESS)
                    }
                }
            }).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 8, bottom = 6) },
        )
    }

    private fun more() = sheet("More",
        item("Copy a problem report", "Recent errors and settings, without what you said or had on screen", end = chevron()) {
            background("Collecting it") { val text = report(); runOnUiThread {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("OpenPhone report", text)); toast("Copied. Paste it wherever you report the problem")
            } }
        }, line(),
        careful("Forget recent and learned tasks", "Removes the shortcuts OpenPhone made from what you asked", "Tap again to forget them") { config.forget(); toast("Forgotten"); render() }, line(),
        item("Set up again", "Your AI and settings stay", end = chevron()) { config.setupDone = false; open(Page.WELCOME) }, line(),
        item("Design based on Opensky", "By Saad Kamal and contributors, MIT license", end = chevron()) { browse("https://github.com/saadkamal/opensky") },
    )

    companion object {
        /** Opens the page that explains what is wrong. */
        const val FIX = "fix"
        private const val STARTING = 4000L
    }
}
