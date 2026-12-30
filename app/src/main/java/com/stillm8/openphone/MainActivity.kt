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
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

/** Setup is a short climb, one question per screen. After that this is the settings list. */
class MainActivity : Activity() {
    private enum class Page { WELCOME, CHOOSE, ACCESS, READY, HOME, AI, PAST, ASK, PERMISSIONS, MEMORY, SKILLS, REPORT, VOICE, WAYS, NOTCH, MOTION, TEACH, KEY, MORE, BATTERY, LINKS }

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
        val saved = savedInstanceState?.getString("page")?.let { name -> Page.entries.firstOrNull { it.name == name } }
        open(saved ?: asked(intent) ?: if (intent.hasExtra(FIX) && config.setupDone) Page.PERMISSIONS else if (config.setupDone) Page.HOME else Page.WELCOME, animate = false)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putString("page", page.name) }

    /** Permissions change outside the app, so show their real state on the way back. */
    override fun onResume() {
        super.onResume()
        AgentService.onConnected = { if (page != Page.KEY) render() }
        strip = null; AgentService.running?.onFitting(page == Page.NOTCH)
        if (page != Page.KEY) render()
        askUnlimitedOnce()
        if (screenOn && AgentService.running == null) holder.postDelayed({ if (stopped && page != Page.KEY && !isDestroyed) render() }, STARTING)
    }
    /** One page can be asked for by name, once the app is set up. */
    private fun asked(i: Intent) = i.getStringExtra("page")?.takeIf { config.setupDone }?.let { name -> Page.entries.firstOrNull { it.name.equals(name, true) } }
    override fun onNewIntent(new: Intent) { super.onNewIntent(new); if (new.hasExtra(FIX)) open(Page.PERMISSIONS) else asked(new)?.let { open(it) }
        // The tests add a service of their own.
        if (BuildConfig.DEBUG && new.hasExtra("add")) linksView.add()
    }
    override fun onPause() { AgentService.onConnected = null; AgentService.running?.onFitting(false); super.onPause() }
    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) { changed(); render() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (page == Page.LINKS && linksView.back()) return; back()?.let { open(it) } ?: super.onBackPressed() }

    private fun back() = when (page) {
        Page.CHOOSE -> Page.WELCOME
        Page.ACCESS -> Page.CHOOSE
        Page.READY -> Page.ACCESS
        Page.AI, Page.ASK, Page.PERMISSIONS, Page.MEMORY, Page.SKILLS, Page.REPORT, Page.PAST, Page.VOICE, Page.WAYS, Page.NOTCH, Page.MOTION, Page.MORE, Page.BATTERY, Page.LINKS -> came[page] ?: Page.HOME
        Page.TEACH -> Page.VOICE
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
        AgentService.running?.choosing()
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

    /** Where the finger last went down, so that the next page can grow out of it. */
    private var touchX = 0f
    private var touchY = 0f
    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean {
        if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) { touchX = e.x; touchY = e.y }
        return super.dispatchTouchEvent(e)
    }

    /** The page each settings page was opened from. */
    private val came = HashMap<Page, Page>()

    /** Where on the screen each page came from, to go back into. */
    private val origins = HashMap<Page, Pair<Float, Float>>()

    private fun open(to: Page, animate: Boolean = true) {
        val from = page
        val closing = back() == to && from != to
        val old = shown()
        if (!closing && from != to && config.setupDone && from != Page.KEY && from != Page.TEACH) came[to] = from
        page = to
        if (to != from || to == Page.NOTCH) { strip = null; AgentService.running?.onFitting(to == Page.NOTCH) }
        problem = ""
        sky.climb(when (to) { Page.WELCOME -> 0f; Page.CHOOSE, Page.KEY -> 0.35f; Page.ACCESS -> 0.65f; Page.READY -> 1f; Page.HOME -> 0.5f; else -> 0.62f }, animate)
        if (!animate || old == null || from == to) render() else {
            if (!closing) origins[to] = touchX to touchY
            pass(old, closing, origins[if (closing) from else to] ?: (holder.width / 2f to holder.height / 2f))
        }
        if ((to == Page.AI || to == Page.HOME) && chatGpt.signedIn && models == null && !asked) {
            asked = true
            if (to == Page.AI) background("Loading models") { models = chatGpt.models() }
            else Thread { runCatching { chatGpt.models() }.onSuccess { list -> runOnUiThread {
                models = list
                val now = (list.firstOrNull { it.slug == config.chatModel } ?: list.firstOrNull())?.efforts
                if (now != null && now != config.efforts) { config.efforts = now; if (page == Page.HOME && !isDestroyed) render() }
            } }.onFailure { asked = false } }.start()
        } else if (to == Page.AI && chatGpt.signedIn && models == null) background("Loading models") { models = chatGpt.models() }
    }
    private var asked = false

    /** One page turns into the other: it grows out of what was touched, and goes back into it. */
    private fun pass(old: View, closing: Boolean, at: Pair<Float, Float>) {
        render(keep = old)
        val new = shown() ?: return
        old.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        fun pivot(v: View) { v.pivotX = at.first - holder.paddingLeft; v.pivotY = at.second - holder.paddingTop }
        val (small, large) = if (closing) old to new else new to old
        pivot(small); pivot(large)
        new.alpha = 0f
        if (closing) { new.scaleX = 1.07f; new.scaleY = 1.07f; old.bringToFront() } else { new.scaleX = 0.72f; new.scaleY = 0.72f }
        new.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(if (closing) 380 else 460).setInterpolator(FLUID).start()
        val away = if (closing) 0.7f else 1.07f
        old.animate().alpha(0f).scaleX(away).scaleY(away).setDuration(if (closing) 280 else 260).setInterpolator(FLUID).withEndAction { old.post { holder.removeView(old) } }.start()
        // What is on it arrives one after another.
        if (!closing) parts(new).take(9).forEachIndexed { i, v ->
            v.translationY = ui.dp(22 + 5 * i).toFloat(); v.alpha = 0f
            v.animate().translationY(0f).alpha(1f).setStartDelay(50L + 38 * i).setDuration(480).setInterpolator(FLUID).start()
        }
    }

    /** The pieces of a page, looking through boxes that hold only one or two. */
    private fun parts(page: View): List<View> {
        var g = page as? ViewGroup ?: return emptyList()
        while (g.childCount == 1 && g.getChildAt(0) is ViewGroup) g = g.getChildAt(0) as ViewGroup
        return List(g.childCount) { g.getChildAt(it) }
    }

    /** Quick to start and long to settle, without a hard stop. */
    private val FLUID = android.view.animation.PathInterpolator(0.22f, 1f, 0.3f, 1f)

    private fun shown(): View? = (holder.childCount - 1 downTo 0).map { holder.getChildAt(it) }.firstOrNull { it.tag == page }

    private fun render(keep: View? = null) {
        val at = (shown() as? ScrollView)?.scrollY ?: 0
        val view = when (page) {
            Page.WELCOME -> welcome()
            Page.CHOOSE -> choose()
            Page.ACCESS -> access()
            Page.READY -> ready()
            Page.HOME -> home()
            Page.AI -> ai()
            Page.ASK -> askBefore()
            Page.PERMISSIONS -> permissions()
            Page.MEMORY -> memory()
            Page.SKILLS -> skills()
            Page.REPORT -> tell()
            Page.PAST -> past()
            Page.VOICE -> voice()
            Page.WAYS -> ways()
            Page.NOTCH -> notch()
            Page.MOTION -> motions()
            Page.TEACH -> teach()
            Page.KEY -> key()
            Page.MORE -> more()
            Page.BATTERY -> battery()
            Page.LINKS -> connections()
        }
        for (i in holder.childCount - 1 downTo 0) holder.getChildAt(i).let { if (it !== keep) { it.animate().cancel(); holder.removeView(it) } }
        holder.addView(ScrollView(this).apply {
            tag = page; isFillViewport = true; clipChildren = false; isVerticalScrollBarEnabled = false
            addView(view)
            // Before it is drawn for the first time, so that it doesn't jump.
            if (at > 0) addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) { v.removeOnLayoutChangeListener(this); v.scrollTo(0, at) }
            })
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
            fact("Tell us how it goes", "Something wrong on your phone? Report it under More, and we’ll look at it first"), line(),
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

    /** Something that gives a little under the finger. */
    private fun View.springy(run: () -> Unit) = apply {
        accessibilityDelegate = ui.asButton
        stateListAnimator = android.animation.StateListAnimator().apply {
            fun to(s: Float, ms: Long) = android.animation.ObjectAnimator.ofPropertyValuesHolder(this@springy,
                android.animation.PropertyValuesHolder.ofFloat("scaleX", s), android.animation.PropertyValuesHolder.ofFloat("scaleY", s)).apply { duration = ms; interpolator = if (s < 1) ui.ease else android.view.animation.OvershootInterpolator(2.5f) }
            addState(intArrayOf(android.R.attr.state_pressed), to(0.955f, 140)); addState(intArrayOf(), to(1f, 340))
        }
        setOnClickListener { run() }
    }

    private fun glass(radius: Int = 24) = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(android.graphics.Color.argb(236, 30, 54, 104), android.graphics.Color.argb(242, 16, 32, 72)))
        .apply { cornerRadius = ui.dp(radius).toFloat(); setStroke(ui.dp(1), Tone.LINE) }

    /** A tile says one thing with a picture and a few words. What is behind it opens from there. */
    private fun tile(picture: View, title: String, now: String, run: () -> Unit) = ui.column(
        picture.apply { layoutParams = ui.lp(FILL_WIDTH, ui.dp(38)) },
        ui.text(title, 16, strong = true, lines = 1).apply { layoutParams = ui.lp(WRAP, WRAP, top = 12) },
        ui.text(now, 13, Tone.TEXT2, lines = 1).apply { layoutParams = ui.lp(WRAP, WRAP, top = 1) },
    ).apply { background = ui.pressable(glass(), 24); setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(14)); layoutParams = ui.lp(0, WRAP, 1f, 5, 0, 5, 0); contentDescription = "$title, $now" }.springy(run)

    /** A few words beside the small phone. They are the way to what they name. */
    private fun label(title: String, now: String, run: () -> Unit) = ui.column(ui.text(title, 12, Tone.TEXT3), ui.text(now, 17, strong = true, lines = 1))
        .apply { setPadding(ui.dp(4), ui.dp(9), ui.dp(4), ui.dp(9)); layoutParams = ui.lp(FILL_WIDTH, WRAP) }.springy(run)

    private fun home() = ui.column().apply {
        setPadding(ui.dp(15), ui.dp(16), ui.dp(15), ui.dp(24)); clipChildren = false; clipToPadding = false
        addView(ui.row(
            ui.logo(38),
            ui.text(config.name, 25, strong = true, lines = 1).apply { layoutParams = ui.lp(0, WRAP, 1f, left = 12); letterSpacing = -0.026f },
            ui.round(R.drawable.ic_gear, "More", size = 42) { open(Page.MORE) },
        ).apply { setPadding(ui.dp(5), 0, ui.dp(5), 0) })
        // Only when something is in the way.
        val wrong: Pair<String, Page>? = when {
            !hasAi -> "Choose an AI to start" to Page.AI
            shutOut -> "Android’s Advanced Protection is blocking OpenPhone" to Page.PERMISSIONS
            !screenOn -> "Let OpenPhone see and tap to start" to Page.PERMISSIONS
            stopped -> "Your phone stopped OpenPhone. Tap to fix it" to Page.PERMISSIONS
            !micOn -> "The microphone is off. You can still type" to Page.PERMISSIONS
            !unlimited -> "Battery limits can stop it in the middle of a task" to Page.PERMISSIONS
            else -> null
        }
        wrong?.let { (what, where) ->
            addView(ui.row(dot(StatusDot.State.NEEDED), ui.text(what, 14, Tone.WARN).apply { layoutParams = ui.lp(0, WRAP, 1f) }, chevron()).apply {
                background = ui.pressable(glass(18), 18); setPadding(ui.dp(14), ui.dp(12), ui.dp(12), ui.dp(12)); layoutParams = ui.lp(FILL_WIDTH, WRAP, 0f, 5, 14, 5, 0)
            }.springy { open(where) })
        }
        // The phone in small, which is most of the settings.
        val where = ui.column()
        fun words() {
            where.removeAllViews()
            where.addView(label("Opens at the", if (config.low) "Bottom" else "Top") { config.low = !config.low; changed(); render() })
            where.addView(label("Moves like", (if (config.low) config.motionBottom else config.motionTop).title) { open(Page.MOTION) })
            where.addView(label("At the camera", if (config.notch) config.notchStyle.title else "Nothing") { open(Page.NOTCH) })
            where.addView(label("Opens with", listOfNotNull("bubble".takeIf { !config.hideBubble }, "notch".takeIf { config.notch }, "voice".takeIf { config.wake }, "assistant".takeIf { isAssistant }, "notification".takeIf { config.notification })
                .let { l -> if (l.isEmpty()) "Home screen" else l.first().replaceFirstChar(Char::uppercase) + if (l.size > 1) " + ${l.size - 1}" else "" }) { open(Page.WAYS) })
        }
        words()
        addView(ui.row(
            PhoneView(this@MainActivity, config, onMoved = { changed(); words() }, onNotch = { open(Page.NOTCH) }, onPill = { open(Page.MOTION) }).apply { layoutParams = ui.lp(0, ui.dp(286), 1.25f) },
            where.apply { layoutParams = ui.lp(0, WRAP, 1f, left = 6) },
        ).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 12); clipChildren = false })
        // How long it thinks.
        val levels = if (chatGpt.signedIn) config.efforts else Thinking.COMMON
        val now = ui.text("", 13, Tone.TEXT2, lines = 1)
        fun tell() { now.text = "${Thinking.name(config.effort).substringBefore(" (")}. " + when (config.effort) { "none", "minimal" -> "Answers at once"; "low" -> "Quick, enough for most things"; "medium" -> "For tasks with many steps"; "high" -> "Careful and slower"; else -> "Slowest, and uses the most" } }
        tell()
        addView(ui.column(
            ui.row(
                ui.column(ui.text("How hard it thinks", 16, strong = true), now).apply { layoutParams = ui.lp(0, WRAP, 1f) },
                *(if (chatGpt.signedIn) arrayOf(option("Fast", config.fast) { config.fast = !config.fast; if (config.fast) tryFast(); render() }) else emptyArray()),
            ),
            ClimbView(this@MainActivity, levels, config.effort) { config.effort = it; tell() }.apply { layoutParams = ui.lp(FILL_WIDTH, ui.dp(92), top = 6) },
            ui.row(ui.text(when { chatGpt.signedIn -> "ChatGPT, ${modelName()}"; hasKey -> config.model; else -> "Choose your AI" }, 13, Tone.TEXT2, lines = 1).apply { layoutParams = ui.lp(0, WRAP, 1f) }, chevron())
                .apply { setPadding(0, ui.dp(12), 0, ui.dp(2)) }.springy { open(Page.AI) },
        ).apply { background = glass(); setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(12)); layoutParams = ui.lp(FILL_WIDTH, WRAP, 0f, 5, 12, 5, 0) })
        val done = config.past
        val known = config.memories.size
        addView(ui.row(
            tile(Glyph(context, Glyph.Kind.VOICE, on = config.wake), "Voice", if (config.wake) "“Hey ${config.name}”" else "Tap to talk") { open(Page.VOICE) },
            tile(Glyph(context, Glyph.Kind.GUARD, if (config.askEveryTime) 1 else 0), "Safety", if (config.askEveryTime) "Asks every time" else "Asks when it matters") { open(Page.ASK) },
        ).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 10); clipChildren = false })
        addView(ui.row(
            tile(Glyph(context, Glyph.Kind.MEMORY, known, config.remembers), "Memory", if (!config.remembers) "Off" else if (known == 0) "Nothing yet" else if (known == 1) "1 thing" else "$known things") { open(Page.MEMORY) },
            tile(Glyph(context, Glyph.Kind.TRAIL, done.size), "History", done.lastOrNull()?.task ?: "Nothing yet") { open(Page.PAST) },
        ).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 10); clipChildren = false })
        val able = config.skills
        val on = Linked.of(this@MainActivity).connected
        addView(ui.row(
            tile(Glyph(context, Glyph.Kind.SKILL, able.size, config.learns), "Skills", able.lastOrNull()?.name ?: if (config.learns) "Learns as it goes" else "Off") { open(Page.SKILLS) },
            tile(Glyph(context, Glyph.Kind.LINK, on.size), "Connections", if (on.isEmpty()) "Google, GitHub, more" else on.joinToString { it.name }) { open(Page.LINKS) },
        )
            .apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 10); clipChildren = false })
        addView(ui.row(ui.column(ui.text("How does it run on your phone?", 15, strong = true), ui.text("Tell us what works and what doesn’t. We fix problems first", 13, Tone.TEXT2)).apply { layoutParams = ui.lp(0, WRAP, 1f) }, chevron()).apply {
            setPadding(ui.dp(16), ui.dp(16), ui.dp(12), ui.dp(8)); layoutParams = ui.lp(FILL_WIDTH, WRAP, 0f, 5, 8, 5, 0)
        }.springy { open(Page.REPORT) })
    }

    /** One of several choices, or something that is on or off. Lit when chosen. */
    private fun option(s: String, on: Boolean, run: () -> Unit) = ui.text(s, 14, if (on) Tone.INK else Tone.TEXT, true, 1).apply {
        gravity = Gravity.CENTER; minHeight = ui.dp(40); setPadding(ui.dp(16), 0, ui.dp(16), 0); layoutParams = ui.lp(WRAP, WRAP)
        background = ui.pressable(if (on) ui.flat(android.graphics.Color.WHITE, 20) else ui.flat(Tone.FILL, 20), 20, on); isSelected = on
    }.springy(run)

    private fun options(vararg views: View) = Flow(this, ui.dp(8)).apply { views.forEach { addView(it) } }

    /** A page without boxes: the title, and what there is to say. */
    private fun plain(title: String, vararg views: View) = ui.column().apply {
        setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(28)); clipChildren = false; clipToPadding = false
        addView(ui.row(ui.round(R.drawable.ic_back, "Back", size = 42) { open(back() ?: Page.HOME) }.apply { (layoutParams as LinearLayout.LayoutParams).leftMargin = 0 },
            ui.text(title, 25, strong = true).apply { layoutParams = ui.lp(0, WRAP, 1f, left = 14); letterSpacing = -0.026f }).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, bottom = 18) })
        if (busy.isNotEmpty()) addView(note(busy, StatusDot.State.BUSY))
        if (problem.isNotEmpty()) addView(note(problem, StatusDot.State.NEEDED))
        views.forEach { addView(it) }
    }

    private fun motions() = plain("How it moves").apply {
        fun group(low: Boolean) {
            addView(ui.text(if (low) "From the bottom" else "From the notch", 16, strong = true).apply { layoutParams = ui.lp(WRAP, WRAP, top = if (low) 24 else 0, bottom = 10) })
            val now = if (low) config.motionBottom else config.motionTop
            Motion.at(low).chunked(3).forEach { some ->
                addView(ui.row(*Array(3) { i ->
                    val m = some.getOrNull(i) ?: return@Array View(this@MainActivity).apply { layoutParams = ui.lp(0, 1, 1f, 4, 0, 4, 0) }
                    ui.column(MotionTile(this@MainActivity, m, low, m == now).apply { layoutParams = ui.lp(FILL_WIDTH, ui.dp(132)) },
                        ui.text(m.title, 13, if (m == now) Tone.TEXT else Tone.TEXT2, m == now, 1).apply { gravity = Gravity.CENTER; layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 6) },
                    ).apply { layoutParams = ui.lp(0, WRAP, 1f, 4, 0, 4, 0); isSelected = m == now; contentDescription = "${m.title}. ${m.about}" }.springy {
                        if (low) config.motionBottom = m else config.motionTop = m
                        render()
                        AgentService.running?.onPreview(low) ?: toast("Turn on See and tap to try it")
                    }
                }).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, bottom = 12); clipChildren = false })
            }
        }
        if (config.notch) group(false)
        group(true)
        addView(hint(if (config.notch) "Tap one to see it for real." else "Tap one to see it for real. For the top, turn on the notch first."))
    }

    /** Which of the two models the page shows: the one for commands, or the one for what happens on the side. */
    private var side = false

    private fun pick(m: ChatGpt.ModelInfo) {
        if (side) { config.studyChatModel = m.slug; render(); return }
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
                box.addView(section("Model for"))
                box.addView(options(option("Your commands", !side) { side = false; render() }, option("Learning and memory", side) { side = true; render() }).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, bottom = 6) })
                box.addView(hint(if (side) "Works in the background, so it can be slower and think longer." else "Answers while you wait, so a quick one feels best."))
                if (side) box.addView(choice("Same as your commands", "", config.studyChatModel.isEmpty()) { config.studyChatModel = ""; render() })
                val current = if (side) config.studyChatModel else config.chatModel.ifEmpty { list.firstOrNull()?.slug.orEmpty() }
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
                runCatching { PlanModel(chatGpt, m.slug, effort).ask(prompt) }.fold({ System.currentTimeMillis() - start }, { Long.MAX_VALUE })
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
                model.ask("Task: Go back\nApp: test\nPast actions:\nElements:")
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

    private fun askBefore() = plain("Safety",
        Sentence(this, ui) { listOf(
            "Ask me ", Word(if (config.askEveryTime) "before every step" else "only when it matters") { config.askEveryTime = !config.askEveryTime },
            ".\n\n", Word(if (config.showCursor) "Show me" else "Don’t show me") { config.showCursor = !config.showCursor }, " where it taps.\n\n",
            Word(if (config.pops) "Pop" else "Stay quiet") { config.pops = !config.pops; if (config.pops) Pop.play() }, " when it needs my answer.\n\n",
            "If the text on screen isn’t enough, it ", Word(if (config.sendScreenshots) "may look at a picture" else "may not look at a picture") { config.sendScreenshots = !config.sendScreenshots }, " of it.",
        ) },
        ui.column(
            fact("It always asks first", "Before paying, ordering, deleting, installing and giving access, and for everything in banking apps"), line(),
            fact("4 seconds to stop it", "What you told it to send goes out after a countdown"), line(),
            fact("Never your passwords", "It doesn’t open password apps or fill in passwords"),
        ).apply { background = glass(); setPadding(ui.dp(18), ui.dp(8), ui.dp(18), ui.dp(8)); layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 30) },
    )

    /** A word that flips when tapped. */
    private fun Word(text: String, flip: () -> Unit) = Word(text, null, flip)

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

    /** One way to open it: a small phone with that place lit when it is on. */
    private fun door(kind: DoorView.Door, title: String, second: String, on: Boolean, run: (DoorView) -> Unit): View {
        val picture = DoorView(this, kind, on).apply { layoutParams = ui.lp(ui.dp(38), ui.dp(62)) }
        return ui.row(picture, ui.column(ui.text(title, 15, strong = true), ui.text(second, 13, Tone.TEXT2, lines = 3)).apply { layoutParams = ui.lp(0, WRAP, 1f, left = 10) }).apply {
            background = ui.pressable(glass(), 24); setPadding(ui.dp(14), ui.dp(12), ui.dp(10), ui.dp(12)); minimumHeight = ui.dp(94)
            layoutParams = ui.lp(0, FILL_WIDTH, 1f, 5, 0, 5, 0); stateDescription = if (on) "On" else "Off"
        }.springy { run(picture) }
    }

    private fun ways() = plain("Ways to open").apply {
        fun pair(a: View, b: View) = addView(ui.row(a, b).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, 0f, -5, 0, -5, 10); clipChildren = false })
        fun soon() { holder.postDelayed({ if (!isDestroyed && page == Page.WAYS) render() }, 340) }
        pair(
            door(DoorView.Door.BUBBLE, "Bubble", if (config.hideBubble) "Off" else "At the edge", !config.hideBubble) { config.hideBubble = !config.hideBubble; it.light(!config.hideBubble); changed(); soon() },
            door(DoorView.Door.NOTCH, "Notch", if (config.notch) config.notchStyle.title else "Off", config.notch) { open(Page.NOTCH) },
        )
        pair(
            door(DoorView.Door.NOTE, "Notification", if (config.notification) "On" else "Off", config.notification) { config.notification = !config.notification; it.light(config.notification); if (config.notification) askNotes(); changed(); soon() },
            door(DoorView.Door.ASSISTANT, "Assistant gesture", if (isAssistant) "On" else "Off", isAssistant) { chooseAssistant() },
        )
        pair(
            door(DoorView.Door.PANEL, "Top panel", if (Build.VERSION.SDK_INT >= 33) "Tap to add" else "Swipe down, edit, drag it up", false) { addTile() },
            door(DoorView.Door.BAR, "Home screen", if (adding) "Adding…" else if (bars() > 0) "Your bar is there" else if (barHelp) "Add it yourself, see below" else "Tap to add a bar", bars() > 0) { addBar() },
        )
        if (barHelp && bars() == 0) {
            addView(ui.text("Your home screen didn’t add the bar", 17, strong = true).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 8) })
            addView(hint("1. Hold an empty spot on your home screen\n2. Tap Widgets\n3. " + (if (XIAOMI) "Scroll down to OpenPhone. On some phones it is under Android widgets, at the bottom\n4. Tap it, and the bar is added" else "Find OpenPhone\n4. Drag the bar to where you want it")))
            addView(item("Go to my home screen", "", end = chevron()) { startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) })
            addView(item(if (iconThere()) "Your Talk icon is there" else "Add a Talk icon instead", "One tap on it and it listens", end = chevron()) { addIcon() })
            if (iconHelp) addView(item("The icon didn’t come either", "Your phone may block it. Switch on Home screen shortcuts under Other permissions, then try again", true, end = chevron()) {
                openFirst(Intent("miui.intent.action.APP_PERM_EDITOR").setPackage("com.miui.securitycenter").putExtra("extra_pkgname", packageName))
            })
        }
        if (!config.hideBubble || config.notch && config.notchStyle != NotchStyle.HIDDEN) addView(glowing().apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, left = 2, top = 8, bottom = 16) })
        addView(tile(Glyph(context, Glyph.Kind.VOICE, on = config.wake), "Your voice", if (config.wake) "“Hey ${config.name}”" else "Off") { open(Page.VOICE) }.apply { layoutParams = ui.lp(FILL_WIDTH, WRAP) })
        addView(hint("You can also hold the app icon and choose Talk or Type."))
    }

    /** A field for a word in a sentence. */
    private fun blank(now: String, usual: String, name: String, number: Boolean, max: Int, done: (String) -> Unit) = EditText(this).apply {
        setText(now); hint = usual; textSize = 20f; typeface = ui.bold; setTextColor(Tone.TEXT); setHintTextColor(Tone.TEXT3)
        background = ui.dotted(Tone.ICE); setPadding(0, ui.dp(2), 0, ui.dp(6)); minWidth = ui.dp(if (number) 44 else 120); minHeight = 0; minimumHeight = 0
        isSingleLine = true; filters = arrayOf(InputFilter.LengthFilter(max)); imeOptions = EditorInfo.IME_ACTION_DONE; contentDescription = name
        inputType = if (number) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        var sent = false
        fun send() { if (!sent) { sent = true; done(text.toString()) } }
        setOnEditorActionListener { v, _, _ -> getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0); v.clearFocus(); send(); true }
        setOnFocusChangeListener { _, on -> if (on) sent = false else send() }
        layoutParams = ui.lp(WRAP, WRAP)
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
        OpenBar.refresh(this)
        Thread {
            val sounds = WakeModel.sounds(applicationContext, name)
            runOnUiThread {
                if (config.name != name) return@runOnUiThread
                config.phrases = sounds; config.taught = false
                changed()
                // Spelling says little about how someone says a name, so ask to hear it.
                if (config.wake && micOn && page == Page.VOICE && WakeModel.ready(this)) open(Page.TEACH)
            }
        }.start()
    }

    /** Turns something on that writes speech down on the phone, after downloading what that takes. */
    private fun startWriting(on: () -> Unit) {
        if (SpeechModel.ready(this)) { on(); render() }
        else background("Downloading what it needs to write down speech, ${SpeechModel.MB} MB") { SpeechModel.download(this); on() }
    }

    private fun startBreath(on: Boolean) { config.oneBreath = false; if (on) startWriting { config.oneBreath = true } }

    /** Google, or the phone: with our own model where there is one for the language, and otherwise with whatever the phone has. */
    private fun startOnPhone(on: Boolean) { config.speechOnPhone = on && !SpeechModel.can(this); if (on && !config.speechOnPhone) startWriting { config.speechOnPhone = true } }

    /** Another language can need another model. */
    private fun speak(tag: String) {
        config.speechLanguage = tag
        if ((config.oneBreath || config.speechOnPhone) && SpeechModel.can(this) && !SpeechModel.ready(this)) startWriting {}
    }

    private fun startVoice(v: Config.Voice) {
        if (v == Config.Voice.PHONE || Mouth.ready(this)) { config.voiceOut = v; return }
        background("Downloading its voice, ${Mouth.MB} MB") { Mouth.download(this); config.voiceOut = v }
    }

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

    private fun notch() = plain("At the camera").apply {
        val place = Notch.place(this@MainActivity)
        fun style(title: String, on: Boolean, picture: View, run: () -> Unit) = ui.column(
            picture.apply { layoutParams = ui.lp(FILL_WIDTH, ui.dp(66)) },
            ui.text(title, 13, if (on) Tone.TEXT else Tone.TEXT2, on, 1).apply { gravity = Gravity.CENTER; layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 6) },
        ).apply { layoutParams = ui.lp(0, WRAP, 1f, 4, 0, 4, 0); isSelected = on }.springy(run)
        NotchStyle.entries.chunked(3).forEach { some ->
            addView(ui.row(*some.map { s ->
                val on = config.notch && s == config.notchStyle
                style(s.title, on, NotchTile(this@MainActivity, s, on, config.glow)) { if (on) config.notch = false else { config.notch = true; config.notchStyle = s }; changed(); render() }
                    .apply { contentDescription = s.title; stateDescription = if (on) "On. Tap to turn it off" else "Off" }
            }.toTypedArray()).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, 0f, -4, 0, -4, 12); clipChildren = false })
        }
        if (!config.notch) { addView(hint("Choose one to have OpenPhone live around your camera.")); return@apply }
        val fit = NotchFitView(this@MainActivity, config, place) { AgentService.running?.onFit() }
        fit.real = strip
        if (strip == null) look(place, fit)
        addView(fit.apply { layoutParams = ui.lp(FILL_WIDTH, ui.dp(200), top = 6) })
        addView(hint((if (config.notchStyle == NotchStyle.HIDDEN) "Nothing shows there, but a tap inside the dotted line opens it, and holding it lets you talk. Drag it to where you want that." else "Drag it to fit your camera. The real one follows along.") + " Tap the style again to turn it off." + if (place.hole.width() == 0) " Your phone doesn’t say where its camera is, so go by the top of the screen." else ""))
        addView(options(
            option("See it work", true) { AgentService.running?.onDemo() ?: toast("Turn on See and tap first, under Access") },
            option("Reset the fit", false) { config.fitting = Notch.Fitting(); fit.refit(); AgentService.running?.onFit() },
        ).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 8, bottom = 24) })
        if (config.notchStyle != NotchStyle.HIDDEN || !config.hideBubble) addView(glowing().apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, bottom = 14) })
        addView(Sentence(this@MainActivity, ui) { listOf("When it opens, it ", Word(if (config.clearBar) "stays below" else "covers") { config.clearBar = !config.clearBar; changed() }, " the clock and icons.") })
    }

    /** How much the bubble and what is at the camera shine. */
    private fun glowing(): Sentence {
        val levels = { options(*Glow.entries.map { g -> option(g.title.replaceFirstChar(Char::uppercase), g == config.glow) { config.glow = g; changed(); render() } }.toTypedArray()) }
        return Sentence(this, ui) { listOf("Its glow is ", Word(config.glow.title, levels), ".") }
    }

    /** The top of the screen as it is right now, for the page that fits the shape. Taken anew each time that page opens. */
    private var strip: android.graphics.Bitmap? = null
    private var looking = false
    private fun look(place: Notch.Place, fit: NotchFitView) {
        if (looking || place.bar <= 0) return
        looking = true
        // Once the page has stopped moving.
        holder.postDelayed({
            val service = AgentService.running
            if (service == null || page != Page.NOTCH || !hasWindowFocus()) { looking = false; return@postDelayed }
            Thread {
                val picture = runCatching { service.topOfScreen(place.bar) }.getOrNull()
                runOnUiThread {
                    looking = false
                    // Another app or another page may have come up in the meantime.
                    if (picture == null || page != Page.NOTCH || !hasWindowFocus() || isDestroyed) return@runOnUiThread
                    strip = picture
                    if (fit.isAttachedToWindow) fit.real = picture else render()
                }
            }.start()
        }, 700)
    }

    private fun addTile() {
        if (Build.VERSION.SDK_INT < 33) return
        getSystemService(android.app.StatusBarManager::class.java).requestAddTileService(
            android.content.ComponentName(this, OpenTile::class.java), "OpenPhone", android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_mark), mainExecutor,
        ) { if (it == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) toast("It is already there") }
    }

    private val bar by lazy { android.content.ComponentName(this, OpenBar::class.java) }
    /** How many of our bars are on the home screen. */
    private fun bars() = runCatching { getSystemService(android.appwidget.AppWidgetManager::class.java).getAppWidgetIds(bar).size }.getOrDefault(0)
    private var adding = false
    private val ICON = "home_talk"
    private var barHelp = false

    private val shortcuts get() = getSystemService(android.content.pm.ShortcutManager::class.java)
    private fun iconThere() = runCatching { shortcuts.pinnedShortcuts.any { it.id == ICON } }.getOrDefault(false)
    private var iconHelp = false

    /** Xiaomi's home screen takes icons from an app, though no bars. */
    private fun addIcon() {
        if (iconThere()) return toast("It is on your home screen already")
        val icon = android.content.pm.ShortcutInfo.Builder(this, ICON).setShortLabel("Talk").setLongLabel("Talk to ${config.name}")
            .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.mipmap.ic_launcher)).setIntent(Ways.intent(this, Ways.TALK)).build()
        val asked = runCatching { shortcuts.requestPinShortcut(icon, null) }.getOrDefault(false)
        fun look(quiet: Int) {
            if (isDestroyed) return
            if (!iconThere() && quiet < 5 && asked) { holder.postDelayed({ look(if (hasWindowFocus()) quiet + 1 else 0) }, 500); return }
            iconHelp = !iconThere()
            Log.i("OpenPhone", "Icon added: ${!iconHelp}")
            if (!iconHelp) toast("The icon is on your home screen")
            if (page == Page.WAYS) render()
        }
        look(0)
    }

    /** Some home screens, such as Xiaomi's, close the request without asking or adding anything, so this looks whether the bar really came. */
    private fun addBar() {
        if (adding) return
        val manager = getSystemService(android.appwidget.AppWidgetManager::class.java)
        val before = bars()
        fun over(came: Boolean) {
            adding = false; barHelp = !came
            Log.i("OpenPhone", "Bar added: $came")
            if (came) toast("The bar is on your home screen")
            if (page == Page.WAYS && !isDestroyed) render()
        }
        if (!manager.isRequestPinAppWidgetSupported || runCatching { manager.requestPinAppWidget(bar, null, null) }.getOrDefault(false) != true) return over(false)
        adding = true; render()
        // While the home screen's own question is open, ours isn't in front, and that time doesn't count.
        fun look(quiet: Int) {
            if (isDestroyed) return
            when {
                bars() > before -> over(true)
                quiet >= 5 -> over(false)
                else -> holder.postDelayed({ look(if (hasWindowFocus()) quiet + 1 else 0) }, 500)
            }
        }
        holder.postDelayed({ look(0) }, 500)
    }

    private fun memory() = plain("Memory").apply {
        lateinit var line: Sentence
        line = Sentence(this@MainActivity, ui) { listOf("It ", Word(if (config.remembers) "remembers" else "doesn’t remember") { config.remembers = !config.remembers; render() }, " what I tell it about me") +
            (if (config.remembers) listOf(", and ", Word(if (config.picksUp) "picks up" else "doesn’t pick up") { config.picksUp = !config.picksUp; render() }, " more from what I ask it to do.") else listOf(".")) }
        addView(line)
        val list = config.memories
        if (list.isNotEmpty()) addView(Flow(context, ui.dp(8)).apply {
            layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 22)
            list.reversed().forEach { fact ->
                var sure = false
                addView(ui.text(fact, 15).apply {
                    background = ui.pressable(glass(20), 20); setPadding(ui.dp(15), ui.dp(10), ui.dp(15), ui.dp(10)); contentDescription = "$fact. Double tap to forget"
                }.also { v -> v.springy {
                    if (sure) v.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).setDuration(220).withEndAction { config.memories = config.memories - fact; config.memoriesBefore = null; render() }.start()
                    else { sure = true; v.text = "Tap again to forget this"; v.setTextColor(Tone.WARN); v.postDelayed({ sure = false; v.text = fact; v.setTextColor(Tone.TEXT) }, 2600) }
                } })
            }
        })
        val warn = hint("Passwords, codes and card numbers can’t be saved here.").apply { setTextColor(Tone.WARN); visibility = View.GONE }
        val field = blank("", "My brother’s name is…", "Something it should remember", false, 200) {}
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        field.setOnFocusChangeListener(null)
        fun save(): Boolean {
            val fact = field.text.toString().trim()
            when { fact.isEmpty() -> Unit; !Memory.allowed(fact) -> warn.visibility = View.VISIBLE; else -> { config.memories = Memory.add(config.memories, fact); config.memoriesBefore = null; render() } }
            return true
        }
        field.setOnEditorActionListener { _, _, _ -> save() }
        addView(ui.row(field.apply { layoutParams = ui.lp(0, WRAP, 1f); textSize = 17f }, ui.round(R.drawable.ic_plus, "Remember this", Style.Kind.MIC, 42) { save() }).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 28) })
        addView(warn)
        addView(hint("Kept encrypted on this phone and sent to your AI with each task.").apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 14) })
        if (config.remembers && config.picksUp) addView(hint("Once a day, while your phone charges, your AI goes through what you asked for and what you taught it. It adds what will still matter later and joins facts that say the same. What was on your screen isn’t part of that."))
        val service = AgentService.running
        if (config.remembers && config.picksUp && service != null && service.toPickUp > 0 && (hasAi)) addView(ui.button("Do it now", false, 44) {
            background("Looking through what you asked") { val n = service.pickUp(); runOnUiThread { toast(if (n == 0) "Nothing new to remember" else if (n == 1) "Remembered 1 thing" else "Remembered $n things") } }
        }.apply { layoutParams = ui.lp(WRAP, WRAP, top = 6, bottom = 6) })
        config.memoriesBefore?.takeIf { it != list }?.let { before ->
            val new = list - before.toSet(); val gone = before - list.toSet()
            addView(careful("Undo what it picked up", (new.map { "Added: $it" } + gone.map { "Replaced: $it" }).take(6).joinToString("\n"), "Tap again to undo it") { config.memories = before; config.memoriesBefore = null; render() })
        }
        if (list.size > 1) addView(careful("Forget everything", "", "Tap again to forget everything") { config.memories = emptyList(); config.memoriesBefore = null; render() })
    }

    private fun skills() = plain("Skills").apply {
        lateinit var line: Sentence
        val times = { options(*Config.Studies.entries.map { t -> option(t.title.replaceFirstChar(Char::uppercase), t == config.studies) { config.studies = t; line.refresh(); AgentService.running?.studyIfDue() } }.toTypedArray()) }
        line = Sentence(this@MainActivity, ui) {
            listOf("It ", Word(if (config.learns) "learns" else "doesn’t learn") { config.learns = !config.learns; if (!config.learns) config.lessons = emptyList() }, " from what worked and what didn’t") +
                (if (config.learns) listOf(", ", Word(config.studies.title, times), ".") else listOf("."))
        }
        addView(line)
        addView(hint("Each task is noted down as it happens. Later your AI looks whether there is a skill or a script in it. Right after each task uses the most battery."))
        val waiting = config.lessons.size
        if (config.learns && waiting > 0) addView(ui.button("Learn now from ${if (waiting == 1) "1 task" else "$waiting tasks"}", true, 48) {
            val service = AgentService.running
            if (service == null) toast("Turn on See and tap first") else background("Learning from what it did") {
                service.learnNow()
                Thread.sleep(300)
                while (service.studying) Thread.sleep(300)
                if (service.waitingLessons > 0) error("No connection to your AI. It tries again later")
            }
        }.apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 8, bottom = 8) })
        val back = AgentService.running?.toReview ?: 0
        if (config.learns && back > 0) {
            addView(ui.button("Go through ${if (back == 1) "my last command" else "my last $back commands"}", waiting == 0, 48) { AgentService.running?.onReview() }.apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 8) })
            addView(hint("After teaching it something. It looks at each command, what it did, the pictures and how you corrected it, and rewrites the skill. You can also say “go through what we did and learn from it”."))
        }
        val (away, list) = config.skills.reversed().partition { it.away }
        fun mono(code: String) = ui.text(code, 12, Tone.TEXT3).apply { typeface = android.graphics.Typeface.MONOSPACE }
        fun card(s: Skill) {
            var open = false
            val steps = ui.column(*s.steps.mapIndexed { i, l -> ui.text("${i + 1}. $l", 14, Tone.TEXT2) }.toTypedArray(), *s.tips.map { ui.text(it, 14, Tone.ICE) }.toTypedArray(),
                *s.scripts.flatMap { r -> listOf(ui.text("Script: ${r.name}" + (if (r.failed > 0) ", failed last time" else if (r.runs == 0) ", not tried yet" else ", worked ${if (r.runs == 1) "once" else "${r.runs} times"}"), 14, strong = true), mono(r.code)) }.toTypedArray(),
                *(if (!s.away) emptyArray() else arrayOf(item("Bring it back", "") { config.skills = config.skills.map { if (it.name == s.name) it.copy(away = false, at = System.currentTimeMillis()) else it }; render() })),
                careful("Forget this", "", "Tap again to forget it") { config.skills = config.skills.filterNot { it.name == s.name }; render() }).apply { visibility = View.GONE; setPadding(0, ui.dp(10), 0, 0) }
            for (i in 0 until steps.childCount - 1) steps.getChildAt(i).setPadding(0, ui.dp(3), 0, ui.dp(3))
            val how = (if (s.shown) "You showed it" else "Worked it out") + (if (s.failed > 0) ", didn’t work last time" else if (s.used > 0) ", used ${if (s.used == 1) "once" else "${s.used} times"}" else "") + (if (s.scripts.isEmpty()) "" else ", has a script")
            addView(ui.column(ui.text(s.name, 17, strong = true), ui.text(how, 13, if (s.failed > 0) Tone.WARN else Tone.TEXT2).apply { layoutParams = ui.lp(WRAP, WRAP, top = 2) }, steps).apply {
                background = ui.pressable(glass(), 24); setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14)); layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 12)
                layoutTransition = android.animation.LayoutTransition().apply { enableTransitionType(android.animation.LayoutTransition.CHANGING) }
            }.springy { open = !open; steps.visibility = if (open) View.VISIBLE else View.GONE })
        }
        list.forEach(::card)
        val merged = config.merged?.takeIf { m -> m.made.all { it.name in list.map(Skill::name) } }
        if (merged != null) addView(careful("Undo the last rewrite", merged.old.joinToString(", ") { it.name }, "Tap again to undo it") { config.skills = Curator.undo(config.skills, merged); config.merged = null; render() })
        if (away.isNotEmpty()) {
            addView(ui.text("Put away", 20, strong = true).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 28) })
            addView(hint("Merged into another skill, or not used for a month. It still looks here when nothing else fits."))
            away.forEach(::card)
        }
        val notes = config.notebook.sortedWith(compareBy<Note> { it.about.lowercase() }.thenByDescending { it.at })
        if (notes.isNotEmpty()) addView(ui.text("Its notebook", 20, strong = true).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 28) })
        notes.groupBy { it.about }.forEach { (about, some) ->
            addView(section(about.replaceFirstChar(Char::uppercase)))
            some.forEach { n ->
                val more = ui.column(ui.text(n.text, 14, Tone.TEXT2), *(if (n.code.isEmpty()) emptyArray() else arrayOf(ui.text(n.code, 12, Tone.TEXT3).apply { typeface = android.graphics.Typeface.MONOSPACE; setPadding(0, ui.dp(8), 0, 0) })),
                    careful("Forget this", "", "Tap again to forget it") { config.notebook = config.notebook.filterNot { it.about == n.about && it.title == n.title }; render() }).apply { visibility = View.GONE; setPadding(0, ui.dp(8), 0, 0) }
                addView(ui.column(ui.text(n.title + if (n.code.isEmpty()) "" else ", script", 15, strong = true), more).apply {
                    background = ui.pressable(glass(18), 18); setPadding(ui.dp(15), ui.dp(11), ui.dp(15), ui.dp(11)); layoutParams = ui.lp(FILL_WIDTH, WRAP, bottom = 8)
                }.springy { more.visibility = if (more.visibility == View.GONE) View.VISIBLE else View.GONE })
            }
        }
        addView(ui.button("Show it something", true, 48) {
            val service = AgentService.running
            if (service == null) toast("Turn on See and tap first") else { startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); holder.postDelayed({ service.onShow("") }, 500) }
        }.apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 24) })
        addView(hint("Do it once yourself, then press Done. Or say “watch me”, or “when I say good night, do this”. What you tap and type, and pictures of apps without text, go to your AI. Passwords never do.").apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 12) })
        addView(hint("To learn, it sends your AI the steps of a task and up to four pictures of the pages a task went through, never of banking or password apps. Turn pictures off under Safety to stop that. Skills are kept encrypted on this phone. Sending, paying and other things that matter are still asked about."))
    }

    /** Everything a report needs to be of use, without anything the user said or had on screen. */
    private fun form(template: String, vararg more: Pair<String, String>) = Uri.parse("https://github.com/StillM8/OpenPhone/issues/new").buildUpon()
        .appendQueryParameter("template", template).appendQueryParameter("phone", "${Build.MANUFACTURER} ${Build.MODEL}")
        .appendQueryParameter("android", "${Build.VERSION.RELEASE} (${Build.DISPLAY})").appendQueryParameter("version", packageManager.getPackageInfo(packageName, 0).versionName)
        .apply { more.forEach { (k, v) -> appendQueryParameter(k, v) } }.build().toString()

    private fun tell() = plain("Tell us").apply {
        addView(ui.text("OpenPhone is new and has been on few real phones. Yours helps a lot. Problems come first.", 17).apply { setLineSpacing(0f, 1.2f); layoutParams = ui.lp(FILL_WIDTH, WRAP, bottom = 18) })
        fun way(title: String, second: String, run: () -> Unit) = addView(ui.row(ui.column(ui.text(title, 17, strong = true), ui.text(second, 13, Tone.TEXT2).apply { layoutParams = ui.lp(WRAP, WRAP, top = 2) }).apply { layoutParams = ui.lp(0, WRAP, 1f) }, chevron()).apply {
            background = ui.pressable(glass(), 24); setPadding(ui.dp(16), ui.dp(15), ui.dp(14), ui.dp(15)); layoutParams = ui.lp(FILL_WIDTH, WRAP, bottom = 12)
        }.springy(run))
        way("Something went wrong", "Copies the technical report and opens the form") {
            background("Collecting it") { val text = report(); runOnUiThread {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("OpenPhone report", text)); toast("Report copied. Paste it into the last field")
                browse(form("problem.yml"))
            } }
        }
        way("It works on my phone", "Say what you tried, so others know") { browse(form("phone.yml")) }
        way("I have an idea", "What should it be able to do?") { browse(form("idea.yml")) }
        addView(hint("Your phone’s model, Android version and app version are filled in. Nothing you said, typed or had on screen is included, and nothing is sent until you send it on GitHub. Reports there are public, and you need a free GitHub account."))
    }

    private fun past() = plain("History").apply {
        val list = config.past.reversed()
        if (list.isEmpty()) addView(ui.text("What it does for you will be here.", 20, strong = true).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, bottom = 14) })
        list.forEachIndexed { i, p ->
            val said = ui.text(p.result, 14, Tone.TEXT2, lines = 2)
            val notes = ui.column(*p.found.map { ui.text("• $it", 14, Tone.TEXT2) }.toTypedArray(), *listOf(p.effort()).filter { it.isNotEmpty() }.map { ui.text(it.replaceFirstChar(Char::uppercase), 13, Tone.TEXT3) }.toTypedArray()).apply { visibility = View.GONE }
            var open = false
            val words = ui.column(ui.text(Past.ago(p.at, System.currentTimeMillis()), 12, Tone.TEXT3), ui.text(p.task, 17, strong = true).apply { layoutParams = ui.lp(WRAP, WRAP, top = 1, bottom = 2) }, said, notes)
                .apply { layoutParams = ui.lp(0, WRAP, 1f, left = 12); setPadding(0, ui.dp(3), 0, ui.dp(22)); layoutTransition = android.animation.LayoutTransition().apply { enableTransitionType(android.animation.LayoutTransition.CHANGING) } }
            addView(LinearLayout(context).apply {
                addView(Rail(context, i == 0, i == list.lastIndex), LinearLayout.LayoutParams(ui.dp(15), FILL_WIDTH)); addView(words)
            }.springy { open = !open; said.maxLines = if (open) 40 else 2; notes.visibility = if (open) View.VISIBLE else View.GONE })
        }
        addView(hint("The last ${Past.MAX} tasks, kept encrypted on this phone. The last 8 go to your AI with each task, so you can go on from there."))
        if (list.isNotEmpty()) addView(careful("Clear history", "", "Tap again to clear it") { config.past = emptyList(); render() })
    }

    private fun battery() = plain("Battery").apply {
        val done = config.past.filter { it.seconds > 0 }
        val known = done.filter { it.used > 0 }
        addView(ui.text(if (done.isEmpty()) "What it uses will be here after a few tasks." else "Your last ${if (done.size == 1) "task" else "${done.size} tasks"} took ${done.sumOf { it.seconds }.let { if (it < 60) "$it seconds" else "${(it + 30) / 60} min" }} and asked your AI ${done.sumOf { it.turns }} times.", 21, strong = true).apply { setLineSpacing(0f, 1.2f); layoutParams = ui.lp(FILL_WIDTH, WRAP) })
        addView(hint(if (known.isEmpty()) "What the battery lost during a task shows up once one is long enough to measure, while not charging." else "The whole phone used about ${known.sumOf { it.used } / known.size} mAh per measured task, screen and the app it worked in included. Android doesn’t say what OpenPhone alone used. Tap a task under History to see its share."))
        addView(section("What your settings use"))
        Cost.of(config).sortedByDescending { it.level }.forEach { c ->
            addView(item(c.title, c.why, end = ui.text(c.level.title, 13, if (c.level == Cost.Level.MORE) Tone.WARN else if (c.level == Cost.Level.LITTLE) Tone.TEXT else Tone.TEXT3, strong = true).apply { layoutParams = ui.lp(WRAP, WRAP, left = 14) }) { open(Page.valueOf(c.page)) })
        }
        addView(hint("These are estimates from how each part works, not measurements. A running task uses the most, because the screen and the internet are busy."))
        addView(item("What Android measured", "Opens the app’s page. Look under Battery", end = chevron()) { openFirst(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) })
    }

    /** Says so when a change makes a difference to the battery, wherever it was made. */
    private var costs = emptyList<Cost.Item>()
    private val learnedNow = Runnable { if (page == Page.SKILLS && !isDestroyed) render() }
    private val costly = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        // It may learn something while this page is open.
        if (page == Page.SKILLS && (key == "skills" || key == "reviewed")) { holder.removeCallbacks(learnedNow); holder.postDelayed(learnedNow, 300) }
        val now = Cost.of(config)
        Cost.change(costs, now)?.let(::toast)
        costs = now
    }
    override fun onStart() { super.onStart(); costs = Cost.of(config); config.watch(costly, true) }
    override fun onStop() { config.watch(costly, false); super.onStop() }

    private fun voice() = plain("Voice").apply {
        lateinit var line: Sentence
        fun pick(s: String, on: Boolean, run: () -> Unit) = option(s, on) { run(); line.refresh() }
        val names = { ui.column(
            blank(config.name.takeIf { it != Names.DEFAULT }.orEmpty(), Names.DEFAULT, "Name to call it by", false, Names.LONGEST) { rename(it); line.refresh() },
            options(option(if (config.taught) "Teach it your voice again" else "Teach it your voice", false) { open(Page.TEACH) }).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 14) },
        ) }
        val when_ = { options(*Config.Listens.entries.map { l -> pick(if (l == Config.Listens.BOTH) "Home screen, and after I unlock" else place(l), l == config.listens) { config.listens = l; changed() } }.toTypedArray()) }
        val seconds = { ui.row(blank(config.listenSeconds.toString(), Config.LISTEN_SECONDS.toString(), "Seconds after you unlock", true, 3) { config.listenSeconds = it.toIntOrNull()?.takeIf { n -> n > 0 } ?: Config.LISTEN_SECONDS; line.refresh() }, ui.text("seconds", 15, Tone.TEXT2).apply { layoutParams = ui.lp(WRAP, WRAP, left = 10) }) }
        val speaks = { options(*Speech.LANGUAGES.map { (tag, name) -> pick(name, tag == config.speechLanguage) { speak(tag) } }.toTypedArray()) }
        val voices = listOf(Config.Voice.PHONE to "My phone’s voice", Config.Voice.MAN to "A man’s voice", Config.Voice.WOMAN to "A woman’s voice")
        val voiced = { options(*voices.map { (v, name) -> pick(name, v == config.voiceOut) { startVoice(v) } }.toTypedArray()) }
        line = Sentence(this@MainActivity, ui) {
            var all = listOf<Any>()
            if (config.wake) {
                all += listOf("When I say “", Word("Hey ${config.name}", names), "”, it listens ", Word(place(config.listens).replaceFirstChar(Char::lowercase), when_))
                if (config.listens == Config.Listens.BOTH || config.listens == Config.Listens.UNLOCK) all += listOf(if (config.listens == Config.Listens.BOTH) ", and " else ", ", Word("${config.listenSeconds} seconds", seconds), " after I unlock")
                all += listOf(".\n\nI’ll ", Word(if (config.oneBreath) "say it all in one go" else "pause after the name") { startBreath(!config.oneBreath) }, ". ", Word("Stop listening for it") { config.wake = false; changed() }, ".\n\n")
            } else all += listOf("It listens only when I open it. ", Word("Let me call it by name") { startWake() }, ".\n\n")
            all += listOf("I speak ", Word(Speech.LANGUAGES.first { it.first == config.speechLanguage }.second.let { if (config.speechLanguage.isEmpty()) "my phone’s language" else it }, speaks), ", and ", Word(if (config.speechOnPhone) "my phone" else "Google") { startOnPhone(!config.speechOnPhone) }, " writes it down.\n\nWhen it has a question, it ", Word(if (config.answersByVoice) "opens the microphone" else "waits for my tap") { config.answersByVoice = !config.answersByVoice }, ". When I ask out loud, it ", Word(if (config.speaks) "reads the answer out" else "only shows the answer") { config.speaks = !config.speaks })
            if (config.speaks && Mouth.can()) all += listOf(" in ", Word(voices.first { it.first == config.voiceOut }.second.replaceFirstChar(Char::lowercase), voiced))
            all += "."
            all
        }
        addView(WaveView(context).apply { target = if (config.wake) 0.35f else 0.05f; layoutParams = ui.lp(FILL_WIDTH, ui.dp(64), bottom = 14) })
        addView(line)
        addView(hint(listOfNotNull(
            "Your phone is giving it silence instead of sound right now.".takeIf { config.wake && Wake.muted },
            "It also works while a task runs, to add something or say stop, and while an answer is open. The name is heard on this phone only. Android shows a green microphone while it listens.".takeIf { config.wake },
            "“All in one go” is written down on this phone, which makes more mistakes.".takeIf { config.wake },
            "The two voices of its own speak English. Other languages use your phone’s voice.".takeIf { config.speaks && config.voiceOut != Config.Voice.PHONE },
            if (config.speechOnPhone) (if (SpeechModel.ready(this@MainActivity)) "What you say stays on this phone. Google still gets names and short commands right more often." else "Your phone’s own service usually keeps your voice here, but makes more mistakes.") else "Google understands best. What you say to it goes to Google.",
        ).joinToString(" ")).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 22) })
    }

    private fun place(l: Config.Listens) = when (l) {
        Config.Listens.HOME -> "On my home screen"
        Config.Listens.BOTH -> "On my home screen"
        Config.Listens.UNLOCK -> "Only for a moment"
        Config.Listens.ALWAYS -> "In every app"
    }

    /** The page comes from the library in links/. It is kept, so what is typed in it is still there after a visit to the browser. */
    private val linksView by lazy {
        com.stillm8.links.LinksView(this, Linked.of(this), com.stillm8.links.Look(
            text = Tone.TEXT, soft = Tone.TEXT2, card = android.graphics.Color.argb(240, 24, 44, 88), line = Tone.LINE, field = Tone.WELL,
            main = android.graphics.Color.WHITE, onMain = Tone.INK, good = Tone.OK, warn = Tone.WARN, round = 24,
        )).apply {
            wish = Linked::wish
            onPage = { linksTitle.text = it.ifEmpty { CONNECTIONS }; (shown() as? ScrollView)?.scrollTo(0, 0) }
            // The browser is in front then. See and tap lets the app come back by itself.
            onReturn = { AgentService.running?.startActivity(Intent(this@MainActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)) }
        }
    }
    private lateinit var linksTitle: android.widget.TextView
    private fun connections() = ui.column().apply {
        setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(28)); clipChildren = false; clipToPadding = false
        linksTitle = ui.text(linksView.title.ifEmpty { CONNECTIONS }, 25, strong = true).apply { layoutParams = ui.lp(0, WRAP, 1f, left = 14); letterSpacing = -0.026f }
        addView(ui.row(ui.round(R.drawable.ic_back, "Back", size = 42) { @Suppress("DEPRECATION") onBackPressed() }.apply { (layoutParams as LinearLayout.LayoutParams).leftMargin = 0 }, linksTitle).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, bottom = 18) })
        (linksView.parent as? ViewGroup)?.removeView(linksView)
        addView(linksView)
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
        val (s, study) = input("Model for learning and memory", config.studyModel)
        study.hint = "Leave empty to use the same"
        val (c, key) = input("Key", "", true)
        key.hint = if (config.apiKey.isEmpty()) "Paste your key" else "Saved. Leave empty to keep it"
        val warn = hint("").apply { setTextColor(Tone.WARN); visibility = View.GONE }
        return sheet("Key or your own server", a, b, s, c, hint("Your key is encrypted on this phone. The address above receives your tasks and screen text."), warn,
            ui.row(gap(), ui.button("Save", primary = true) {
                when {
                    !Policy.endpointAllowed(url.text.toString()) -> { warn.text = "Use an address that starts with https. Plain http works only on your own network."; warn.visibility = View.VISIBLE }
                    model.text.isBlank() -> { warn.text = "Add the name of a model that can see pictures."; warn.visibility = View.VISIBLE }
                    else -> {
                        // A saved key is never carried over to a different provider address.
                        if (url.text.toString().trim().trimEnd('/') != config.baseUrl) config.apiKey = ""
                        config.baseUrl = url.text.toString()
                        config.model = model.text.toString()
                        config.studyModel = study.text.toString()
                        if (key.text.isNotEmpty()) config.apiKey = key.text.toString()
                        toast("Saved")
                        open(if (config.setupDone) Page.AI else Page.ACCESS)
                    }
                }
            }).apply { layoutParams = ui.lp(FILL_WIDTH, WRAP, top = 8, bottom = 6) },
        )
    }

    private fun more() = sheet("More",
        item("Access", when { !screenOn -> "See and tap is off"; stopped -> "Stopped by your phone"; !micOn -> "Microphone is off. You can still type"; !unlimited -> "Battery limits are on"; else -> "Everything is on" }, !screenOn || stopped || !micOn || !unlimited, end = chevron()) { open(Page.PERMISSIONS) }, line(),
        item("Your AI", when { chatGpt.signedIn -> "ChatGPT, ${modelName()}"; hasKey -> config.model; else -> "Not chosen yet" }, !hasAi, end = chevron()) { open(Page.AI) }, line(),
        item("Battery", "What each setting and task uses", end = chevron()) { open(Page.BATTERY) }, line(),
        item("Tell us how it runs", "Report a problem, or that it works on your phone", end = chevron()) { open(Page.REPORT) }, line(),
        item("Copy a problem report", "Recent errors and settings, without what you said or had on screen", end = chevron()) {
            background("Collecting it") { val text = report(); runOnUiThread {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("OpenPhone report", text)); toast("Copied. Paste it wherever you report the problem")
            } }
        }, line(),
        careful("Forget recent and learned tasks", "Removes the shortcuts OpenPhone made from what you asked", "Tap again to forget them") { config.forget(); toast("Forgotten"); render() }, line(),
        item("Set up again", "Your AI and settings stay", end = chevron()) { config.setupDone = false; open(Page.WELCOME) }, line(),
        item("Design based on Opensky", "By Saad Kamal and contributors, MIT license", end = chevron()) { browse("https://github.com/saadkamal/opensky") }, line(),
        item("Version ${packageManager.getPackageInfo(packageName, 0).versionName}", "See what is new", end = chevron()) { browse("https://github.com/StillM8/OpenPhone/releases") },
    )

    companion object {
        /** Opens the page that explains what is wrong. */
        const val FIX = "fix"
        private const val STARTING = 4000L
        private const val CONNECTIONS = "Connections"
    }
}
