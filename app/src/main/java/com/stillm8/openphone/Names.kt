package com.stillm8.openphone

/** Turns the name the user picked into the sounds the listening engine waits for. */
object Names {
    const val DEFAULT = "OpenPhone"
    const val LONGEST = 20

    private const val PLAIN = "HH EY1 OW1 P AH0 N F OW1 N :2 #0.15 @HEY\n"

    /** Keeps letters, digits and single spaces, so a name can't carry anything else into a request or a file. */
    fun clean(s: String): String =
        s.map { if (it.isLetterOrDigit() || Character.getType(it) == Character.NON_SPACING_MARK.toInt()) it else ' ' }.joinToString("")
            .trim().replace(Regex("\\s+"), " ").take(LONGEST).trim().ifEmpty { DEFAULT }

    /** [words] as they should be looked up: also the halves of a name such as OpenPhone. */
    fun parts(latin: String): Set<String> = words(latin).flatMap { w ->
        listOf(w) + (3..w.length - 3).flatMap { listOf(w.take(it), w.drop(it)) }
    }.toSet()

    private fun words(latin: String) = latin.uppercase().replace(Regex("(?<=[A-Z])(?=[0-9])|(?<=[0-9])(?=[A-Z])"), " ")
        .replace(Regex("[^A-Z0-9 ]"), "").split(" ").filter { it.isNotEmpty() }

    /**
     * Lines for the engine, one for each way to say "Hey [latin]". [known] holds what the dictionary says about [parts].
     * Names are said differently from place to place, so the way it is spelled counts too.
     */
    fun phrases(latin: String, known: Map<String, String> = emptyMap()): String {
        if (latin.equals(DEFAULT, true)) return PLAIN
        val ways = words(latin).map { w -> ways(w, known) }
        if (ways.isEmpty()) return PLAIN
        return (0 until ways.maxOf { it.size }).map { i -> ways.joinToString(" ") { it.getOrElse(i) { _ -> it[0] } } }.distinct().joinToString("", transform = ::line)
    }

    /** The phrase as sounds, how much to favour it, and how sure the engine has to be. A short name sounds like more other things. */
    private fun line(sounds: String): String {
        val short = sounds.split(" ").size < 5
        return "HH EY1 $sounds :${if (short) "2" else "3"} #${if (short) "0.15" else "0.05"} @HEY\n"
    }

    /** True for a name so short that other words will often be taken for it. */
    fun short(phrases: String) = phrases.lineSequence().filter { it.isNotEmpty() }.any { it.substringBefore(" :").split(" ").size < 5 }

    private fun ways(w: String, known: Map<String, String>): List<String> {
        if (w[0].isDigit()) return listOf(w.map { DIGITS[it - '0'] }.joinToString(" "))
        val whole = known[w] ?: (3..w.length - 3).sortedByDescending { minOf(it, w.length - it) }.firstNotNullOfOrNull { i ->
            known[w.take(i)]?.let { a -> known[w.drop(i)]?.let { b -> "$a $b" } }
        }
        if (whole == null && (w.length == 1 || w.none { it in "AEIOUY" })) return listOf(w.map { LETTERS.getValue(it) }.joinToString(" "))
        val english = spelled(w, english = true); val plain = spelled(w, english = false)
        // The engine listens for stress too, and that can't be told from the spelling: "Bilal" is BI-lal to some and bi-LAL to others.
        return listOfNotNull(whole, stress(english) { i, v -> if (i == 0) v + "1" else if (v in SHORT) "AH0" else v + "0" },
            stress(plain) { _, v -> v + "1" }, stress(plain) { i, v -> v + if (i == 0) "0" else "1" }.takeIf { plain.count { it == '1' } > 1 }).distinct()
    }

    private val DIGITS = listOf("Z IH1 R OW0", "W AH1 N", "T UW1", "TH R IY1", "F AO1 R", "F AY1 V", "S IH1 K S", "S EH1 V AH0 N", "EY1 T", "N AY1 N")
    private val LETTERS = ("A EY1|B B IY1|C S IY1|D D IY1|E IY1|F EH1 F|G JH IY1|H EY1 CH|I AY1|J JH EY1|K K EY1|L EH1 L|M EH1 M|N EH1 N|O OW1|P P IY1|" +
        "Q K Y UW1|R AA1 R|S EH1 S|T T IY1|U Y UW1|V V IY1|W D AH1 B AH0 L Y UW0|X EH1 K S|Y W AY1|Z Z IY1").split("|").associate { it[0] to it.drop(2) }

    // Longest first. A 1 marks a vowel.
    private val BOTH = listOf(
        "TCH" to "CH", "SCH" to "SH", "CH" to "CH", "SH" to "SH", "TH" to "TH", "PH" to "F", "KH" to "K", "GH" to "G", "ZH" to "ZH", "CK" to "K", "QU" to "K W", "NG" to "NG", "WH" to "W",
        "BB" to "B", "CC" to "K", "DD" to "D", "FF" to "F", "GG" to "G", "KK" to "K", "LL" to "L", "MM" to "M", "NN" to "N", "PP" to "P", "RR" to "R", "SS" to "S", "TT" to "T", "ZZ" to "Z",
        "AA" to "AA1", "EE" to "IY1", "OO" to "UW1", "AI" to "EY1", "AY" to "EY1", "EY" to "EY1", "OY" to "OY1", "OI" to "OY1", "AU" to "AO1", "AW" to "AO1", "OU" to "UW1", "OW" to "OW1", "EA" to "IY1", "IE" to "IY1",
        "B" to "B", "D" to "D", "F" to "F", "G" to "G", "H" to "HH", "J" to "JH", "K" to "K", "L" to "L", "M" to "M", "N" to "N", "P" to "P", "Q" to "K", "R" to "R", "S" to "S", "T" to "T", "V" to "V", "W" to "W", "X" to "K S", "Z" to "Z",
    )
    private val LONG = mapOf('A' to "EY1", 'E' to "IY1", 'I' to "AY1", 'O' to "OW1", 'U' to "UW1", 'Y' to "AY1")
    private val CLOSED = mapOf('A' to "AE1", 'E' to "EH1", 'I' to "IH1", 'O' to "AA1", 'U' to "AH1", 'Y' to "IH1")
    private val OPEN = mapOf('A' to "AA1", 'E' to "EY1", 'I' to "IY1", 'O' to "OW1", 'U' to "UW1", 'Y' to "IY1")

    /** [english] reads "Mike" the English way; otherwise every vowel sounds as it is written, as in most other languages. */
    private fun spelled(w: String, english: Boolean): String {
        val out = mutableListOf<String>()
        var i = 0
        while (i < w.length) {
            val c = w[i]; val next = w.getOrNull(i + 1)
            val pair = BOTH.firstOrNull { w.startsWith(it.first, i) }
            when {
                pair != null -> { out += pair.second; i += pair.first.length; continue }
                c == 'C' -> out += if (next != null && next in "EIY") "S" else "K"
                c == 'Y' && next != null && next in "AEIOU" -> out += "Y"
                next == null && c == 'A' -> out += "AH1"
                next == null && c == 'E' && english && out.any { it.endsWith("1") } -> Unit
                next == null && c == 'Y' -> out += "IY1"
                next == null -> out += OPEN.getValue(c)
                !english -> out += OPEN.getValue(c)
                w.length == i + 3 && w[i + 2] == 'E' && next !in "AEIOUY" -> out += LONG.getValue(c)
                next in "AEIOU" -> out += LONG.getValue(c)
                else -> out += CLOSED.getValue(c)
            }
            i++
        }
        return out.joinToString(" ")
    }

    private val SHORT = setOf("AE", "EH", "IH", "AA", "AH")

    /** [of] gets each vowel and its place. A closing "a" or "y" is always weak, as in "Zara" and "Buddy". */
    private fun stress(sounds: String, of: (Int, String) -> String): String {
        val all = sounds.split(" "); var n = 0
        return all.mapIndexed { i, s ->
            if (!s.endsWith("1")) s else {
                val v = s.dropLast(1)
                if (i == all.lastIndex && n > 0 && (v == "AH" || v == "IY")) v + "0" else of(n++, v)
            }
        }.joinToString(" ")
    }
}
