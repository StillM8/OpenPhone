package com.stillm8.openphone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

class AgentService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val shots = Executors.newSingleThreadExecutor()
    private lateinit var overlay: Overlay

    @Volatile private var model: Model? = null

    /** Each task gets its own id; Stop bumps it so an old task can never act again. */
    @Volatile private var run = 0

    override fun onServiceConnected() {
        overlay = Overlay(this, onTask = ::start, onStop = ::stop, onOpen = ::warmUp)
        overlay.showBubble()
        worker.execute { loadApps() }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = stop()
    override fun onDestroy() {
        run++
        cancelRequest()
        overlay.removeAll()
        worker.shutdownNow()
        shots.shutdown()
        super.onDestroy()
    }

    private fun cancelRequest() {
        val m = model ?: return
        model = null
        Thread { m.cancel() }.start()
    }

    private fun stop() {
        run++
        cancelRequest()
        overlay.cancelApproval()
        overlay.showBubble()
    }

    /** Gets sign-in and the connection ready while the user is still typing or talking. */
    private fun warmUp() {
        Thread {
            runCatching { ChatGpt(this).takeIf { it.signedIn }?.let { PlanModel(it, "", "").warmUp() } }
        }.start()
    }

    private fun start(task: String) {
        val id = ++run
        cancelRequest()
        overlay.showStatus("Working…")
        worker.execute {
            try {
                val instant = Instant.match(task) { name -> launchable().any { it.first.equals(name, true) } }
                if (instant != null) {
                    Log.i("OpenPhone", "Handled on the phone, more to do: ${instant.rest}")
                    val from = onMain { readScreen() }.pkg
                    val ok = perform(instant.action, null)
                    if (ok && !instant.rest) { main.post { if (id == run) overlay.showBubble() }; return@execute }
                    if (ok) settle(leaving = from)
                    loop(id, task, instant.action.takeIf { ok })
                } else {
                    loop(id, task, null)
                }
            } catch (e: Exception) {
                finish(id, "Stopped: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    private fun <T> onMain(block: () -> T): T {
        val t = FutureTask(block)
        main.post(t)
        return t.get(5, TimeUnit.SECONDS)
    }

    private fun finish(id: Int, message: String) = main.post { if (id == run) overlay.showResult(message) }

    private fun readScreen(): Screen {
        val app = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .let { list -> list.firstOrNull { it.isActive } ?: list.firstOrNull() }
        return Screen.read(app?.root ?: rootInActiveWindow)
    }

    private fun loop(id: Int, task: String, first: Action?) {
        val config = Config(this)
        val chatGpt = ChatGpt(this)
        val provider: Model = if (chatGpt.signedIn) {
            val slug = config.chatModel.ifEmpty {
                checkNotNull(chatGpt.models().firstOrNull()) { "No ChatGPT models available" }.slug
            }
            PlanModel(chatGpt, slug, config.effort)
        } else {
            check(config.model.isNotEmpty()) { "Sign in with ChatGPT, or add an API provider in OpenPhone" }
            Provider(config.baseUrl, config.model, config.apiKey, config.effort.takeIf { config.effortChosen })
        }
        model = provider
        if (id != run) return
        provider.warmUp()
        val history = mutableListOf<String>()
        if (first != null) history.add(describe(first, null))
        var look = false
        repeat(MAX_TURNS) {
            if (id != run) return
            val screen = settle()
            if (screen.pkg == packageName) {
                onMain { performGlobalAction(GLOBAL_ACTION_HOME) }
                settle(leaving = packageName)
                return@repeat
            }
            if (Policy.blockedApp(screen.pkg)) return end(id, BLOCKED)
            val allowed = config.sendScreenshots && !screen.hasPassword
            if (look && !allowed) history.add("Screenshots are not available here")
            val shot = if (allowed && (look || screen.unreadable)) screenshot() else null
            look = false
            if (id != run) return
            val size = resources.displayMetrics.let { "${it.widthPixels}x${it.heightPixels}" }
            val prompt = "Task: $task\nApp: ${screen.pkg}\nPast actions:\n" + history.takeLast(12).joinToString("\n") +
                (if (shot != null) "\nScreen: $size. The screenshot is scaled down; x,y are real screen pixels." else "") +
                "\nElements:\n" + screen.describe(shot != null)
            main.post { if (id == run) overlay.showStatus("Thinking…") }
            val started = System.currentTimeMillis()
            val reply = try {
                provider.ask(prompt, shot)
            } catch (e: IOException) {
                if (id != run) return
                Log.w("OpenPhone", "Request failed (${e.javaClass.simpleName}), retrying once")
                main.post { if (id == run) overlay.showStatus("OpenAI is slow, trying again…") }
                provider.ask(prompt, shot)
            }
            Log.i("OpenPhone", "Model replied in ${System.currentTimeMillis() - started} ms, screenshot: ${shot != null}")
            if (id != run) return

            val steps = try {
                Protocol.parseAll(reply)
            } catch (e: IllegalArgumentException) {
                history.add("Invalid reply: ${e.message}")
                return@repeat
            }
            var now = screen
            for ((i, step) in steps.withIndex()) {
                if (step.action == Action.Look) { look = true; break }
                when (act(id, step, now, i == 0, config, history)) {
                    Next.END -> return
                    Next.ASK_AGAIN -> break
                    Next.CONTINUE -> {
                        val before = lastOutline
                        now = settle(leaving = now.pkg.takeIf { step.action is Action.OpenApp })
                        // Never carry on to "done" after a tap that did nothing.
                        if (step.action is Action.Tap && now.outline() == before) {
                            Log.i("OpenPhone", "Tap changed nothing, asking again")
                            history.add("That tap changed nothing visible. Check before saying it is done.")
                            break
                        }
                    }
                }
            }
        }
        finish(id, "Stopped after $MAX_TURNS turns.")
    }

    /** The screen just before the last step, to tell whether the step had any effect. */
    private var lastOutline = ""

    private enum class Next { CONTINUE, ASK_AGAIN, END }

    private fun end(id: Int, message: String) { finish(id, message) }

    /** Carries out one step on [screen]. [seen] is true when the model chose it looking at this very screen. */
    private fun act(id: Int, step: Step, screen: Screen, seen: Boolean, config: Config, history: MutableList<String>): Next {
        if (id != run) return Next.END
        val action = step.action
        if (action is Action.Done) { finish(id, action.summary); return Next.END }
        if (Policy.blockedApp(screen.pkg) && action !is Action.OpenApp && action != Action.Home) {
            finish(id, BLOCKED)
            return Next.END
        }
        var now = screen
        val byPosition = action is Action.Tap && action.id == null && action.label == null
        val needsElement = (action is Action.Tap && !byPosition) || action is Action.Type || action is Action.Point || action == Action.Enter
        fun locate(s: Screen): Element? = when (action) {
            is Action.Tap -> if (action.label != null) s.find(action.label) else action.id?.let { s.elements.getOrNull(it) }
            is Action.Type -> if (action.id != null) s.elements.getOrNull(action.id) else s.focused()
            is Action.Point -> s.elements.getOrNull(action.id)
            Action.Enter -> s.focused()
            else -> null
        }
        var element = locate(now)
        val byLabel = action is Action.Tap && action.label != null
        if (needsElement && element == null && !seen) {
            // A planned step can arrive before its screen has finished loading.
            val deadline = System.currentTimeMillis() + if (byLabel) 600 else 2000
            while (element == null && System.currentTimeMillis() < deadline && id == run) {
                Thread.sleep(150)
                now = onMain { readScreen() }
                element = locate(now)
            }
            if (Policy.blockedApp(now.pkg)) { finish(id, BLOCKED); return Next.END }
        }
        if (byLabel && element == null) {
            // Looking further down a list needs no model.
            var scrolls = 0
            while (element == null && scrolls++ < 8 && id == run) {
                val list = now.elements.filter { it.node.isScrollable }.maxByOrNull { it.bounds.width() * it.bounds.height() } ?: break
                if (!onMain { list.node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) }) break
                val pkg = now.pkg
                now = settle()
                if (now.pkg != pkg) break
                element = locate(now)
            }
        }
        val text = describe(action, element)
        if (needsElement && element == null) {
            Log.i("OpenPhone", "Step ${action.javaClass.simpleName} not found on screen")
            history.add("Not on screen: $text")
            return Next.ASK_AGAIN
        }
        if (action is Action.Point) {
            main.post { if (id == run) overlay.point(element!!.bounds, action.caption) }
            return Next.END
        }
        if (element?.node?.isPassword == true && action !is Action.Tap) {
            finish(id, "Please enter the password yourself, then start the task again.")
            return Next.END
        }
        val asked = Policy.needsApproval(step, if (action == Action.Enter) element?.purpose else element?.label, config.askEveryTime, now.pkg, element?.kind)
        if (asked && !approve(id, "$text\n${step.reason}", element)) {
            finish(id, "Stopped. Nothing further was done.")
            return Next.END
        }
        // The screen may have changed while the model was thinking or the question was open.
        if ((asked || seen) && (needsElement || action is Action.Swipe || byPosition)) {
            val fresh = onMain { readScreen() }
            val target = element
            val same = fresh.pkg == now.pkg && (target == null || fresh.elements.any {
                it.bounds == target.bounds && it.kind == target.kind && Policy.sameLabel(target.label, it.label, step.risky)
            })
            if (!same) {
                history.add("Screen changed, skipped: $text")
                return Next.ASK_AGAIN
            }
        }
        if (id != run) return Next.END
        main.post { if (id == run) overlay.showStatus(text) }
        lastOutline = now.outline()
        val began = System.currentTimeMillis()
        val ok = perform(action, element)
        // The kind of step only; what is on screen never goes to the log.
        Log.i("OpenPhone", "Step ${action.javaClass.simpleName} ok=$ok in ${System.currentTimeMillis() - began} ms")
        history.add(text + if (ok) "" else " (failed)")
        return if (ok) Next.CONTINUE else Next.ASK_AGAIN
    }

    /** Waits until the screen stops changing instead of a fixed pause. [leaving] waits for another app to appear. */
    private fun settle(leaving: String? = null): Screen {
        val deadline = System.currentTimeMillis() + if (leaving != null) 2500 else 900
        Thread.sleep(120)
        var last = onMain { readScreen() }
        var signature = last.outline()
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(100)
            val now = onMain { readScreen() }
            val next = now.outline()
            if (next == signature && now.elements.isNotEmpty() && now.pkg != leaving) return now
            last = now
            signature = next
        }
        return last
    }

    private fun describe(a: Action, e: Element?): String {
        val target = (e?.label?.takeIf { it.isNotBlank() } ?: (a as? Action.Tap)?.label)?.let { "\"$it\"" }
        return when (a) {
            is Action.Tap -> (if (a.long) "Long-press " else "Tap ") + (target ?: e?.kind ?: "at ${a.x},${a.y}")
            is Action.Type -> "Type \"${a.text}\" into ${target ?: "the field"}"
            is Action.Swipe -> "Swipe ${a.direction}"
            is Action.OpenApp -> "Open ${a.name}"
            Action.Back -> "Go back"
            Action.Home -> "Go to home screen"
            Action.Wait -> "Wait"
            Action.Enter -> "Press enter in ${target ?: "the field"}"
            Action.Look -> "Look"
            is Action.Point -> a.caption
            is Action.Done -> a.summary
        }
    }

    private fun approve(id: Int, question: String, element: Element?): Boolean {
        val latch = CountDownLatch(1)
        var yes = false
        main.post {
            if (id != run) latch.countDown()
            else overlay.ask(question, element?.bounds) { yes = it; latch.countDown() }
        }
        val answered = latch.await(2, TimeUnit.MINUTES)
        onMain { if (id == run) overlay.showStatus("Working…") }
        Thread.sleep(300)
        return answered && yes && id == run
    }

    private fun perform(a: Action, e: Element?): Boolean = when (a) {
        is Action.Tap -> {
            val x = e?.bounds?.centerX() ?: a.x!!
            val y = e?.bounds?.centerY() ?: a.y!!
            // Pressing the control itself is quicker than a finger gesture and cannot land on our own panel.
            val clicked = !a.long && e != null && e.node.isClickable && onMain { e.node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
            clicked || gesture(x, y, x, y, if (a.long) 700 else 60)
        }
        is Action.Type -> onMain {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, a.text)
            }
            e!!.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }
        is Action.Swipe -> {
            val w = resources.displayMetrics.widthPixels
            val h = resources.displayMetrics.heightPixels
            val cx = w / 2
            val cy = h / 2
            when (a.direction) {
                "up" -> gesture(cx, h * 7 / 10, cx, h * 3 / 10, 300)
                "down" -> gesture(cx, h * 3 / 10, cx, h * 7 / 10, 300)
                "left" -> gesture(w * 8 / 10, cy, w * 2 / 10, cy, 300)
                else -> gesture(w * 2 / 10, cy, w * 8 / 10, cy, 300)
            }
        }
        Action.Enter -> onMain { e!!.node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) }
        Action.Wait -> { Thread.sleep(1000); true }
        is Action.OpenApp -> openApp(a.name)
        Action.Back -> onMain { performGlobalAction(GLOBAL_ACTION_BACK) }
        Action.Home -> onMain { performGlobalAction(GLOBAL_ACTION_HOME) }
        else -> true
    }

    /** Installed apps as name to package. Read once per service start, refreshed when a name is not found. */
    @Volatile private var apps: List<Pair<String, String>> = emptyList()

    private fun loadApps() = packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
        .filter { it.second != packageName }
        .also { apps = it }

    private fun launchable() = apps.ifEmpty { loadApps() }

    private fun openApp(name: String): Boolean {
        if (launchable().none { it.first.contains(name, true) }) loadApps()
        val match = apps.firstOrNull { it.first.equals(name, true) }
            ?: apps.firstOrNull { it.first.contains(name, true) } ?: return false
        val intent = packageManager.getLaunchIntentForPackage(match.second) ?: return false
        return onMain { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }
    }

    private fun gesture(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long): Boolean {
        if (minOf(x1, y1, x2, y2) < 0) return false
        val latch = CountDownLatch(1)
        var ok = false
        onMain { overlay.setTouchable(false) }
        Thread.sleep(50)
        main.post {
            val path = Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }
            val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build()
            val sent = dispatchGesture(g, object : GestureResultCallback() {
                override fun onCompleted(d: GestureDescription?) { ok = true; latch.countDown() }
                override fun onCancelled(d: GestureDescription?) = latch.countDown()
            }, null)
            if (!sent) latch.countDown()
        }
        latch.await(5, TimeUnit.SECONDS)
        onMain { overlay.setTouchable(true) }
        return ok
    }

    private fun screenshot(): String? {
        val latch = CountDownLatch(1)
        var result: String? = null
        onMain { overlay.setVisible(false) }
        Thread.sleep(150)
        takeScreenshot(Display.DEFAULT_DISPLAY, shots,
            object : TakeScreenshotCallback {
                override fun onSuccess(s: ScreenshotResult) {
                    val hard = Bitmap.wrapHardwareBuffer(s.hardwareBuffer, s.colorSpace)
                    val soft = hard?.copy(Bitmap.Config.ARGB_8888, false)
                    s.hardwareBuffer.close()
                    if (soft != null) {
                        // Small enough to upload quickly while text stays readable.
                        val small = Bitmap.createScaledBitmap(soft, soft.width * 2 / 5, soft.height * 2 / 5, true)
                        val out = ByteArrayOutputStream()
                        small.compress(Bitmap.CompressFormat.JPEG, 50, out)
                        result = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                    }
                    latch.countDown()
                }

                override fun onFailure(errorCode: Int) = latch.countDown()
            })
        latch.await(5, TimeUnit.SECONDS)
        onMain { overlay.setVisible(true) }
        return result
    }

    private companion object {
        const val MAX_TURNS = 20
        const val BLOCKED = "I don't operate password or authenticator apps. Please do that part yourself."
    }
}
