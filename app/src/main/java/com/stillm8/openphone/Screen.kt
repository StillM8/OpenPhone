package com.stillm8.openphone

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

data class Element(val node: AccessibilityNodeInfo, val label: String, val bounds: Rect, val kind: String) {
    /** What a field is for, from its hint and ID. Never from its contents, which could say anything. */
    val purpose: String get() = Policy.words((node.hintText?.toString().orEmpty()) + " " + node.viewIdResourceName.orEmpty().substringAfterLast('/'))
}

/** [loading]: it says or shows that more is coming. [web]: a web page, which fills in bit by bit. */
data class Screen(val pkg: String, val elements: List<Element>, val hasPassword: Boolean, val loading: Boolean = false, val web: Boolean = false) {
    /** How much there is to read. It grows while an answer is being written. */
    val letters: Int by lazy { elements.sumOf { it.label.length } }

    /** Too little readable text to work from, such as a game, a map or a drawn page. */
    val unreadable: Boolean get() = elements.count { it.label.isNotBlank() } < 4

    /** What the screen is made of, ignoring numbers so running clocks and counters don't look like loading. */
    fun outline(): String = pkg + elements.joinToString("|") { it.kind + it.label.filterNot(Char::isDigit) + it.bounds.centerX() + "," + it.bounds.centerY() }

    /** How many pixels the page moved up or down since [old], going by what is on both. Null when nothing is. */
    fun moved(old: Screen): Int? {
        fun once(s: Screen) = s.elements.filter { it.label.isNotBlank() }.groupBy { it.kind + it.label }.filter { it.value.size == 1 }.mapValues { it.value[0].bounds.centerY() }
        val before = once(old)
        val by = once(this).mapNotNull { (k, y) -> before[k]?.let { kotlin.math.abs(it - y) } }
        // Bars and titles stay where they are.
        return by.filter { it > 0 }.sorted().let { it.getOrNull(it.size / 2) } ?: by.firstOrNull()?.takeIf { by.size > 3 }
    }

    /** Whether [text] can be read anywhere on the screen. */
    fun shows(text: String): Boolean = elements.any { it.label.contains(text.trim(), true) }

    /** The field that is being typed in. */
    fun focused(): Element? = elements.firstOrNull { it.node.isFocused && it.kind == "input" }

    /** Finds a control by its text: exact first, then a start, then anywhere, but never when that is ambiguous. */
    fun find(label: String): Element? {
        val l = label.trim()
        fun pick(test: (String) -> Boolean): List<Element> {
            val hits = elements.filter { test(it.label) }
            // A page title often repeats the name of the switch under it.
            return hits.filter { it.kind.startsWith("switch") }.ifEmpty { hits.filter { it.kind != "text" } }.ifEmpty { hits }
        }
        pick { it.equals(l, true) }.let { exact -> if (exact.isNotEmpty()) return exact.firstOrNull { !buried(it) } }
        return pick { it.startsWith(l, true) }.singleOrNull()?.takeUnless(::buried) ?: pick { it.contains(l, true) }.singleOrNull()?.takeUnless(::buried)
    }

    /**
     * What to scroll, best first. Later ones lie on top, such as a menu over an inbox, or a list inside a page with a shrinking title.
     * Rows that scroll sideways are too low to count, and turning to another tab is not scrolling.
     */
    fun lists(): List<Element> {
        val all = elements.filter { it.node.isScrollable && !it.node.className.toString().contains("ViewPager") }
        val tallest = all.maxOfOrNull { it.bounds.height() } ?: 0
        return all.filter { it.bounds.height() > tallest / 3 }.reversed()
    }

    /** True when touching the middle of [e] would press something else, such as a whole page that carries its title as a label. */
    fun buried(e: Element): Boolean = !e.node.isClickable && buried(e.bounds.sides(), elements.filter { it.node.isClickable }.map { it.bounds.sides() })

    private fun Rect.sides() = intArrayOf(left, top, right, bottom)

    /** Positions are only useful next to a screenshot; leaving them out keeps requests small. In pixels of a picture [scale] times as large. */
    fun describe(scale: Float?): String { var room = LETTERS; return elements.mapIndexed { i, e ->
        // Long texts are read in full until the page as a whole gets too long.
        val label = if (e.label.length <= SHORT || room > 0) e.label else e.label.take(SHORT) + "…"
        room -= label.length
        "$i. ${e.kind} \"$label\"" + if (scale == null) "" else e.bounds.sides().joinToString(",", " [", "]") { (it * scale).toInt().toString() }
    }.joinToString("\n") }

    companion object {
        private const val SHORT = 120
        private const val LONG = 1500
        private const val LETTERS = 12_000
        private const val NODES = 4000

        private val BUSY = Regex("^(?:(?:still |now )?(?:loading|searching|generating|thinking|connecting|fetching|buffering|refreshing|processing|preparing|working on it|looking it up)|please wait|just a (?:moment|second|sec)|one moment|hang on|" +
            "cargando|buscando|carregando|chargement|recherche|wird geladen|lädt|laden|caricamento|загрузка|yükleniyor|memuat|लोड हो रहा(?: है)?|لوڈ ہو رہا(?: ہے)?|جاري التحميل|جارٍ التحميل|加载中|読み込み中)(?:.{0,24}?)(?:\\.{2,3}|…)?$", RegexOption.IGNORE_CASE)
        private val PLAIN = Regex("^(?:please wait|just a|one moment|wird geladen|लोड|لوڈ|جار)", RegexOption.IGNORE_CASE)
        private val WRITING = Regex("^(?:stop (?:generating|responding|streaming|response|answering)|cancel response)$", RegexOption.IGNORE_CASE)

        /** Whether a short text says that something is on its way. "Loading dock" and "Searching for a job" are something else. */
        fun busy(label: String): Boolean {
            val l = label.trim()
            if (l.isEmpty() || l.length > 48) return false
            if (WRITING.matches(l)) return true
            return BUSY.matches(l) && (l.endsWith("…") || l.endsWith("..") || l.none { it == ' ' } || PLAIN.containsMatchIn(l))
        }

        /** Sides are left, top, right, bottom. A button that holds all of [target] is its own row, so pressing that is right. */
        fun buried(target: IntArray, buttons: List<IntArray>): Boolean {
            val x = (target[0] + target[2]) / 2; val y = (target[1] + target[3]) / 2
            return buttons.any { b ->
                x >= b[0] && x < b[2] && y >= b[1] && y < b[3] &&
                    !(b[0] <= target[0] && b[1] <= target[1] && b[2] >= target[2] && b[3] >= target[3])
            }
        }

        fun read(root: AccessibilityNodeInfo?): Screen {
            val out = mutableListOf<Element>()
            var password = false; var loading = false; var web = false; var nodes = 0
            fun textUnder(n: AccessibilityNodeInfo, depth: Int): String {
                if (n.isPassword) return ""
                val own = (n.text ?: n.contentDescription)?.toString().orEmpty()
                if (own.isNotBlank() || depth > 3) return own
                return (0 until n.childCount).mapNotNull { n.getChild(it) }
                    .joinToString(" ") { textUnder(it, depth + 1) }.trim()
            }
            /** Many settings rows are a plain clickable row with the real switch inside; the row must count as the switch. */
            fun toggle(n: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
                if (n.isCheckable) return n
                if (depth > 3) return null
                return (0 until n.childCount).firstNotNullOfOrNull { i ->
                    n.getChild(i)?.takeIf { depth == 0 || !it.isClickable || it.isCheckable }?.let { toggle(it, depth + 1) }
                }
            }
            fun walk(n: AccessibilityNodeInfo, depth: Int) {
                if (depth > 80 || out.size >= 220 || nodes++ > NODES) return
                if (n.isPassword) password = true
                val r = Rect().also { n.getBoundsInScreen(it) }
                if (n.isVisibleToUser && !r.isEmpty) {
                    val interactive = n.isClickable || n.isEditable || n.isScrollable || n.isCheckable || n.isLongClickable
                    val label = when {
                        n.isPassword -> "password field"
                        interactive -> textUnder(n, 0)
                        else -> (n.text ?: n.contentDescription)?.toString().orEmpty()
                    }.replace('\n', ' ').take(if (interactive && !n.isEditable) SHORT else LONG)
                    if (!interactive && busy(label) || n.isClickable && WRITING.matches(label.trim())) loading = true
                    // A bar that shows how far something is, such as a song, isn't one that waits.
                    if (n.className?.endsWith("ProgressBar") == true && n.rangeInfo.let { it == null || it.type == 3 }) loading = true
                    if (interactive || label.isNotBlank()) {
                        val switch = if (n.isClickable || n.isCheckable) toggle(n, 0) else null
                        val kind = when {
                            n.isEditable -> "input"
                            switch != null -> if (switch.isChecked) "switch(on)" else "switch(off)"
                            n.isClickable -> "button"
                            n.isScrollable -> "list"
                            else -> "text"
                        }
                        out.add(Element(n, label, r, kind))
                    }
                }
                val page = n.className?.toString() == "android.webkit.WebView" && n.isVisibleToUser
                val before = out.count { it.label.isNotBlank() }
                for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, depth + 1) }
                if (page) { web = true; if (out.size < 220 && out.count { it.label.isNotBlank() } == before) loading = true }
            }
            root?.let { walk(it, 0) }
            return Screen(root?.packageName?.toString().orEmpty(), out, password, loading, web)
        }
    }
}
