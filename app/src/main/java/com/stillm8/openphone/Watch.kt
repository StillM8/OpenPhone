package com.stillm8.openphone

import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/** Notes what the user does while showing how something is done. Never what is typed into a password field or in an app for passwords. */
class Watch(val goal: String, private val appName: (String) -> String?) {
    private val lines = ArrayList<String>()
    private val pictures = ArrayList<Scene>()
    private var app = ""
    private var field = ""

    /** The app most of it happened in, by package. */
    @Volatile var pkg = ""
        private set
    val count: Int @Synchronized get() = lines.count { !it.startsWith("Page") } + if (lines.isEmpty()) maxOf(0, pictures.size - 1) else 0
    val empty: Boolean @Synchronized get() = lines.none { !it.startsWith("Page") } && pictures.size < 2

    /** Returns true when something was added. */
    @Synchronized fun on(e: AccessibilityEvent): Boolean {
        val from = e.packageName?.toString() ?: return false
        val node = e.source
        if (e.isPassword || node?.isPassword == true) return false
        if (Policy.blockedApp(from)) return false
        val name = appName(from)
        if (name != null && from != app && e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) { app = from; pkg = from; field = ""; return add("Open $name") }
        val text = label(e, node)
        return when (e.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> { field = ""; add("Tap ${text.ifEmpty { "something without a name" }}") }
            AccessibilityEvent.TYPE_VIEW_LONG_CLICKED -> { field = ""; add("Long-press ${text.ifEmpty { "something without a name" }}") }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                val typed = e.text.joinToString(" ").trim()
                if (typed.isEmpty() || node != null && !node.isFocused) return false
                val into = node?.viewIdResourceName?.substringAfterLast('/')?.let(Policy::words) ?: node?.hintText?.toString().orEmpty()
                val line = "Type ${if (Memory.allowed(typed)) "\"${typed.take(120)}\"" else "something private"}" + if (into.isEmpty()) "" else " into \"$into\""
                // Every letter reports itself; only the finished text counts.
                val key = "$from/$into"
                if (field == key && lines.lastOrNull()?.startsWith("Type ") == true) { lines[lines.lastIndex] = line; false } else { field = key; add(line) }
            }
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> if (lines.isEmpty() || lines.last() == "Scroll") false else add("Scroll")
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> { e.text.joinToString(" ").trim().take(60).takeIf { it.isNotEmpty() }?.let { add("Page \"$it\" shows") }; false }
            else -> false
        }
    }

    private fun add(line: String): Boolean {
        if (lines.lastOrNull() == line && (line.startsWith("Page") || line.startsWith("Open"))) return false
        lines += line
        if (lines.size > 80) lines.removeAt(1)
        return true
    }

    private fun label(e: AccessibilityEvent, node: AccessibilityNodeInfo?): String {
        fun under(n: AccessibilityNodeInfo, depth: Int): String {
            if (n.isPassword) return ""
            val own = (n.text ?: n.contentDescription)?.toString().orEmpty()
            if (own.isNotBlank() || depth > 3) return own
            return (0 until n.childCount).mapNotNull { n.getChild(it) }.joinToString(" ") { under(it, depth + 1) }.trim()
        }
        val text = (node?.let { under(it, 0) }?.ifBlank { null } ?: e.contentDescription?.toString() ?: e.text.joinToString(" ")).replace('\n', ' ').trim().take(80)
        return if (text.isEmpty() || !Memory.allowed(text)) "" else "\"$text\""
    }

    /** Keeps [picture] when it shows something new. When there are too many, every other one goes, so they still span all of it. */
    @Synchronized fun see(picture: Scene, from: String): Boolean {
        if (pictures.lastOrNull()?.let { picture.changed(it) < 0.012f } == true) return false
        pkg = from
        pictures += picture
        if (pictures.size > KEEP) { val kept = thin(pictures); pictures.clear(); pictures += kept }
        return true
    }

    @Synchronized fun told(): String = lines.joinToString("\n") { "- $it" }.ifEmpty { "(nothing that could be read; see the pictures)" }
    /** Two sheets at most. */
    @Synchronized fun sheets(): List<String> {
        if (pictures.size < 2) return emptyList()
        var few: List<Scene> = pictures
        while (few.size > 12) few = thin(few)
        return few.chunked(6).mapIndexed { i, l -> Scene.sheet(l, i * 6 + 1) }
    }

    companion object {
        private const val KEEP = 24
        /** Every other one, and always the last. */
        fun <T> thin(all: List<T>): List<T> = all.filterIndexed { i, _ -> i % 2 == (all.size - 1) % 2 }
    }
}
