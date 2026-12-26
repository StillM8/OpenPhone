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
