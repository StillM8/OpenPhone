package com.stillm8.openphone

import java.net.URI

/** Decides what needs the user's approval. The model can raise risk but never lower it. */
object Policy {
    private val RISKY = Regex(
        "\\b(send|post|publish|share|pay|buy|purchase|order|checkout|transfer|delete|remove|erase|reset|" +
            "uninstall|install|allow|grant|accept|agree|confirm|submit|call|dial|sign ?out|log ?out|block|unfriend)\\b",
        RegexOption.IGNORE_CASE,
    )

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

    fun needsApproval(step: Step, label: String?, askEveryTime: Boolean, pkg: String = "", kind: String? = null): Boolean {
        val a = step.action
        if (a is Action.Done || a is Action.Point || a is Action.Wait || a is Action.Look) return false
        if (askEveryTime || step.risky) return true
        // Opening, going back and going home change nothing by themselves.
        if (a is Action.OpenApp || a == Action.Back || a == Action.Home) return false
        if (moneyApp(pkg)) return true
        // Enter can send a message, so only searching goes through without asking.
        if (a == Action.Enter) return label == null || !SEARCH.containsMatchIn(label)
        if (a !is Action.Tap) return false
        // Flipping a system setting is a change the user should see first.
        if (SYSTEM_APPS.containsMatchIn(pkg) && kind?.startsWith("switch") == true) return true
        if (kind == "input") return false
        // A tap with no readable label (coordinates, icon-only) cannot be judged, so ask.
        return label.isNullOrBlank() || RISKY.containsMatchIn(label)
    }

    /**
     * Is this still the element the user approved? Counters and clocks may tick while the question is
     * open, but anything risky must match exactly so an amount or number can never change unnoticed.
     */
    fun sameLabel(before: String, now: String, risky: Boolean): Boolean {
        if (before == now) return true
        if (risky || RISKY.containsMatchIn(before) || RISKY.containsMatchIn(now)) return false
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
