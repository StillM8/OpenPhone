package com.stillm8.openphone

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognizerIntent
import android.util.Log

/**
 * An invisible screen with two jobs: it is what Android opens when OpenPhone is the default assistant,
 * and it does what only a screen can do for voice: ask for the microphone, or show the phone's own voice box.
 */
class VoiceActivity : Activity() {
    private var answered = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        opened = true
        when {
            // Nothing should start working on a phone nobody has unlocked.
            getSystemService(KeyguardManager::class.java).isKeyguardLocked -> { answered = true; finish() }
            !intent.hasExtra(HELP) -> { answered = true; hand(System.currentTimeMillis() + if (AgentService.enabled(this)) 3000 else 0) }
            savedInstanceState != null -> Unit
            intent.getStringExtra(HELP) == ASK && !micOn() -> requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            else -> phoneVoice()
        }
    }

    /** Passes the tap on. After the phone ended OpenPhone, Android needs a moment to bring it back, so this waits until [until]. */
    private fun hand(until: Long) {
        val agent = AgentService.running
        when {
            isFinishing || isDestroyed -> Unit
            agent != null -> { finish(); agent.onAssist(intent.getStringExtra(HOW) ?: Ways.TALK.takeIf { intent.action in SPOKEN }, meant = intent.hasExtra(HOW)) }
            System.currentTimeMillis() < until -> window.decorView.postDelayed({ hand(until) }, 100)
            else -> {
                Log.w("OpenPhone", "Opened without a running service")
                startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.FIX, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                finish()
            }
        }
    }

    private fun micOn() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) {
        if (micOn()) { answered = true; finish(); AgentService.running?.onVoiceReady() } else phoneVoice()
    }

    /** The phone's own voice box listens itself, so it works even when OpenPhone may not use the microphone. */
    private fun phoneVoice() {
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(
                Speech.request(Speech.language(this, Config(this)), emptyList())
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, "What should OpenPhone do?"), 2,
            )
        } catch (e: ActivityNotFoundException) {
            Log.w("OpenPhone", "No voice box on this phone")
            answer(emptyList(), "No speech service found. Install or turn on the Google app, or type instead.")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) =
        answer(data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS).orEmpty().filter { it.isNotBlank() }, null)

    private fun answer(heard: List<String>, problem: String?) {
        answered = true
        finish()
        AgentService.running?.onVoiceText(heard, problem)
    }

    override fun onDestroy() {
        if (!answered && isFinishing) AgentService.running?.onVoiceText(emptyList(), null)
        super.onDestroy()
    }

    companion object {
        /** Set when this screen really came up. */
        @Volatile var opened = false

        /** Asked for by a button on headphones or in a car, where typing makes no sense. */
        private val SPOKEN = setOf(Intent.ACTION_VOICE_COMMAND, "android.intent.action.VOICE_ASSIST", RecognizerIntent.ACTION_WEB_SEARCH, RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE)

        /** How to open: one of the names in [Ways]. */
        const val HOW = "how"
        const val HELP = "help"
        const val ASK = "ask"
        const val PHONE = "phone"
    }
}
