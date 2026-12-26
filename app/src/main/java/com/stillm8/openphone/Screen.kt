package com.stillm8.openphone

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

data class Element(val node: AccessibilityNodeInfo, val label: String, val bounds: Rect, val kind: String)

data class Screen(val pkg: String, val elements: List<Element>, val hasPassword: Boolean) {
    fun describe(): String = elements.mapIndexed { i, e ->
        "$i. ${e.kind} \"${e.label}\" [${e.bounds.left},${e.bounds.top},${e.bounds.right},${e.bounds.bottom}]"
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
