package com.stillm8.openphone

/** Commands the phone can carry out by itself, without waiting for a model. */
object Instant {
    /** [rest] is true when the task continues after this action, so the model takes over from there. */
    data class Match(val action: Action, val rest: Boolean)

    private val OPEN = Regex("^(?:please )?(?:open|launch|start) (?:up )?(?:the )?(.+)$", RegexOption.IGNORE_CASE)
    private val THEN = Regex(",? (?:and then|and|then) |, ", RegexOption.IGNORE_CASE)

    /** [isApp] says whether a name is exactly an installed app, so guesses are always left to the model. */
    fun match(task: String, isApp: (String) -> Boolean): Match? {
        val t = task.trim().trimEnd('.', '!', '?').trim()
        when (t.lowercase()) {
            "go home", "home", "home screen", "go to home screen" -> return Match(Action.Home, false)
            "go back", "back" -> return Match(Action.Back, false)
            "scroll down", "swipe up" -> return Match(Action.Swipe("up"), false)
            "scroll up", "swipe down" -> return Match(Action.Swipe("down"), false)
        }
        val target = OPEN.find(t)?.groupValues?.get(1) ?: return null
        fun app(name: String) = listOf(name, name.replace(Regex(" app$", RegexOption.IGNORE_CASE), "")).firstOrNull(isApp)
        app(target)?.let { return Match(Action.OpenApp(it), false) }
        val split = THEN.find(target) ?: return null
        return app(target.substring(0, split.range.first))?.let { Match(Action.OpenApp(it), true) }
    }
}
