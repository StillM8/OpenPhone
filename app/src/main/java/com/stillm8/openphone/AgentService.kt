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
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

class AgentService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val shots = Executors.newSingleThreadExecutor()
    private lateinit var overlay: Overlay

    /** Each task gets its own id; Stop bumps it so an old task can never act again. */
    @Volatile private var run = 0

    override fun onServiceConnected() {
        overlay = Overlay(this, onTask = ::start, onStop = ::stop)
        overlay.showBubble()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = stop()
    override fun onDestroy() {
        run++
        overlay.removeAll()
        worker.shutdownNow()
        shots.shutdown()
        super.onDestroy()
    }

    private fun stop() {
        run++
        overlay.cancelApproval()
        overlay.showBubble()
    }

    private fun start(task: String) {
        val id = ++run
        overlay.showStatus("Working…")
        worker.execute {
            try {
                loop(id, task)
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

    private fun loop(id: Int, task: String) {
        val config = Config(this)
        val chatGpt = ChatGpt(this)
        val provider: Model = if (chatGpt.signedIn) {
            val model = config.chatModel.ifEmpty {
                checkNotNull(chatGpt.models().firstOrNull()) { "No ChatGPT models available" }.first
            }
            PlanModel(chatGpt, model)
        } else {
            check(config.model.isNotEmpty()) { "Sign in with ChatGPT, or add an API provider in OpenPhone" }
            Provider(config.baseUrl, config.model, config.apiKey)
        }
        val history = mutableListOf<String>()
        Thread.sleep(400) // let the keyboard and task box close
        repeat(MAX_STEPS) {
            if (id != run) return
            val screen = onMain { readScreen() }
            if (screen.pkg == packageName) {
                onMain { performGlobalAction(GLOBAL_ACTION_HOME) }
                Thread.sleep(800)
                return@repeat
            }
            if (Policy.blockedApp(screen.pkg)) {
                return finish(id, "I don't operate password or authenticator apps. Please do that part yourself.").let { }
            }
            val shot = if (config.sendScreenshots && !screen.hasPassword) screenshot() else null
            if (id != run) return
            val size = resources.displayMetrics.let { "${it.widthPixels}x${it.heightPixels}" }
            val prompt = "Task: $task\nApp: ${screen.pkg}\nScreen: $size\nPast actions:\n" +
                history.takeLast(10).joinToString("\n") + "\nElements:\n" + screen.describe()
            main.post { if (id == run) overlay.showStatus("Thinking…") }
            val started = System.currentTimeMillis()
            val reply = try {
                provider.ask(prompt, shot)
            } catch (e: SocketTimeoutException) {
                if (id != run) return
                Log.w("OpenPhone", "Model timed out, retrying once")
                main.post { if (id == run) overlay.showStatus("Still waiting, trying again…") }
                provider.ask(prompt, shot)
            }
            Log.i("OpenPhone", "Model replied in ${System.currentTimeMillis() - started} ms")
            if (id != run) return

            val step = try {
                Protocol.parse(reply)
            } catch (e: IllegalArgumentException) {
                history.add("Invalid reply: ${e.message}")
                return@repeat
            }
            val action = step.action
            if (action is Action.Done) return finish(id, action.summary).let { }
            val elementId = when (action) {
                is Action.Tap -> action.id
                is Action.Type -> action.id
                is Action.Point -> action.id
                else -> null
            }
            val element = elementId?.let { screen.elements.getOrNull(it) }
            if (elementId != null && element == null) {
                history.add("No element $elementId on screen")
                return@repeat
            }
            if (action is Action.Point) {
                main.post { if (id == run) overlay.point(element!!.bounds, action.caption) }
                return
            }
            if (action is Action.Type && element!!.node.isPassword) {
                return finish(id, "Please enter the password yourself, then start the task again.").let { }
            }

            val text = describe(action, element)
            if (Policy.needsApproval(step, element?.label, config.askEveryTime, screen.pkg, element?.kind)) {
                if (!approve(id, "$text\n${step.reason}", element)) {
                    return finish(id, "Stopped. Nothing further was done.").let { }
                }
            }
            // The screen may have changed while the model was thinking or the question was open.
            if (action is Action.Tap || action is Action.Type || action is Action.Swipe) {
                val now = onMain { readScreen() }
                val same = now.pkg == screen.pkg && (elementId == null || now.elements.getOrNull(elementId)?.let {
                    Policy.sameLabel(element!!.label, it.label, step.risky) && it.bounds == element.bounds
                } == true)
                if (!same) {
                    history.add("Screen changed, skipped: $text")
                    return@repeat
                }
            }
            if (id != run) return
            main.post { if (id == run) overlay.showStatus(text) }
            val ok = perform(action, element)
            history.add(text + if (ok) "" else " (failed)")
            Thread.sleep(if (action is Action.OpenApp) 2000 else 900)
        }
        finish(id, "Stopped after $MAX_STEPS steps.")
    }

    private fun describe(a: Action, e: Element?): String {
        val target = e?.label?.takeIf { it.isNotBlank() }?.let { "\"$it\"" }
        return when (a) {
            is Action.Tap -> (if (a.long) "Long-press " else "Tap ") + (target ?: e?.kind ?: "at ${a.x},${a.y}")
            is Action.Type -> "Type \"${a.text}\" into ${target ?: "the field"}"
            is Action.Swipe -> "Swipe ${a.direction}"
            is Action.OpenApp -> "Open ${a.name}"
            Action.Back -> "Go back"
            Action.Home -> "Go to home screen"
            Action.Wait -> "Wait"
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
            gesture(x, y, x, y, if (a.long) 700 else 60)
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
        is Action.OpenApp -> openApp(a.name)
        Action.Back -> onMain { performGlobalAction(GLOBAL_ACTION_BACK) }
        Action.Home -> onMain { performGlobalAction(GLOBAL_ACTION_HOME) }
        else -> true
    }

    private fun openApp(name: String): Boolean {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcher, 0)
            .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
            .filter { it.second != packageName }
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
        Thread.sleep(100)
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
                        // Half size keeps uploads small; element bounds stay in real screen pixels.
                        val small = Bitmap.createScaledBitmap(soft, soft.width / 2, soft.height / 2, true)
                        val out = ByteArrayOutputStream()
                        small.compress(Bitmap.CompressFormat.JPEG, 70, out)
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

    private companion object { const val MAX_STEPS = 25 }
}
