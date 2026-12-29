package com.stillm8.openphone

import java.net.URI

/** Decides what needs the user's approval. The model can raise risk but never lower it. */
object Policy {
    /** GO runs at once, SOON runs after a short countdown the user can stop, ASK waits for a yes. */
    enum class Level { GO, SOON, ASK }

    private val I = RegexOption.IGNORE_CASE

    /** Costs money, can't be undone, or opens the phone to others: always a question, whoever asked for it. */
    private val COSTLY = Regex(
        "\\b(pay|buy|purchase|order|checkout|check out|transfer|withdraw|donate|subscribe|delete|remove|erase|reset|clear (all|data|chat)|" +
            "uninstall|install|allow|grant|sign ?out|log ?out|block|unfriend|confirm|agree|accept|submit)\\b", I,
    )

    /** Reaches other people. */
    private val SENDS = Regex("\\b(send|post|publish|share|reply|comment|call|dial|tweet)\\b", I)

    private val HARMLESS = Regex("\\b(cookies?|don.?t allow|deny|not now|order (history|details)|call (history|log))\\b", I)

    /** The user's own words asking for something to go out, in English and in Urdu as people type it. */
    private val WANTS_SEND = Regex(
        "\\b(send|publish|share|reply|dial|tweet|forward|invite|" +
            // The same word can be a thing instead of a request: "my last message", "open WhatsApp".
            "(?<!\\b(my|the|an?|this|that|last|latest|new|unread|missed|his|her|their|from|open|in|on|any|every|all|to) )" +
            "(post|comment|call|ring|message|msg|text|whatsapp|e-?mail|mail) (?!from\\b|history\\b|log\\b|size\\b|app\\b|and\\b|settings\\b|business\\b)\\S+|" +
            "(tell|ask|let|remind) (?!me\\b)\\w+|bhej\\w*|call kar\\w*|bata ?do)\\b|بھیج|کال|میسج|پیغام", I,
    )
    private val WANTS_CHANGE = Regex(
        "\\b(turn|switch|enable|disable|toggle|activate|deactivate|change|set|on kar\\w*|off kar\\w*|band kar\\w*|chalu)\\b|آن کر|بند کر", I,
    )

    /** Switches that weaken the phone, even when the user asked for them. */
    private val SENSITIVE = Regex("accessib|permission|unknown|debug|developer|\\bpass(word|code)|screen lock|admin|protect|factory|find my|backup|security|usb", I)

    /** Where phone settings live, including Xiaomi's separate security and battery apps. */
    private val SYSTEM_APPS = Regex("settings|^com\\.(android|miui|xiaomi)\\.")

    /** Splits names like url_bar and searchInput into words. */
    fun words(name: String) = name.replace('_', ' ').replace(Regex("([a-z])([A-Z])"), "$1 $2")

    private val SEARCH = Regex("\\b(search|find|url|web address)\\b", RegexOption.IGNORE_CASE)

    /** Password managers and authenticator apps are never operated or sent to the model. */
    private val SECRET_APPS = Regex("bitwarden|lastpass|1password|onepassword|keepass|dashlane|enpass|authenticator|authy|proton\\.android\\.pass")

    /** Banking, payment and trading apps: every action is confirmed. */
    private val MONEY_APPS = Regex("bank|wallet|paisa|jazzcash|mobilinkcustomer|telenor\\.phoenix|easypaisa|sadapay|nayapay|paypal|payoneer|binance|transferwise|crypto|trading|finance")

    fun blockedApp(pkg: String) = SECRET_APPS.containsMatchIn(pkg.lowercase())
    fun moneyApp(pkg: String) = MONEY_APPS.containsMatchIn(pkg.lowercase())

    /** A chat row or an article can mention paying without being a button for it, so only short or verb-first text counts. */
    private fun says(r: Regex, label: String): Boolean {
        if (HARMLESS.containsMatchIn(label)) return false
        val words = label.trim().split(Regex("\\s+"))
        return r.containsMatchIn((if (words.size <= 5) words else words.take(2)).joinToString(" "))
    }

    /**
     * [said] is what the user asked for in their own words; nothing on screen and nothing the model writes can stand in for it.
     * [hint] is the control's ID and hint, [title] the top of the screen, [drafted] true once something was typed outside a search.
     */
    fun level(
        step: Step, label: String?, askEveryTime: Boolean, pkg: String = "", kind: String? = null,
        said: String = "", hint: String = "", title: String = "", drafted: Boolean = false,
    ): Level {
        val a = step.action
        if (a is Action.Done || a is Action.Point || a is Action.Wait || a is Action.Look || a is Action.Ask || a is Action.Own || a is Action.Review ||
            a is Action.Remember || a is Action.Forget || a is Action.Recall || a is Action.Search || a is Action.Web || a is Action.Keep || a is Action.Write) return Level.GO
        if (askEveryTime || a is Action.Use) return Level.ASK
        // Opening, going back and going home change nothing by themselves.
        if (a is Action.OpenApp || a == Action.Back || a == Action.Home) return if (step.risky) Level.ASK else Level.GO
        if (moneyApp(pkg)) return Level.ASK
        val send = if (WANTS_SEND.containsMatchIn(said)) Level.SOON else Level.ASK
        val name = label.orEmpty()
        if (step.risky) return if (says(COSTLY, name) || says(COSTLY, hint) || COSTLY.containsMatchIn(step.reason)) Level.ASK
            else if (says(SENDS, name) || says(SENDS, hint) || SENDS.containsMatchIn(step.reason)) send
            else if (kind?.startsWith("switch") == true) change(said, name, title) else Level.ASK
        // Enter can send a message, so only searching goes through at once.
        if (a == Action.Enter) return if (SEARCH.containsMatchIn(hint)) Level.GO else send
        // Sliding can pay or order as well.
        if (a is Action.Drag || a is Action.Carry) return if (says(COSTLY, name)) Level.ASK else if (says(SENDS, name)) send else Level.GO
        if (a !is Action.Tap && a !is Action.Taps) return Level.GO
        if (kind == "input") return Level.GO
        if (says(COSTLY, name) || says(COSTLY, hint)) return Level.ASK
        if (says(SENDS, name) || says(SENDS, hint)) return send
        if (SYSTEM_APPS.containsMatchIn(pkg) && kind?.startsWith("switch") == true) return change(said, name, title)
        // An icon without a name is usually harmless, but next to something just written it may be the send button.
        if (name.isBlank() && drafted) return send
        return Level.GO
    }

    /** The user's own words asking for something to be made or changed. */
    private val WANTS_MAKE = Regex(
        "\\b(create|add|make|write|draft|schedule|book|set|update|edit|change|move|mark|label|archive|star|save|put|upload|rename|assign|close|reopen|merge|remind|invite|" +
            "plan|start|turn|fix|bana\\w*|likh\\w*|daal\\w*|lag[ao]\\w*|kar ?do)\\b|بنا|لکھ", I,
    )

    /**
     * For a tool of a connected service. Looking is free. A change is asked about, also when the service calls it harmless, unless the user's own words
     * ask for one and the service itself asks before others notice anything, as Google does. What was read there can't bring a change about by itself.
     */
    fun use(tool: com.stillm8.links.Tool, asksItself: Boolean, askEveryTime: Boolean, said: String): Level {
        val name = words("${tool.name} ${tool.title}")
        if (tool.reads && !DESTROYS.containsMatchIn(name)) return Level.GO
        if (askEveryTime || tool.destroys || COSTLY.containsMatchIn(name)) return Level.ASK
        return if (asksItself && (WANTS_MAKE.containsMatchIn(said) || WANTS_SEND.containsMatchIn(said))) Level.GO else Level.ASK
    }
    private val DESTROYS = Regex("\\b(delete|remove|erase|trash|send|pay|transfer|refund)\\b", I)

    private fun change(said: String, label: String, title: String) =
        if (WANTS_CHANGE.containsMatchIn(said) && !SENSITIVE.containsMatchIn("$label $title")) Level.GO else Level.ASK

    fun isSearch(hint: String) = SEARCH.containsMatchIn(hint)

    /**
     * Is this still the element the user approved? Counters and clocks may tick while the question is
     * open, but anything risky must match exactly so an amount or number can never change unnoticed.
     */
    fun sameLabel(before: String, now: String, risky: Boolean): Boolean {
        if (before == now) return true
        if (risky || listOf(before, now).any { COSTLY.containsMatchIn(it) || SENDS.containsMatchIn(it) }) return false
        val digits = Regex("[0-9]+")
        return before.replace(digits, "#") == now.replace(digits, "#")
    }

    /** HTTPS anywhere; plain HTTP only for this phone or a private network (local models). */
    fun endpointAllowed(url: String): Boolean {
        val u = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        val host = u.host ?: return false
        if (u.userInfo != null) return false
        if (u.scheme == "https") return true
        if (u.scheme != "http") return false
        if (host == "localhost") return true
        val p = host.split('.').map { it.toIntOrNull() ?: return false }
        if (p.size != 4 || p.any { it !in 0..255 }) return false
        return p[0] == 10 || p[0] == 127 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31)
    }
}
