package com.stillm8.openphone

/** The parts a longer task was split into, and how far it is. A part is ticked by what the screen shows, not by what was tried. */
class Parts {
    enum class State { DONE, NOW, RETRY, TODO }
    data class Line(val text: String, val state: State)

    private var list = emptyList<String>()
    private var tries = IntArray(0)
    private var failed = false

    /** The part being worked on, counted from 0. The number of parts once all are done. */
    var at = 0
        private set

    val lines: List<Line> get() = list.mapIndexed { i, s ->
        Line(s, when { i < at -> State.DONE; i > at -> State.TODO; failed -> State.RETRY; else -> State.NOW })
    }

    /** Takes over a new plan, and the part the AI sees it has reached. That can also be an earlier one. */
    fun update(head: Protocol.Head) {
        if (head.plan.size >= 2) { list = head.plan; tries = IntArray(list.size); at = 0; failed = false }
        if (head.at in 1..list.size + 1) go(head.at - 1)
    }

    /** A step of [part], counted from 1, is about to run, so the ones before it are finished. */
    fun begin(part: Int) { if (part in at + 2..list.size) go(part - 1) }

    private fun go(to: Int) { if (to != at) { at = to; failed = false } }

    fun worked() { failed = false }

    /** Notes that a step failed. Returns advice for the AI once the same part has failed several times. */
    fun failed(): String? {
        if (at >= list.size) return null
        failed = true
        return if (++tries[at] >= 3) "\"${list[at]}\" has failed ${tries[at]} times. Take a completely different route to it." else null
    }

    /** Parts nothing was done for yet. */
    val untouched get() = list.drop(at + 1)

    fun describe() = if (list.isEmpty()) "" else "Your plan:\n" + lines.mapIndexed { i, l ->
        "${i + 1}. [${when (l.state) { State.DONE -> "done"; State.NOW -> "now"; State.RETRY -> "now, last try failed"; State.TODO -> "to do" }}] ${l.text}"
    }.joinToString("\n") + "\n"

    /** For later, so "carry on" knows where it was. */
    fun summary(): String {
        if (list.isEmpty()) return ""
        fun of(l: List<String>) = l.joinToString("; ").ifEmpty { "nothing" }
        return " Finished parts: ${of(list.take(at))}. Not finished: ${of(list.drop(at))}."
    }
}
