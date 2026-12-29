package com.stillm8.openphone

/** What OpenPhone knows about its own app. It can open its pages for the user, but never presses anything there, so no task can loosen the guard rails. */
object Own {
    /** What people call a page, and its name in [MainActivity]. */
    val PAGES = linkedMapOf(
        "home" to "HOME", "skills" to "SKILLS", "connections" to "LINKS", "memory" to "MEMORY", "history" to "PAST", "safety" to "ASK", "voice" to "VOICE", "ways to open" to "WAYS",
        "notch" to "NOTCH", "motion" to "MOTION", "ai" to "AI", "access" to "PERMISSIONS", "report" to "REPORT",
    )
    private val I = RegexOption.IGNORE_CASE
    private val OPEN = Regex("^(?:please )?(?:open|launch|show(?: me)?|go to) (?:the |your )?open ?phone(?:(?:'|’)s)?(?: app)?(?: (?:and|then) (?:open|show(?: me)?|go to))?(?: (?:the |its |your )?(.+?))?(?: page| settings)?$", I)

    fun isMe(name: String) = name.trim().removeSuffix(" app").replace(" ", "").equals("openphone", true)

    /** The page to open, when that is all that was asked for, or null. */
    fun asked(task: String): String? {
        val m = OPEN.find(task.trim().trimEnd('.', '!', '?').trim()) ?: return null
        val page = m.groupValues[1].lowercase()
        return if (page.isEmpty() || page == "settings" || page == "page") "home" else page.takeIf { it in PAGES }
    }

    fun about(version: String, skills: Int, notes: Int) = """You are yourself an app on this phone: OpenPhone, version $version. When the user says "OpenPhone", "your app", "your skills" or "its skills", that is
you, so answer from what you know and never look for it on the web or in other apps. Your pages open with own {page}: ${PAGES.keys.joinToString(", ")}.
You can show them but not press anything on them; the user does that. You have $skills skills and $notes notes.
On the connections page the user can connect Google (mail, calendar, files), GitHub and Spotify, for you to use without opening their apps, and ask us to add others. A skill is a name, when to use it, steps, tips and often
a script; recall shows you all of it. Skills, notes, memory and history are kept encrypted in the app's private storage, not as files the user could open. The
skills page shows the skills and lets the user look at them and delete them.
"""
}
