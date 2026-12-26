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
    }

    private val WHOLE = setOf("my files")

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
