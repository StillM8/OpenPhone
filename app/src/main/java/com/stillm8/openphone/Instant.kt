package com.stillm8.openphone

import java.net.URLEncoder

/** Commands the phone can carry out by itself, without waiting for a model. */
object Instant {
    /** [rest] is true when the task continues after this action, so the model takes over from there. */
    data class Match(val action: Action, val rest: Boolean)

    private val I = RegexOption.IGNORE_CASE
    private val OPEN = Regex("^(?:please )?(?:open|launch|start) (?:up )?(?:the )?(.+)$", I)
    private val THEN = Regex(",? (?:and then|and|then) |, ", I)
    private val PAGE = Regex("^(?:open|show|go to) (settings (?:and|then) (?:go to|open|show) )?(?:me )?(?:the )?(.+?)( page| settings)?$", I)
    private val WEB = Regex("^(?:google|(?:do a )?(?:search|look) (?:(?:on |in )?google|(?:on )?the (?:web|internet)|online)(?: for)?) (.+)$", I)
    private val SHOW = Regex("^(?:(?:show|find|get|give)(?: me)? |search (?:for )?)?(?:some |a few |a )?(?:pictures?|images?|photos?|pics?) of (.+)$", I)
    /** Those are on the phone and not on the web. */
    private val OWN = Regex("\\b(?:my|me|mine|us|our|this|that|it|from|last|taken|gallery|camera|album)\\b", I)
    private val CHROME = Regex("^(?:open )?(?:google )?chrome (?:and|then) (?:search(?: for)?|google) (.+)$", I)
    private val TUBE = Regex("^(?:search youtube for|open youtube (?:and|then) search(?: for)?) (.+)$", I)
    private val SONG = Regex("^play (.+?) (?:on|in|with|from|using) spotify$", I)
    private val MAPS = Regex("^(?:navigate|(?:show me |give me |get )?directions|take me) to (.+)$", I)
    private val CALL = Regex("^(?:call|dial|ring) (\\+?[\\d -]{5,18})$", I)
    private val COUNT = listOf("one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "ten" to 10, "fifteen" to 15, "twenty" to 20, "thirty" to 30, "forty five" to 45)
        .map { Regex("\\b${it.first}(?=[ -](?:second|minute|hour))", I) to it.second.toString() }
    private val TIMER = Regex("^(?:set |start )?(?:a )?(?:timer for (\\d{1,3}) (second|minute|hour)s?|(\\d{1,3})[ -](second|minute|hour) timer)$", I)
    private val ALARM = Regex("^(?:set )?(?:an )?(?:alarm (?:for|at)|wake me up at) (\\d{1,2})(?::(\\d{2}))? ?(am|pm)$", I)

    private val PAGES = mapOf(
        "wifi" to "android.settings.WIFI_SETTINGS", "wi-fi" to "android.settings.WIFI_SETTINGS",
        "bluetooth" to "android.settings.BLUETOOTH_SETTINGS", "display" to "android.settings.DISPLAY_SETTINGS",
        "sound" to "android.settings.SOUND_SETTINGS", "battery" to "android.intent.action.POWER_USAGE_SUMMARY",
        "storage" to "android.settings.INTERNAL_STORAGE_SETTINGS", "location" to "android.settings.LOCATION_SOURCE_SETTINGS",
        "accessibility" to "android.settings.ACCESSIBILITY_SETTINGS", "airplane mode" to "android.settings.AIRPLANE_MODE_SETTINGS",
        "date and time" to "android.settings.DATE_SETTINGS", "about phone" to "android.settings.DEVICE_INFO_SETTINGS",
        "keyboard" to "android.settings.INPUT_METHOD_SETTINGS", "nfc" to "android.settings.NFC_SETTINGS",
        "developer options" to "android.settings.APPLICATION_DEVELOPMENT_SETTINGS",
    )

    private val PHRASES: Map<String, Action> = buildMap {
        fun all(a: Action, vararg words: String) = words.forEach { put(it, a) }
        all(Action.Home, "go home", "home", "home screen", "go to home screen")
        all(Action.Back, "go back", "back")
        all(Action.Swipe("up"), "scroll down", "swipe up", "down")
        all(Action.Swipe("down"), "scroll up", "swipe down", "up")
        all(Action.Control("recents"), "recent apps", "show recent apps", "recents")
        all(Action.Control("notifications"), "notifications", "show notifications", "open notifications")
        all(Action.Control("quick settings"), "quick settings", "show quick settings")
        all(Action.Control("screenshot"), "screenshot", "take a screenshot")
        all(Action.Control("lock"), "lock", "lock the phone", "lock my phone", "lock the screen")
        for (w in listOf("torch", "flashlight")) {
            all(Action.Control("torch on"), "$w on", "turn on $w", "turn on the $w", "turn the $w on", "switch on the $w", "$w")
            all(Action.Control("torch off"), "$w off", "turn off $w", "turn off the $w", "turn the $w off", "switch off the $w", "kill the $w")
        }
        all(Action.Pinch(-1, -1, true), "zoom in", "pinch out")
        all(Action.Pinch(-1, -1, false), "zoom out", "pinch in")
        all(Action.Control("volume up"), "volume up", "turn it up", "louder")
        all(Action.Control("volume down"), "volume down", "turn it down", "quieter")
        all(Action.Control("mute"), "mute"); all(Action.Control("unmute"), "unmute")
        all(Action.Control("play pause"), "play", "pause", "resume", "play pause")
        all(Action.Control("next"), "next song", "next track", "skip this song")
        all(Action.Control("previous"), "previous song", "previous track")
    }

    /** Google's own page for it. */
    fun page(query: String) = Action.View("https://www.google.com/search?q=${enc(query)}")
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** [isApp] says whether a name is exactly an installed app, so guesses are always left to the model. */
    fun match(task: String, isApp: (String) -> Boolean): Match? {
        val t = task.trim().trimEnd('.', '!', '?').trim()
        PHRASES[t.lowercase()]?.let { return Match(it, false) }
        Volumes.match(t.removePrefix("please "))?.let { return Match(it, false) }
        // Anything with a second instruction in it goes to the model.
        fun single(r: Regex) = r.find(t.removePrefix("please "))?.groupValues?.get(1)?.takeIf { !THEN.containsMatchIn(it) }
        single(WEB)?.takeIf { !isApp(t) }?.let { return Match(Action.Web(it, true), false) }
        single(SHOW)?.takeIf { !OWN.containsMatchIn(it) }?.let { return Match(Action.Web("Pictures of $it", true, true), false) }
        single(CHROME)?.let { return Match(page(it), false) }
        single(TUBE)?.let { return Match(Action.View("https://www.youtube.com/results?search_query=${enc(it)}"), false) }
        // Spotify may only show what it found, so somebody has to look and tap it.
        single(SONG)?.let { return Match(Action.Use("spotify", "play", org.json.JSONObject().put("what", it).toString()), true) }
        single(MAPS)?.let { return Match(Action.View("https://www.google.com/maps/dir/?api=1&destination=${enc(it)}"), false) }
        PAGE.find(t)?.let { m ->
            val explicit = m.groupValues[1].isNotEmpty() || m.groupValues[3].isNotEmpty()
            PAGES[m.groupValues[2].lowercase()]?.takeIf { explicit }?.let { return Match(Action.SystemPage(it), false) }
        }
        // The number is filled in; pressing call is a step of its own, with its own question.
        CALL.find(t)?.let { return Match(Action.View("tel:${it.groupValues[1].filter { c -> c.isDigit() || c == '+' }}"), true) }
        TIMER.find(COUNT.fold(t) { s, (word, n) -> s.replace(word, n) })?.let { m ->
            val n = (m.groupValues[1] + m.groupValues[3]).toInt()
            val unit = (m.groupValues[2] + m.groupValues[4]).lowercase()
            val seconds = n * when (unit) { "second" -> 1; "minute" -> 60; else -> 3600 }
            if (seconds in 1..86_400) return Match(Action.Timer(seconds), false)
        }
        ALARM.find(t)?.let { m ->
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].ifEmpty { "0" }.toInt()
            if (h in 1..12 && min < 60) return Match(Action.Alarm(h % 12 + if (m.groupValues[3].equals("pm", true)) 12 else 0, min), false)
        }
        val target = OPEN.find(t)?.groupValues?.get(1) ?: return null
        fun app(name: String) = listOf(name, name.replace(Regex(" app$", I), "")).firstOrNull(isApp)
        app(target)?.let { return Match(Action.OpenApp(it), false) }
        val split = THEN.find(target) ?: return null
        return app(target.substring(0, split.range.first))?.let { Match(Action.OpenApp(it), true) }
    }
}
