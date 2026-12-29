package com.stillm8.links

import org.json.JSONArray
import org.json.JSONObject

/** An AI, reached with a key the user gives. Only used to work out how to read a service. */
class Brain internal constructor(private val store: Store) {
    enum class Maker(val label: String, internal val url: String, internal val model: String, val page: String) {
        GEMINI("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-helium", "https://aistudio.google.com/apikey"),
        OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1", "openrouter/auto", "https://openrouter.ai/keys"),
    }

    val maker: Maker? get() = store.get(NAME)?.let { o -> Maker.entries.firstOrNull { it.name == o.optString("maker") } }
    val isSet get() = maker != null

    fun forget() = store.set(NAME, null)

    /** Tries the key and keeps it when it works. */
    fun set(maker: Maker, key: String) {
        require(key.isNotBlank() && key.trim().none { it <= ' ' || it > '~' }) { "That doesn't look like a key" }
        talk(maker, key.trim(), "Answer with the word yes.")
        store.set(NAME, JSONObject().put("maker", maker.name).put("key", key.trim()))
    }

    fun ask(prompt: String): String {
        val o = checkNotNull(store.get(NAME)) { "It needs an AI key first" }
        return talk(Maker.valueOf(o.getString("maker")), o.getString("key"), prompt)
    }

    private fun talk(maker: Maker, key: String, prompt: String): String {
        val body = JSONObject().put("model", maker.model).put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
        val a = Http.send("POST", "${maker.url}/chat/completions", mapOf("Content-Type" to "application/json", "Authorization" to "Bearer $key"), body.toString(), 120_000)
        val said = runCatching { JSONObject(a.text).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content") }.getOrNull()
        if (a.ok && !said.isNullOrBlank()) return said
        // Google says 400 to a wrong key.
        throw IllegalStateException(when {
            a.code == 401 || a.code == 403 || a.code == 400 && "API key" in a.text -> "${maker.label} doesn't accept this key"
            a.code == 402 -> "There is no money left with ${maker.label}"
            a.code == 429 -> "${maker.label} is busy, or the free part of today is used up. Try again later"
            else -> "${maker.label} didn't answer (${a.code}). Try again later"
        })
    }

    private companion object { const val NAME = "brain" }
}
