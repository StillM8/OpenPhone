package com.stillm8.openphone

import org.json.JSONArray
import org.json.JSONObject

/**
 * Something the AI chose to write down for itself: how an app works, which gesture something needs, or a script that worked. [about] is the
 * app or subject it belongs to. The AI only sees the titles that fit the app in front, and looks up the rest when it needs it.
 */
data class Note(val about: String, val title: String, val text: String, val code: String = "", val at: Long = 0, val used: Int = 0) {
    fun write() = "[$about] $title: $text" + if (code.isEmpty()) "" else "\nSaved script, start it with run {\"saved\":\"$title\"}:\n$code"
}

object Notebook {
    const val MAX = 200
    /** Notes on these go with every app. */
    private val COMMON = setOf("gestures", "general", "phone")

    fun add(all: List<Note>, n: Note): List<Note> {
        val list = all.filterNot { it.title.equals(n.title, true) && it.about.equals(n.about, true) } + n
        return if (list.size <= MAX) list else list - list.dropLast(1).minWith(compareBy({ it.used > 0 }, { it.at }))
    }

    /** A note worth keeping, or null. Never anything secret, whoever wrote it. */
    fun make(about: String, title: String, text: String, code: String, now: Long): Note? {
        val n = Note(about.trim().take(40).ifEmpty { "general" }, title.trim().take(70), text.replace('\n', ' ').trim().take(500), code.trim(), now)
        return n.takeIf { it.title.isNotEmpty() && (it.text.isNotEmpty() || it.code.isNotEmpty()) && it.code.length <= 4000 && Memory.allowed(it.title) && Memory.clean(it.text) && Memory.clean(it.code) }
    }

    fun find(all: List<Note>, title: String, about: String = ""): Note? =
        all.filter { it.title.equals(title.trim(), true) }.let { l -> l.firstOrNull { it.about.equals(about, true) } ?: l.lastOrNull() }

    /** The titles to show for [app], the most useful first. */
    fun index(all: List<Note>, app: String): String {
        val here = all.filter { it.about.equals(app, true) || it.about.lowercase() in COMMON }.sortedWith(compareByDescending<Note> { it.about.equals(app, true) }.thenByDescending { it.used }.thenByDescending { it.at }).take(14)
        if (all.isEmpty()) return ""
        return "Your notebook: ${all.size} notes" + (if (here.isEmpty()) ", none on this app" else ". For this app: " + here.joinToString("; ") { it.title + if (it.code.isEmpty()) "" else " (script)" }) + ". Read one with recall, look for others with search.\n"
    }

    /** Best first. [text] is what a thing says, compared word by word. */
    private fun <T> best(all: List<T>, query: String, max: Int, text: (T) -> String): List<T> {
        val q = Skill.words(query)
        return all.map { it to q.count { w -> w in Skill.words(text(it)) } }.filter { it.second > 0 }.sortedByDescending { it.second }.take(max).map { it.first }
    }

    /** Looks through everything it knows. */
    fun search(query: String, notes: List<Note>, skills: List<Skill>, memories: List<String>, past: List<Past>, now: Long): String {
        val lines = best(notes, query, 5) { it.about + " " + it.title + " " + it.text }.map { "Note: " + it.write().take(600) } +
            best(skills, query, 3) { it.name + " " + it.whenever }.map { "Learned, read it with recall: ${it.name}" + it.scripts.joinToString("") { r -> ", script \"${r.name}\"" } } +
            best(memories, query, 6) { it }.map { "About the user: $it" } +
            best(past, query, 4) { it.task + " " + it.result }.map { "${Past.ago(it.at, now)}: ${it.task} -> ${it.result.take(200)}" }
        return lines.joinToString("\n").ifEmpty { "Nothing found" }
    }

    /** What is known about the user that has to do with [task], and otherwise the latest. */
    fun relevant(memories: List<String>, task: String, max: Int = 8): List<String> =
        if (memories.size <= max) memories else (best(memories, task, max) { it } + memories.reversed()).distinct().take(max)

    fun encode(all: List<Note>) = JSONArray(all.map { JSONObject().put("about", it.about).put("title", it.title).put("text", it.text).put("code", it.code).put("at", it.at).put("used", it.used) }).toString()
    fun decode(s: String): List<Note> = runCatching {
        JSONArray(s).let { a -> (0 until a.length()).map(a::getJSONObject) }.map { Note(it.getString("about"), it.getString("title"), it.optString("text"), it.optString("code"), it.optLong("at"), it.optInt("used")) }
    }.getOrDefault(emptyList())
}
