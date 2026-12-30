package com.stillm8.openphone

import org.json.JSONArray
import org.json.JSONObject
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Provider settings, kept on the phone. The API key and ChatGPT tokens are encrypted with an Android Keystore key. */
class Config(context: Context) {
    private val prefs = context.getSharedPreferences("openphone", Context.MODE_PRIVATE)

    var baseUrl: String
        get() = prefs.getString("url", "https://api.openai.com/v1")!!
        set(v) = prefs.edit().putString("url", v.trim().trimEnd('/')).apply()
    var model: String
        get() = prefs.getString("model", "")!!
        set(v) = prefs.edit().putString("model", v.trim()).apply()
    var askEveryTime: Boolean
        get() = prefs.getBoolean("askAll", false)
        set(v) = prefs.edit().putBoolean("askAll", v).apply()
    var pops: Boolean
        get() = prefs.getBoolean("pops", true)
        set(v) = prefs.edit().putBoolean("pops", v).apply()

    var sendScreenshots: Boolean
        get() = prefs.getBoolean("shots", true)
        set(v) = prefs.edit().putBoolean("shots", v).apply()

    /** Setup was finished or skipped once, so the app opens on settings. */
    var setupDone: Boolean
        get() = prefs.getBoolean("setupDone", false)
        set(v) = prefs.edit().putBoolean("setupDone", v).apply()

    /** How the user last gave a task, so the next one starts the same way. */
    var lastVoice: Boolean
        get() = prefs.getBoolean("lastVoice", true)
        set(v) = prefs.edit().putBoolean("lastVoice", v).apply()

    var chatModel: String
        get() = prefs.getString("chatModel", "")!!
        set(v) = prefs.edit().putString("chatModel", v).apply()

    /** The model for what happens in the background: learning, memory and checks. Empty means the one for commands. */
    var studyChatModel: String
        get() = prefs.getString("studyChatModel", "")!!
        set(v) = prefs.edit().putString("studyChatModel", v).apply()
    var studyModel: String
        get() = prefs.getString("studyModel", "")!!
        set(v) = prefs.edit().putString("studyModel", v.trim()).apply()

    /** Thinking levels the chosen ChatGPT model accepts. */
    var efforts: List<String>
        get() = prefs.getString("efforts", "")!!.split(',').filter { it.isNotEmpty() }.ifEmpty { Thinking.COMMON }
        set(v) = prefs.edit().putString("efforts", v.joinToString(",")).apply()
    var effort: String
        get() = prefs.getString("effort", Thinking.DEFAULT)!!
        set(v) = prefs.edit().putString("effort", v).apply()

    /** Open at the bottom of the screen, within reach of a thumb, instead of at the top or where the bubble is. */
    var low: Boolean
        get() = prefs.getBoolean("low", false)
        set(v) = prefs.edit().putBoolean("low", v).apply()

    /** How panels come and go, at the notch and at the bottom. */
    private fun motion(key: String, bottom: Boolean, usual: Motion) = Motion.at(bottom).firstOrNull { it.name == prefs.getString(key, null) } ?: usual
    var motionTop: Motion
        get() = motion("motionTop", false, Motion.LIQUID)
        set(v) = prefs.edit().putString("motionTop", v.name).apply()
    var motionBottom: Motion
        get() = motion("motionBottom", true, Motion.WAVE)
        set(v) = prefs.edit().putString("motionBottom", v.name).apply()

    /** Understand a task said in the same breath as the name. It needs a bigger download. */
    /** Whether answers are read out when the question was spoken. */
    var speaks: Boolean
        get() = prefs.getBoolean("speaks", false)
        set(v) = prefs.edit().putBoolean("speaks", v).apply()
    enum class Voice { PHONE, MAN, WOMAN }
    var voiceOut: Voice
        get() = runCatching { Voice.valueOf(prefs.getString("voiceOut", "")!!) }.getOrDefault(Voice.PHONE)
        set(v) = prefs.edit().putString("voiceOut", v.name).apply()
    var oneBreath: Boolean
        get() = prefs.getBoolean("oneBreath", false)
        set(v) = prefs.edit().putBoolean("oneBreath", v).apply()

    /** ChatGPT's faster lane. It uses up the plan at least twice as quickly, so it starts off. */
    var fast: Boolean
        get() = prefs.getBoolean("fast", false)
        set(v) = prefs.edit().putBoolean("fast", v).apply()

    /** False until the user picks a level; other providers may reject the setting, so it is not sent before that. */
    val effortChosen: Boolean get() = prefs.contains("effort")

    /** Where the bubble was last dropped: which edge, and how far down as a share of the screen. */
    var anchorRight: Boolean
        get() = prefs.getBoolean("anchorRight", true)
        set(v) = prefs.edit().putBoolean("anchorRight", v).apply()
    var anchorY: Float
        get() = prefs.getFloat("anchorY", 0.45f)
        set(v) = prefs.edit().putFloat("anchorY", v).apply()

    /** While working, show only what is going on and not the whole list of steps. */
    var foldSteps: Boolean
        get() = prefs.getBoolean("foldSteps", false)
        set(v) = prefs.edit().putBoolean("foldSteps", v).apply()

    /** The bubble can be put away; the other ways to open OpenPhone keep working. */
    var hideBubble: Boolean
        get() = prefs.getBoolean("hideBubble", false)
        set(v) = prefs.edit().putBoolean("hideBubble", v).apply()

    /**
     * The quiet notification. On by itself only while nothing rests on screen, so there is always a way back.
     */
    var notification: Boolean
        get() = prefs.getBoolean("notification", hideBubble && (!notch || notchStyle == NotchStyle.HIDDEN))
        set(v) = prefs.edit().putBoolean("notification", v).apply()

    /** Sit around the camera at the top instead of at the edge. */
    var notch: Boolean
        get() = prefs.getBoolean("notch", false)
        set(v) = prefs.edit().putBoolean("notch", v).apply()

    var notchStyle: NotchStyle
        get() = NotchStyle.entries.firstOrNull { it.name == prefs.getString("notchStyle", null) } ?: NotchStyle.BUTTONS
        set(v) = prefs.edit().putString("notchStyle", v.name).apply()

    /** How brightly the bubble and what rests at the camera shine. */
    var glow: Glow
        get() = Glow.entries.firstOrNull { it.name == prefs.getString("glow", null) } ?: Glow.OFF
        set(v) = prefs.edit().putString("glow", v.name).apply()

    /** At the notch, open below the clock and icons instead of over them. */
    var clearBar: Boolean
        get() = prefs.getBoolean("clearBar", true)
        set(v) = prefs.edit().putBoolean("clearBar", v).apply()

    /** How the user adjusted the shape around the notch, in dp. The phone's own measurements are the starting point. */
    enum class Fit(val from: Int, val to: Int) { WIDTH(-40, 160), HEIGHT(-20, 40), SIDE(-180, 180), DOWN(0, 48) }
    fun fit(f: Fit) = prefs.getInt("notch$f", 0)
    fun setFit(f: Fit, dp: Int) = prefs.edit().putInt("notch$f", dp.coerceIn(f.from, f.to)).apply()

    var fitting: Notch.Fitting
        get() = Notch.Fitting(fit(Fit.WIDTH), fit(Fit.HEIGHT), fit(Fit.SIDE), fit(Fit.DOWN))
        set(v) { setFit(Fit.WIDTH, v.wider); setFit(Fit.HEIGHT, v.taller); setFit(Fit.SIDE, v.across); setFit(Fit.DOWN, v.down) }

    /** Listening for "Hey OpenPhone". */
    var wake: Boolean
        get() = prefs.getBoolean("wake", false)
        set(v) = prefs.edit().putBoolean("wake", v).apply()

    /** What the user calls it. "Hey" and this name wake it up. */
    var name: String
        get() = prefs.getString("name", Names.DEFAULT)!!
        set(v) = prefs.edit().putString("name", Names.clean(v)).apply()

    /** The same name as sounds, see [Names.phrases]. */
    var phrases: String
        get() = prefs.getString("phrases", null) ?: Names.phrases(Names.DEFAULT)
        set(v) = prefs.edit().putString("phrases", v).apply()

    /** True once the phrases come from the user's own voice. */
    var taught: Boolean
        get() = prefs.getBoolean("taught", false)
        set(v) = prefs.edit().putBoolean("taught", v).apply()

    /** When it listens. Android shows a green microphone all that time, so by default it isn't everywhere. */
    enum class Listens(val title: String, val about: String, val after: String? = null) {
        HOME("On your home screen", "The green light goes away when you open an app"),
        BOTH("Home screen, plus ", "Also right after you unlock, whichever app is open", " seconds"),
        UNLOCK("For ", "The least battery and green light", " seconds after you unlock"),
        ALWAYS("Whenever the screen is on", "Works in every app, but the green light stays on");

        fun name(seconds: Int) = if (after == null) title else "$title$seconds$after"
    }

    companion object { const val LISTEN_SECONDS = 20 }

    /** How long it listens after unlocking. */
    var listenSeconds: Int
        get() = prefs.getInt("listenSeconds", LISTEN_SECONDS)
        set(v) = prefs.edit().putInt("listenSeconds", v.coerceIn(1, 999)).apply()
    var listens: Listens
        get() = Listens.entries.firstOrNull { it.name == prefs.getString("listens", null) } ?: Listens.HOME
        set(v) = prefs.edit().putString("listens", v.name).apply()

    var showCursor: Boolean
        get() = prefs.getBoolean("showCursor", true)
        set(v) = prefs.edit().putBoolean("showCursor", v).apply()

    var remembers: Boolean
        get() = prefs.getBoolean("remembers", true)
        set(v) = prefs.edit().putBoolean("remembers", v).apply()

    /** Things the user told OpenPhone about themselves. Stored encrypted. */
    var memories: List<String>
        get() = runCatching { JSONArray(secret("memory")).let { a -> (0 until a.length()).map(a::getString) } }.getOrDefault(emptyList())
        set(v) = setSecret("memory", if (v.isEmpty()) "" else JSONArray(v).toString())

    /** Also picks up what is worth remembering from what was asked, by itself. */
    var picksUp: Boolean
        get() = prefs.getBoolean("picksUp", true)
        set(v) = prefs.edit().putBoolean("picksUp", v).apply()
    /** Up to when the history was looked through for that. What was forgotten doesn't come back out of older tasks. */
    var pickedUp: Long
        get() = prefs.getLong("pickedUp", 0)
        set(v) = prefs.edit().putLong("pickedUp", v).apply()
    /** What was remembered before the last time it did, or null when there is nothing to undo. */
    var memoriesBefore: List<String>?
        get() = secret("memoryBefore").takeIf { it.isNotEmpty() }?.let { s -> runCatching { JSONArray(s).let { a -> (0 until a.length()).map(a::getString) } }.getOrNull() }
        set(v) = setSecret("memoryBefore", v?.let { JSONArray(it).toString() }.orEmpty())

    /** When a task has a question, the microphone opens by itself. */
    var answersByVoice: Boolean
        get() = prefs.getBoolean("answersByVoice", true)
        set(v) = prefs.edit().putBoolean("answersByVoice", v).apply()

    /** Google's online recognition hears far better; the small one on the phone keeps the voice on the phone. */
    var speechOnPhone: Boolean
        get() = prefs.getBoolean("speechOnPhone", false)
        set(v) = prefs.edit().putBoolean("speechOnPhone", v).apply()

    /** A language tag such as en-PK, or empty to follow the phone. */
    var speechLanguage: String
        get() = prefs.getString("speechLanguage", "")!!
        set(v) = prefs.edit().putString("speechLanguage", v).apply()

    /** Connections the user doesn't want to be offered again, by their part. */
    var notOffered: Set<String>
        get() = prefs.getStringSet("notOffered", emptySet())!!.toSet()
        set(v) = prefs.edit().putStringSet("notOffered", v).apply()

    /** How often a connection was offered without an answer. */
    fun offered(part: String): Int = prefs.getInt("offered.$part", 0)
    fun countOffer(part: String) = prefs.edit().putInt("offered.$part", offered(part) + 1).apply()

    /** Latest tasks, newest first, for one-tap repeats. Stored encrypted. */
    val recentTasks: List<String>
        get() = runCatching { JSONArray(secret("recent")).let { a -> (0 until a.length()).map(a::getString) } }.getOrDefault(emptyList())

    fun addRecent(task: String) =
        setSecret("recent", JSONArray((listOf(task) + recentTasks.filterNot { it.equals(task, true) }).take(8)).toString())

    private fun plans() = runCatching { JSONObject(secret("plans")) }.getOrDefault(JSONObject())

    /** Steps that completed this task before, so it can be repeated without a model. */
    fun plan(task: String): List<Step>? = plans().optString(task.trim().lowercase()).takeIf { it.isNotEmpty() }
        ?.let { runCatching { Protocol.parseAll(it, 12) }.getOrNull() }

    /** Tasks that ran [script] by themselves go by the AI again. */
    fun dropPlan(script: String) = plans().let { all ->
        all.keys().asSequence().toList().filter { k -> runCatching { Protocol.parseAll(all.getString(k), 12).any { (it.action as? Action.Script)?.saved.equals(script, true) } }.getOrDefault(false) }.forEach { all.remove(it) }
        setSecret("plans", if (all.length() == 0) "" else all.toString())
    }

    fun savePlan(task: String, steps: List<Step>) {
        // It has to start by opening an app; otherwise it depends on whatever happened to be on screen.
        // A script that was learned opens the app itself.
        if (steps.singleOrNull()?.action !is Action.Script && (steps.size !in 2..10 || steps.first().action !is Action.OpenApp)) return
        val all = plans().put(task.trim().lowercase(), Protocol.encode(steps))
        while (all.length() > 40) all.remove(all.keys().next())
        setSecret("plans", all.toString())
    }

    /** The last tasks and how they ended, oldest first. */
    var past: List<Past>
        get() = Past.decode(secret("past"))
        set(v) = setSecret("past", if (v.isEmpty()) "" else Past.encode(v))

    /** Whether it keeps how things were done. */
    var learns: Boolean
        get() = prefs.getBoolean("learns", true)
        set(v) = prefs.edit().putBoolean("learns", v).apply()

    /** When a finished task is looked at for something to learn. */
    enum class Studies(val title: String) { CHARGING("while my phone charges"), DONE("right after each task"), ASKED("only when I press a button") }
    var studies: Studies
        get() = Studies.entries.firstOrNull { it.name == prefs.getString("studies", null) } ?: Studies.CHARGING
        set(v) = prefs.edit().putString("studies", v.name).apply()

    /** Finished tasks that weren't looked at yet. Stored encrypted. */
    var lessons: List<Lesson>
        get() = Lesson.decode(secret("lessons"))
        set(v) = setSecret("lessons", if (v.isEmpty()) "" else Lesson.encode(v))

    /** Everything done lately, command by command, for when the user wants it gone through. Stored encrypted. */
    var session: List<Lesson>
        get() = Lesson.decode(secret("session"))
        set(v) = setSecret("session", if (v.isEmpty()) "" else Lesson.encode(v))
    /** Up to when that has been gone through. */
    var reviewed: Long
        get() = prefs.getLong("reviewed", 0)
        set(v) = prefs.edit().putLong("reviewed", v).apply()

    fun watch(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener, on: Boolean) = if (on) prefs.registerOnSharedPreferenceChangeListener(l) else prefs.unregisterOnSharedPreferenceChangeListener(l)

    /** What it has learned to do, oldest first. Stored encrypted. */
    var skills: List<Skill>
        get() = Skill.decode(secret("skills"))
        set(v) = setSecret("skills", if (v.isEmpty()) "" else Skill.encode(v))

    /** Tasks there is nothing to learn from, so that isn't asked every time. */
    var dull: List<String>
        get() = secret("dull").lines().filter { it.isNotEmpty() }
        set(v) = setSecret("dull", v.distinct().takeLast(60).joinToString("\n"))

    /** The skills that were looked through the last time. Without new ones there is nothing to put in order. */
    var curated: String
        get() = secret("curated")
        set(v) = setSecret("curated", v)

    /** When what it learned was last put in order, and what was merged then. */
    var tidied: Long
        get() = prefs.getLong("tidied", 0)
        set(v) = prefs.edit().putLong("tidied", v).apply()
    var merged: Curator.Merge?
        get() = Curator.decode(secret("merged"))
        set(v) = setSecret("merged", v?.let(Curator::encode).orEmpty())

    /** What the AI wrote down for itself. Stored encrypted. */
    var notebook: List<Note>
        get() = Notebook.decode(secret("notebook"))
        set(v) = setSecret("notebook", if (v.isEmpty()) "" else Notebook.encode(v))

    fun forget() = prefs.edit().remove("plans").remove("recent").remove("past").remove("skills").remove("merged").remove("dull").remove("lessons").remove("session").remove("curated").remove("notebook").apply()

    /** Random ID for this installation, required by Sign in with ChatGPT. */
    val hostId: String
        get() = prefs.getString("hostId", null) ?: "urn:uuid:${UUID.randomUUID()}".also {
            prefs.edit().putString("hostId", it).apply()
        }

    var apiKey: String
        get() = secret("key")
        set(v) = setSecret("key", v.trim())

    fun secret(name: String): String = runCatching {
        val (iv, data) = prefs.getString(name, null)!!.split(':').map { Base64.decode(it, Base64.NO_WRAP) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, iv))
        String(c.doFinal(data))
    }.getOrDefault("")

    fun setSecret(name: String, value: String) {
        if (value.isBlank()) { prefs.edit().remove(name).apply(); return }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, secret())
        val enc = listOf(c.iv, c.doFinal(value.toByteArray()))
            .joinToString(":") { Base64.encodeToString(it, Base64.NO_WRAP) }
        prefs.edit().putString(name, enc).apply()
    }

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("openphone", null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder("openphone", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return g.generateKey()
    }
}

/** Xiaomi, Redmi and POCO close apps in the background more than others. */
val XIAOMI = android.os.Build.MANUFACTURER.equals("Xiaomi", true)
