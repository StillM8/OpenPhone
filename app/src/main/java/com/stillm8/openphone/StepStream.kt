package com.stillm8.openphone

/** Picks finished steps out of a reply that is still being written, so the first can start right away. */
class StepStream {
    private var at = -1
    private val before = mutableListOf<Step>()
    private var closed = false

    /** What was written before the steps, once they start. */
    var head: Protocol.Head? = null
        private set

    /** [text] is everything received so far. Returns only steps that were not returned before. */
    fun take(text: String): List<Step> {
        if (closed) return emptyList()
        if (at < 0) {
            val key = text.indexOf("\"steps\"")
            val open = if (key < 0) -1 else text.indexOf('[', key)
            if (open < 0) return emptyList()
            at = open + 1
            head = Protocol.head(text.substring(0, key).trimEnd().trimEnd(',') + "}")
        }
        val out = mutableListOf<Step>()
        while (!closed) {
            val start = text.indexOfFirst(at) { it == '{' || it == ']' }
            if (start < 0) break
            if (text[start] == ']') { closed = true; break }
            val end = close(text, start)
            if (end < 0) break
            val step = Protocol.parse(text.substring(start, end + 1))
            at = end + 1
            if (before.size == Protocol.MAX_STEPS || !Protocol.follows(before, step)) { closed = true; break }
            before.add(step)
            out.add(step)
        }
        return out
    }

    private inline fun String.indexOfFirst(from: Int, test: (Char) -> Boolean): Int {
        for (i in from until length) if (test(this[i])) return i
        return -1
    }

    /** The brace matching the one at [start], ignoring braces inside strings, or -1 when not there yet. */
    private fun close(s: String, start: Int): Int {
        var depth = 0
        var quoted = false
        var i = start
        while (i < s.length) {
            val c = s[i]
            if (quoted) {
                if (c == '\\') i++ else if (c == '"') quoted = false
            } else when (c) {
                '"' -> quoted = true
                '{' -> depth++
                '}' -> if (--depth == 0) return i
            }
            i++
        }
        return -1
    }
}
