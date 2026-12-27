package com.stillm8.openphone

/** What each setting does to the battery. Android doesn't tell an app what it uses, so these are judged by how each part works. */
object Cost {
    enum class Level(val title: String) { NONE("Hardly any"), LITTLE("A little"), MORE("More") }
    data class Item(val title: String, val level: Level, val why: String, val page: String)

    fun of(c: Config) = of(c.name, c.wake, c.listens, c.oneBreath, c.learns, c.studies, c.sendScreenshots)

    fun of(name: String, wake: Boolean, listens: Config.Listens, oneBreath: Boolean, learns: Boolean, studies: Config.Studies, pictures: Boolean) = listOf(
        if (!wake) Item("“Hey $name”", Level.NONE, "Off, so the microphone only opens for you or for a question", "VOICE")
        else if (listens == Config.Listens.ALWAYS) Item("“Hey $name”", Level.MORE, "The microphone is on whenever the screen is", "VOICE")
        else Item("“Hey $name”", Level.LITTLE, if (listens == Config.Listens.UNLOCK) "The microphone is on for a moment after you unlock" else "The microphone is on while you are on your home screen", "VOICE"),
        if (wake && oneBreath) Item("Say it all in one go", Level.LITTLE, "The phone writes down your words itself, only while you talk", "VOICE")
        else Item("Say it all in one go", Level.NONE, "Off", "VOICE"),
        when {
            !learns -> Item("Learning", Level.NONE, "Off", "SKILLS")
            studies == Config.Studies.DONE -> Item("Learning", Level.LITTLE, "Asks your AI once more after a task with something new in it", "SKILLS")
            studies == Config.Studies.CHARGING -> Item("Learning", Level.NONE, "Waits until your phone charges", "SKILLS")
            else -> Item("Learning", Level.NONE, "Waits until you press Learn now", "SKILLS")
        },
        if (pictures) Item("Pictures for your AI", Level.LITTLE, "More to send, when text isn’t enough or a new script is checked", "ASK")
        else Item("Pictures for your AI", Level.NONE, "Off", "ASK"),
        Item("Bubble, notch and notification", Level.NONE, "They only wait to be tapped", "WAYS"),
    )

    /** What to say after a setting was changed, or null when it makes no difference. */
    fun change(before: List<Item>, now: List<Item>): String? {
        val (old, new) = before.zip(now).firstOrNull { (a, b) -> a.level != b.level } ?: return null
        return "Uses ${if (new.level > old.level) "more" else "less"} battery. ${new.title}: ${new.why.replaceFirstChar(Char::lowercase)}"
    }
}
