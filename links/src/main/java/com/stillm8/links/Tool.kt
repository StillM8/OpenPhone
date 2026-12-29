package com.stillm8.links

import org.json.JSONArray
import org.json.JSONObject

/** Something a service can do. [input] is a JSON schema. */
data class Tool(
    val service: String, val part: String, val name: String, val title: String, val about: String, val input: JSONObject,
    /** The service says it only looks. When it says nothing, it counts as a change. */
    val reads: Boolean,
    /** It may remove or overwrite something. */
    val destroys: Boolean,
    /** How its answers look, when the service says so. */
    val output: JSONObject? = null,
) {
    fun write(): JSONObject = JSONObject().put("name", name).put("title", title).put("description", about).put("inputSchema", input)
        .put("annotations", JSONObject().put("readOnlyHint", reads).put("destructiveHint", destroys))

    /** On one line, for an AI: name(what: type, optional?: type): what it does. */
    fun line(most: Int = 220): String {
        val needed = input.optJSONArray("required").strings().toSet()
        val props = input.optJSONObject("properties") ?: JSONObject()
        val names = props.keys().asSequence().toList().sortedBy { it !in needed }
        val shown = names.take(12).joinToString(", ") { n -> n + (if (n in needed) "" else "?") + ": " + kind(props.optJSONObject(n)) }
        val text = about.replace(Regex("\\s+"), " ").trim()
        return "$name($shown${if (names.size > 12) ", …" else ""}): " + if (text.length > most) text.take(most).trimEnd() + "…" else text
    }

    private fun kind(o: JSONObject?, deep: Int = 0): String {
        if (o == null) return "any"
        o.optJSONArray("enum").strings().takeIf { it.isNotEmpty() }?.let { return it.take(8).joinToString("|") }
        return when (val t = o.opt("type").let { if (it is JSONArray) it.strings().firstOrNull { s -> s != "null" } else it?.toString() }) {
            "array" -> "[" + kind(o.optJSONObject("items"), deep + 1) + "]"
            "object" -> o.optJSONObject("properties")?.takeIf { deep < 2 && it.length() > 0 }?.let { p ->
                p.keys().asSequence().take(8).joinToString(", ", "{", "}") { "$it: " + kind(p.optJSONObject(it), deep + 1) }
            } ?: "object"
            null -> "any"
            else -> t
        }
    }

    companion object {
        fun read(o: JSONObject, service: String, part: String): Tool {
            val hints = o.optJSONObject("annotations") ?: JSONObject()
            val reads = hints.optBoolean("readOnlyHint", false)
            return Tool(service, part, o.getString("name"), o.optString("title").ifEmpty { hints.optString("title") }, o.optString("description"),
                o.optJSONObject("inputSchema") ?: JSONObject(), reads, !reads && hints.optBoolean("destructiveHint", true), o.optJSONObject("outputSchema"))
        }
    }
}

internal fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else List(length()) { optString(it) }.filter { it.isNotEmpty() }

/** What a tool gave back. [ok] is false when the service refused, and [text] then says why. */
data class Outcome(val text: String, val ok: Boolean, /** The same for a machine to read, when the service gives that too. */ val data: JSONObject? = null)

/** The service wants to know something from the user before it goes on. Only a person may answer. */
data class Question(val message: String, val title: String, val choices: List<Choice>) {
    data class Choice(val value: String, val label: String)
}

/** The sign-in ran out or was taken back, so the user has to connect again. */
class SignedOut(val service: String, name: String) : Exception("$name needs you to sign in again")
