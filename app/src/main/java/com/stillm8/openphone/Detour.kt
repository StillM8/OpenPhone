package com.stillm8.openphone

/**
 * The button on headphones asks for a "voice command", and on many phones the Google app gets that request, whoever the assistant is. It then sees
 * that it isn't the assistant and opens the settings page to choose one. This tells that page from one the user went to: nobody was in the
 * settings or in another assistant just before.
 */
class Detour {
    private class Place(val pkg: String, val since: Long)
    private val seen = ArrayDeque<Place>()

    /** Something came to the front. */
    fun on(pkg: String, now: Long) {
        if (seen.lastOrNull()?.pkg == pkg) return
        seen.addLast(Place(pkg, now))
        if (seen.size > 8) seen.removeFirst()
    }

    /** Whether the page in [pkg] came up without anybody going there. [assistants] are the apps that can be one. */
    fun uninvited(pkg: String, now: Long, assistants: Set<String>): Boolean {
        var until = now
        for (p in seen.reversed()) {
            if (p.pkg == pkg && until == now) { until = p.since; if (now - p.since > FLASH) return false; continue }
            // The other assistant was only there for a moment, to pass it on.
            if (p.pkg in assistants && until - p.since < FLASH) { until = p.since; continue }
            return p.pkg !in assistants && !settings(p.pkg)
        }
        return false
    }

    companion object {
        const val FLASH = 2500L
        fun settings(pkg: String) = pkg == "com.android.settings" || pkg.endsWith("permissioncontroller") || pkg.startsWith("com.miui.security")

        /** Whether [name] is Android's page to choose the assistant, which is [here] on this phone. For NAMED, any default app, so what is on it has to tell. */
        fun page(pkg: String, name: String, here: Set<String> = emptySet()): Page = when {
            !settings(pkg) -> Page.NONE
            name in here -> if (name.contains("Assist") || name.contains("VoiceInput")) Page.SURE else Page.NAMED
            name.contains("ManageAssist") || name.contains("VoiceInput") || name.contains("DefaultAssist") -> Page.SURE
            name.contains("DefaultApp") -> Page.NAMED
            else -> Page.NONE
        }
    }
    enum class Page { NONE, NAMED, SURE }
}
