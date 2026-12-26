package com.stillm8.openphone

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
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

        text("Use any OpenAI-compatible provider with a model that can read images.")
        val url = field("Provider address", config.baseUrl)
        val model = field("Model name", config.model)
        val key = field(
            if (config.apiKey.isEmpty()) "API key" else "API key (saved; leave empty to keep)",
            "", InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        val askAll = toggle("Ask before every action", config.askEveryTime)
        val shots = toggle("Send screenshots to the provider", config.sendScreenshots)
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
        button("Turn on screen control") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        button("Allow microphone") { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) }
        text("After turning on screen control, tap the blue OP bubble in any app.")
        setContentView(ScrollView(this).apply { addView(root); fitsSystemWindows = true })
    }
}
