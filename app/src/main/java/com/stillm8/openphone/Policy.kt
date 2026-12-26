package com.stillm8.openphone

import java.net.URI

/** Decides what needs the user's approval. The model can raise risk but never lower it. */
object Policy {
    private val RISKY = Regex(
        "\\b(send|post|publish|share|pay|buy|purchase|order|checkout|transfer|delete|remove|erase|reset|" +
            "uninstall|install|allow|grant|accept|agree|confirm|submit|call|dial|sign ?out|log ?out|block|unfriend)\\b",
        RegexOption.IGNORE_CASE,
    )

    fun needsApproval(step: Step, label: String?, askEveryTime: Boolean): Boolean {
        val a = step.action
        if (a is Action.Done || a is Action.Point || a is Action.Wait) return false
        if (askEveryTime || step.risky) return true
        return when (a) {
            // A tap with no readable label (coordinates, icon-only) cannot be judged, so ask.
            is Action.Tap -> label.isNullOrBlank() || RISKY.containsMatchIn(label)
            is Action.Type -> true
            else -> false
        }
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
