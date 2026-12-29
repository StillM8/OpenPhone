package com.stillm8.openphone

import org.json.JSONArray
import org.json.JSONObject

/** A finished task: what was asked, how it ended, the steps taken, and what was written down on the way. */
data class Past(val at: Long, val task: String, val result: String, val did: List<String> = emptyList(), val found: List<String> = emptyList(),
    /** How long it took, how often the AI was asked, and what the whole phone used meanwhile in mAh, or 0 when that isn't known. */
    val seconds: Int = 0, val turns: Int = 0, val used: Int = 0) {
    /** What it took, or an empty text for tasks from before this was counted. */
    fun effort() = if (seconds <= 0) "" else (if (seconds < 60) "$seconds s" else "${seconds / 60} min ${seconds % 60} s") + ", " +
        (if (turns == 0) "without the AI" else if (turns == 1) "asked the AI once" else "asked the AI $turns times") + (if (used > 0) ", phone used about $used mAh" else "")

    /** The answer once more, for the user to read. */
    fun again(now: Long) = "$task, ${ago(at, now)}\n$result" + if (found.isEmpty()) "" else "\n" + found.joinToString("\n") { "• $it" }

    companion object {
        const val MAX = 20
        private val I = RegexOption.IGNORE_CASE
        private val LAST = Regex("^(?:what(?: was|'s|’s| is) (?:the |your )?last (?:thing|task)(?: (?:that )?(?:you|it) did)?|what did (?:you|it) (?:just |last )?do(?: last| just now)?|" +
            "what did (?:you|it) (?:find|say)(?: again)?|show (?:me )?(?:the |your )?last (?:result|answer|task)(?: again)?|show (?:me )?(?:that|it) again)$", I)
        private val HAVE = Regex("^(?:is (?:the )?(.+?)(?: app)? (?:installed|on (?:my|this|the) phone)|do i have (?:the )?(.+?)(?: app)?(?: installed| on (?:my|this) phone))$", I)

        private val STOP = Regex("^(?:(?:hey|hi|ok|okay)[ ,]+\\S+[ ,]+)?(?:please )?(?:stop|cancel|abort|never ?mind|forget it)(?: (?:it|that|this|now|please|the task|right now))*$", I)

        private fun plain(task: String) = task.trim().trimEnd('.', '!', '?').trim()

        /** Only plain questions about the last task. "Show me the last message" is for the AI. */
        fun asksLast(task: String) = LAST.matches(plain(task))

        private val UNSURE = Regex("\\b(?:no (?:answer|response|reply|result|results|information|sign)|nothing|not (?:find|found|see|visible|shown|available|there|clear|yet|load|loaded|respond|able)|could ?n['’]t|could not|can['’]?t|cannot|did ?n['’]t|did not|does ?n['’]t|unable|failed|still)\\b", I)

        /** An ending that says something wasn't there, which is worth a second look when the page was still loading. */
        fun unsure(summary: String) = UNSURE.containsMatchIn(summary)

        /** Said while it works, or as the answer to a question. "Stop the music" is something to do. */
        fun stops(words: String) = STOP.matches(plain(words))

        /** Notes that [new] replaces, because it says the same about how things stand by now, with other numbers. */
        fun outdated(old: Collection<String>, new: String): List<String> {
            fun plain(s: String) = Skill.words(s).filter { w -> w.none(Char::isDigit) }.toSet()
            val n = plain(new).ifEmpty { return emptyList() }
            return old.filter { val o = plain(it); o.isNotEmpty() && (o intersect n).size >= 0.6f * (o union n).size }
        }

        /** The app somebody wants to know about, or null. */
        fun asksApp(task: String) = HAVE.find(plain(task))?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }

        fun ago(at: Long, now: Long): String {
            val m = (now - at) / 60_000
            fun of(n: Long, unit: String) = "$n $unit${if (n == 1L) "" else "s"} ago"
            return if (m < 1) "just now" else if (m < 60) of(m, "minute") else if (m < 48 * 60) of(m / 60, "hour") else of(m / 1440, "day")
        }

        fun encode(list: List<Past>) = JSONArray(list.takeLast(MAX).map {
            JSONObject().put("at", it.at).put("task", it.task).put("result", it.result).put("did", JSONArray(it.did)).put("found", JSONArray(it.found)).put("seconds", it.seconds).put("turns", it.turns).put("used", it.used)
        }).toString()

        fun decode(s: String): List<Past> = runCatching {
            fun list(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map(a::getString)
            JSONArray(s).let { a -> (0 until a.length()).map(a::getJSONObject).map { Past(it.getLong("at"), it.getString("task"), it.getString("result"), list(it.optJSONArray("did")), list(it.optJSONArray("found")), it.optInt("seconds"), it.optInt("turns"), it.optInt("used")) } }
        }.getOrDefault(emptyList())
    }
}
