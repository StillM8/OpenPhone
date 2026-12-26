package com.stillm8.openphone

import org.json.JSONObject

/** How much the model reasons before each step. More is more careful but slower and uses more of the plan. */
object Thinking {
    const val DEFAULT = "low"
    private val NAMES = linkedMapOf(
        "none" to "Off (fastest)", "minimal" to "Minimal", "low" to "Low", "medium" to "Medium",
        "high" to "High", "xhigh" to "Extra high", "max" to "Max (slowest)",
    )

    /** Accepted by every current ChatGPT reasoning model, so safe when the catalog doesn't say. */
    val COMMON = listOf("low", "medium", "high")

    fun name(effort: String) = NAMES[effort] ?: effort

    /** Levels listed for a model in the catalog, lightest first. */
    fun levels(model: JSONObject): List<String> {
        val list = model.optJSONArray("supported_reasoning_levels") ?: return COMMON
        val found = (0 until list.length()).map { list.optJSONObject(it)?.optString("effort") ?: list.optString(it) }
        return NAMES.keys.filter { it in found }.ifEmpty { COMMON }
    }

    fun next(current: String, levels: List<String>): String = levels[(levels.indexOf(current) + 1) % levels.size]

    /** Longest silence to accept from the model before trying again. */
    fun timeoutMs(effort: String) = when (effort) {
        "none", "minimal", "low" -> 20_000
        "medium" -> 60_000
        "high" -> 120_000
        else -> 240_000
    }
}
