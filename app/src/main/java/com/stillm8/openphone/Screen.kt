package com.stillm8.openphone

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

data class Element(val node: AccessibilityNodeInfo, val label: String, val bounds: Rect, val kind: String)

data class Screen(val pkg: String, val elements: List<Element>, val hasPassword: Boolean) {
    /** Too little readable text to work from, such as a game, a map or a drawn page. */
    val unreadable: Boolean get() = elements.count { it.label.isNotBlank() } < 4

    /** What the screen is made of, ignoring numbers so running clocks and counters don't look like loading. */
    fun outline(): String = pkg + elements.joinToString("|") { it.kind + it.label.filterNot(Char::isDigit) + it.bounds.centerX() + "," + it.bounds.centerY() }

    /** The field that is being typed in. */
    fun focused(): Element? = elements.firstOrNull { it.node.isFocused && it.kind == "input" }

    /** Finds a control by its text: exact first, then a start, then anywhere, but never when that is ambiguous. */
    fun find(label: String): Element? {
        val l = label.trim()
        fun pick(test: (String) -> Boolean): List<Element> {
            val hits = elements.filter { test(it.label) }
            return hits.filter { it.kind != "text" }.ifEmpty { hits }
        }
        pick { it.equals(l, true) }.firstOrNull()?.let { return it }
        return pick { it.startsWith(l, true) }.singleOrNull() ?: pick { it.contains(l, true) }.singleOrNull()
    }

    /** Positions are only useful next to a screenshot; leaving them out keeps requests small. */
    fun describe(positions: Boolean): String = elements.mapIndexed { i, e ->
        if (!positions) "$i. ${e.kind} \"${e.label}\"" else "$i. ${e.kind} \"${e.label}\" [${e.bounds.left},${e.bounds.top},${e.bounds.right},${e.bounds.bottom}]"
    }.joinToString("\n")

    companion object {
        fun read(root: AccessibilityNodeInfo?): Screen {
            val out = mutableListOf<Element>()
            var password = false
            fun textUnder(n: AccessibilityNodeInfo, depth: Int): String {
                if (n.isPassword) return ""
                val own = (n.text ?: n.contentDescription)?.toString().orEmpty()
                if (own.isNotBlank() || depth > 3) return own
                return (0 until n.childCount).mapNotNull { n.getChild(it) }
                    .joinToString(" ") { textUnder(it, depth + 1) }.trim()
            }
            fun walk(n: AccessibilityNodeInfo, depth: Int) {
                if (depth > 40 || out.size >= 150) return
                if (n.isPassword) password = true
                val r = Rect().also { n.getBoundsInScreen(it) }
                if (n.isVisibleToUser && !r.isEmpty) {
                    val interactive = n.isClickable || n.isEditable || n.isScrollable || n.isCheckable || n.isLongClickable
                    val label = when {
                        n.isPassword -> "password field"
                        interactive -> textUnder(n, 0)
                        else -> (n.text ?: n.contentDescription)?.toString().orEmpty()
                    }.replace('\n', ' ').take(120)
                    if (interactive || label.isNotBlank()) {
                        val kind = when {
                            n.isEditable -> "input"
                            n.isCheckable -> if (n.isChecked) "switch(on)" else "switch(off)"
                            n.isClickable -> "button"
                            n.isScrollable -> "list"
                            else -> "text"
                        }
                        out.add(Element(n, label, r, kind))
                    }
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, depth + 1) }
            }
            root?.let { walk(it, 0) }
            return Screen(root?.packageName?.toString().orEmpty(), out, password)
        }
    }
}
