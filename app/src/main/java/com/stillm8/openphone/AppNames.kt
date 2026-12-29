package com.stillm8.openphone

/** Matches what people and models call an app with the name on this phone. */
object AppNames {
    private fun squash(s: String) = s.lowercase().filter(Char::isLetterOrDigit)
    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 }.toSet()

    /** Plain words that mean whichever app the user chose for that job, and not one that happens to have that name. */
    enum class Job(vararg val words: String) {
        PHONE("phone", "dialer", "dialler", "dial pad", "phone dialer", "calls"),
        MESSAGES("messages", "message", "messaging", "sms", "texts", "text messages"),
        BROWSER("browser", "web browser", "internet browser", "internet", "web"),
        CAMERA("camera", "cam"),
        GALLERY("gallery", "photos", "photo", "album", "albums", "pictures", "pics", "photo gallery", "photo album", "images"),
        EMAIL("email", "e-mail", "mail", "emails", "inbox"),
        CALENDAR("calendar", "agenda", "schedule"),
        CONTACTS("contacts", "contact", "address book", "people", "phone book", "phonebook"),
        MUSIC("music", "music player", "songs"),
        MAPS("maps", "map", "navigation"),
        CLOCK("clock", "alarm", "alarms", "alarm clock"),
        CALCULATOR("calculator", "calc"),
        FILES("files", "file manager", "my files", "file explorer", "file browser", "downloads"),
        STORE("app store", "store", "play store", "appstore"),
        ASSISTANT("assistant", "assistant app", "digital assistant", "voice assistant"),
        HOME("home screen", "launcher", "home"),
        KEYBOARD("keyboard", "input method"),
        ;
        /** Has no icon of its own to open. */
        val hidden get() = this == ASSISTANT || this == HOME || this == KEYBOARD
    }

    private val WHOLE = setOf("my files")

    private val DEFAULTS = Regex("^(?:what(?:['’]?s| is| are)|which(?: is| are)?|show(?: me)?|list|tell me)? ?(?:all )?(?:my |the )?(?:phone['’]s )?default apps?(?: (?:on|for) (?:my|this|the) phone)?$", RegexOption.IGNORE_CASE)
    private val DEFAULT = Regex("^(?:what(?:['’]?s| is)|which(?: app)?(?: is)?|tell me) (?:my |the )?default (.+?)$", RegexOption.IGNORE_CASE)

    /** The kinds of app that a question is about, such as "what's my default browser". Null when it is about something else. */
    fun asked(task: String): List<Job>? {
        val t = task.trim().trimEnd('.', '!', '?').trim()
        if (DEFAULTS.matches(t)) return Job.entries
        return DEFAULT.find(t)?.groupValues?.get(1)?.removeSuffix(" app")?.let(::job)?.let(::listOf)
    }

    fun job(name: String): Job? {
        val plain = name.lowercase().trim().let { if (it in WHOLE) it else it.replace(Regex("^(?:the |my )?(?:default )?"), "") }.replace(Regex(" app(?:lication)?$"), "")
        return Job.entries.firstOrNull { plain in it.words }
    }

    /** Only a clear match, so a message never goes out from the wrong app. */
    fun find(name: String, installed: List<String>): String? {
        val want = squash(name).ifEmpty { return null }
        return installed.firstOrNull { it.equals(name, true) }
            ?: installed.firstOrNull { squash(it) == want }
            ?: installed.firstOrNull { it.contains(name, true) }
    }

    /** Names worth trying instead: one shared word, or a small slip of the ear. */
    fun similar(name: String, installed: List<String>): List<String> {
        val want = squash(name); val parts = words(name)
        return installed.distinct().filter { app ->
            words(app).any { it in parts } || (want.length >= 4 && distance(squash(app), want) <= 2)
        }.take(5)
    }

    fun distance(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val next = IntArray(b.length + 1); next[0] = i
            for (j in 1..b.length) next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            row = next
        }
        return row[b.length]
    }
}
