package com.stillm8.openphone

import org.json.JSONArray
import org.json.JSONObject

/**
 * A finished task that may have something in it to learn from. It is written down right away, and looked at when the user wants that to
 * happen: see [Config.studies]. [inUse] are the skills it went by, [ok] whether it got there. Pictures are never written down, so they
 * are gone when Android ends the app before that.
 */
data class Lesson(
    val task: String, val result: String, val ok: Boolean, val did: List<String>, val found: List<String>, val app: String, val wanted: String = "",
    val inUse: List<String> = emptyList(), val scripts: List<Ran> = emptyList(), val game: Boolean = false, val at: Long = 0,
) {
    private fun key() = task.trim().lowercase() + ok

    companion object {
        const val MAX = 15

        /** The newest of the same task counts, and the oldest go when there are too many. */
        fun add(all: List<Lesson>, l: Lesson) = (all.filterNot { it.key() == l.key() } + l).takeLast(MAX)

        private const val PAUSE = 45 * 60_000L

        /**
         * The commands that belong together: back from the last one, until there was a long pause. Only what came after the last look back,
         * unless there is nothing new.
         */
        fun together(all: List<Lesson>, reviewed: Long): List<Lesson> {
            val sorted = all.sortedBy { it.at }
            val run = ArrayDeque<Lesson>()
            for (l in sorted.reversed()) { if (run.isNotEmpty() && run.first().at - l.at > PAUSE) break; run.addFirst(l) }
            return run.filter { it.at > reviewed }.ifEmpty { run }
        }

        /** Which of [n] pictures to show when only [max] fit: spread out, always with the last. */
        fun spread(n: Int, max: Int): List<Int> = if (n <= max) (0 until n).toList() else (1..max).map { it * n / max - 1 }

        fun encode(all: List<Lesson>) = JSONArray(all.map { l ->
            JSONObject().put("task", l.task).put("result", l.result).put("ok", l.ok).put("did", JSONArray(l.did)).put("found", JSONArray(l.found)).put("app", l.app).put("wanted", l.wanted)
                .put("inUse", JSONArray(l.inUse)).put("game", l.game).put("at", l.at)
                .put("scripts", JSONArray(l.scripts.map { JSONObject().put("name", it.name).put("code", it.code).put("args", it.args).put("ok", it.ok).put("result", it.result) }))
        }).toString()

        fun decode(s: String): List<Lesson> = runCatching {
            fun list(a: JSONArray) = (0 until a.length()).map(a::getString)
            JSONArray(s).let { a -> (0 until a.length()).map(a::getJSONObject) }.map { o ->
                Lesson(o.getString("task"), o.getString("result"), o.getBoolean("ok"), list(o.getJSONArray("did")), list(o.getJSONArray("found")), o.getString("app"), o.getString("wanted"),
                    list(o.getJSONArray("inUse")), o.getJSONArray("scripts").let { a -> (0 until a.length()).map(a::getJSONObject) }.map { Ran(it.getString("name"), it.getString("code"), it.getString("args"), it.getBoolean("ok"), it.getString("result")) },
                    o.getBoolean("game"), o.getLong("at"))
            }
        }.getOrDefault(emptyList())
    }
}
