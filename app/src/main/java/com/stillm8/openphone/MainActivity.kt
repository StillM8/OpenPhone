package com.stillm8.openphone

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val config = Config(this)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }

        fun text(s: String) = TextView(this).apply { text = s; textSize = 15f }.also(root::addView)
        fun field(title: String, value: String, type: Int = InputType.TYPE_TEXT_VARIATION_URI): EditText {
            text(title)
            return EditText(this).apply {
                inputType = InputType.TYPE_CLASS_TEXT or type
                setText(value)
            }.also(root::addView)
        }
        fun toggle(title: String, on: Boolean) = Switch(this).apply { text = title; isChecked = on }.also(root::addView)
        fun button(title: String, run: () -> Unit) =
            Button(this).apply { text = title; setOnClickListener { run() } }.also(root::addView)

        val chatGpt = ChatGpt(this)
        fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
        fun background(work: () -> Unit) = Thread {
            try { work() } catch (e: Exception) { runOnUiThread { toast(e.message ?: e.javaClass.simpleName) } }
        }.start()

        if (chatGpt.signedIn) {
            text("Using your ChatGPT plan ${chatGpt.email}\nModel: ${config.chatModel.ifEmpty { "first available" }}")
            button("Choose model") {
                background {
                    val models = chatGpt.models()
                    runOnUiThread {
                        AlertDialog.Builder(this).setTitle("Model")
                            .setItems(models.map { it.name }.toTypedArray()) { _, i ->
                                config.chatModel = models[i].slug
                                config.efforts = models[i].efforts
                                if (config.effort !in models[i].efforts) config.effort = models[i].efforts.first()
                                recreate()
                            }.show()
                    }
                }
            }
            button("Find the fastest model") {
                toast("Testing, this can take a minute")
                background {
                    val prompt = "Task: Open the battery page\nApp: com.android.settings\nPast actions:\nElements:\n" +
                        "0. button \"Wi-Fi\"\n1. button \"Bluetooth\"\n2. button \"Battery\"\n3. button \"Display\""
                    val results = chatGpt.models().take(8).map { m ->
                        val effort = m.efforts.first()
                        val ms = (1..2).map {
                            val start = System.currentTimeMillis()
                            runCatching { PlanModel(chatGpt, m.slug, effort).ask(prompt, null) }
                                .fold({ System.currentTimeMillis() - start }, { Long.MAX_VALUE })
                        }.max()
                        Log.i("OpenPhone", "Speed ${m.slug} $effort: ${if (ms == Long.MAX_VALUE) "failed" else "$ms ms"}")
                        m to ms
                    }.filter { it.second != Long.MAX_VALUE }.sortedBy { it.second }
                    runOnUiThread {
                        AlertDialog.Builder(this).setTitle("Slowest of two tries")
                            .setItems(results.map { "${it.first.name}: %.1f s".format(it.second / 1000.0) }.toTypedArray()) { _, i ->
                                config.chatModel = results[i].first.slug
                                config.efforts = results[i].first.efforts
                                config.effort = results[i].first.efforts.first()
                                recreate()
                            }.show()
                    }
                }
            }
            button("Manage usage") {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://chatgpt.com/settings/usage")))
            }
            button("Sign out") {
                background {
                    val revoked = chatGpt.signOut()
                    runOnUiThread {
                        if (!revoked) toast("Signed out here. Also disconnect OpenPhone in ChatGPT settings.")
                        recreate()
                    }
                }
            }
        } else {
            button("Continue with ChatGPT") {
                background {
                    chatGpt.signIn { url -> runOnUiThread { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
                    runOnUiThread { toast("Signed in"); recreate() }
                }
            }
        }
        fun chooseThinking(levels: List<String>) = AlertDialog.Builder(this).setTitle("Thinking")
            .setSingleChoiceItems(levels.map(Thinking::name).toTypedArray(), levels.indexOf(config.effort)) { d, i ->
                config.effort = levels[i]
                d.dismiss()
                recreate()
            }.show()
        button("Thinking: ${Thinking.name(config.effort)}") {
            if (!chatGpt.signedIn) chooseThinking(Thinking.COMMON) else background {
                val models = chatGpt.models()
                val current = models.firstOrNull { it.slug == config.chatModel } ?: models.firstOrNull()
                config.efforts = current?.efforts ?: Thinking.COMMON
                runOnUiThread { chooseThinking(config.efforts) }
            }
        }
        text("More thinking is more careful, but slower and uses more of your plan. Low suits most tasks.")
        text("\nOr use your own OpenAI-compatible provider (used when signed out of ChatGPT).")
        val url = field("Provider address", config.baseUrl)
        val model = field("Model name", config.model)
        val key = field(
            if (config.apiKey.isEmpty()) "API key" else "API key (saved; leave empty to keep)",
            "", InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        val askAll = toggle("Ask before every action", config.askEveryTime)
        val shots = toggle("Allow screenshots when text isn't enough", config.sendScreenshots)
        button("Save") {
            if (!Policy.endpointAllowed(url.text.toString())) {
                Toast.makeText(this, "Use https (http only for local models)", Toast.LENGTH_LONG).show()
            } else {
                // A saved key is never carried over to a different provider address.
                if (url.text.toString().trim().trimEnd('/') != config.baseUrl) config.apiKey = ""
                config.baseUrl = url.text.toString()
                config.model = model.text.toString()
                if (key.text.isNotEmpty()) config.apiKey = key.text.toString()
                config.askEveryTime = askAll.isChecked
                config.sendScreenshots = shots.isChecked
                key.setText("")
                Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
            }
        }
        button("Forget recent and learned tasks") { config.forget(); toast("Forgotten") }
        button("Turn on screen control") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        button("Allow microphone") { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) }
        text("After turning on screen control, use the blue OP bubble in any app: tap for controls, hold to talk, drag to move.")
        setContentView(ScrollView(this).apply { addView(root); fitsSystemWindows = true })
    }
}
