package com.stillm8.openphone

import kotlin.math.roundToInt

/** How people talk about how loud something is. */
object Volumes {
    private val I = RegexOption.IGNORE_CASE
    val ALL = listOf("media", "ring", "notification", "alarm", "call")
    private const val KINDS = "(?:(media|music|video|sound|ring|ringer|ringtone|notifications?|alarms?|calls?|all) )?"
    private const val SET = "^(?:(?:set|turn|put|change|make) )?(?:the |my )?${KINDS}volume (?:(?:up |down )?to |at )?(?:(\\d{1,3}) ?(?:%|percent)?|(max|maximum|full|half|zero|min|minimum))$"
    private val LEVEL = Regex(SET, I)
    private val AFTER = Regex("^(?:turn |bring )?(?:the |my )?${KINDS}volume (up|down)(?: by (\\d{1,3}) ?(?:%|percent)?)?$", I)
    private val BEFORE = Regex("^(turn up|increase|raise|turn down|decrease|reduce|lower) (?:the |my )?${KINDS}volume(?: by (\\d{1,3}) ?(?:%|percent)?)?$", I)
    private val ASKS = Regex("^(?:what(?:[\u2019']?s| is)|how (?:loud|high) is) (?:the |my )?${KINDS}volume(?: level)?(?: now| right now| at| set to)?$", I)

    /** The name used here for what people call it. Null when it is something else. */
    fun kind(word: String): String? = when (word.lowercase().trimEnd('s')) {
        "", "media", "music", "video", "sound" -> "media"
        "ring", "ringer", "ringtone" -> "ring"
        "notification" -> "notification"
        "alarm" -> "alarm"
        "call" -> "call"
        "all" -> "all"
        else -> null
    }

    fun match(t: String): Action? {
        LEVEL.find(t)?.let { m ->
            val level = m.groupValues[2].toIntOrNull() ?: when (m.groupValues[3].lowercase()) { "half" -> 50; "zero", "min", "minimum" -> 0; else -> 100 }
            return if (level > 100) null else Action.Volume(level, kind(m.groupValues[1])!!)
        }
        fun by(of: String, up: Boolean, n: String) = if (of.isEmpty() && n.isEmpty()) Action.Control(if (up) "volume up" else "volume down")
            else Action.Volume(null, kind(of)!!, (n.toIntOrNull() ?: 15).coerceAtMost(100) * if (up) 1 else -1)
        AFTER.find(t)?.let { m -> return by(m.groupValues[1], m.groupValues[2].equals("up", true), m.groupValues[3]) }
        BEFORE.find(t)?.let { m -> return by(m.groupValues[2], m.groupValues[1].lowercase() in setOf("turn up", "increase", "raise"), m.groupValues[3]) }
        return null
    }

    /** What the user wants to know the volume of, or null. */
    fun asked(task: String): String? = ASKS.find(task.trim().trimEnd('?', '.', '!').trim())?.let { m -> if (m.groupValues[1].isEmpty()) "all" else kind(m.groupValues[1]) }

    /** The step on the phone's own scale. Anything above 0 stays heard. */
    fun step(level: Int, least: Int, most: Int) = (level / 100f * most).roundToInt().coerceIn(if (level > 0) maxOf(1, least) else least, most)
    fun share(step: Int, most: Int) = if (most <= 0) 0 else (step * 100f / most).roundToInt()
}
